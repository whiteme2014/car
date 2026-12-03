#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <stdint.h>
#include <unistd.h>
#include <errno.h>
#include <sys/types.h>
#include <sys/socket.h>
#include <sys/select.h>
#include <netinet/in.h>
#include <arpa/inet.h>

#define A_CNXN 0x4e584e43
#define A_AUTH 0x48545541
#define A_OPEN 0x4e45504f
#define A_OKAY 0x59414b4f
#define A_CLSE 0x45534c43
#define A_WRTE 0x45545257

#define A_VERSION 0x01000000
#define MAX_DATA  4096

typedef struct {
    uint32_t command;
    uint32_t arg0;
    uint32_t arg1;
    uint32_t data_length;
    uint32_t data_crc32;
    uint32_t magic;
} adb_header_t;

static int write_all(int fd, const void *buf, size_t len) {
    const uint8_t *p = (const uint8_t *)buf;
    while (len > 0) {
        ssize_t n = write(fd, p, len);
        if (n <= 0) {
            if (errno == EINTR) continue;
            return -1;
        }
        p += n;
        len -= (size_t)n;
    }
    return 0;
}

static int read_all(int fd, void *buf, size_t len) {
    uint8_t *p = (uint8_t *)buf;
    while (len > 0) {
        ssize_t n = read(fd, p, len);
        if (n <= 0) {
            if (n < 0 && errno == EINTR) continue;
            return -1;
        }
        p += n;
        len -= (size_t)n;
    }
    return 0;
}

static int send_adb(int fd, uint32_t cmd, uint32_t arg0, uint32_t arg1, const void *data, uint32_t len) {
    uint32_t crc = 0;
    const uint8_t *p = (const uint8_t *)data;
    for (uint32_t i = 0; i < len; i++) crc += p[i];

    adb_header_t h;
    h.command = cmd;
    h.arg0 = arg0;
    h.arg1 = arg1;
    h.data_length = len;
    h.data_crc32 = crc;
    h.magic = cmd ^ 0xffffffffU;

    if (write_all(fd, &h, sizeof(h)) != 0) return -1;
    if (len > 0 && write_all(fd, data, len) != 0) return -1;
    return 0;
}

static int recv_adb(int fd, adb_header_t *h, uint8_t **data_out) {
    *data_out = NULL;
    if (read_all(fd, h, sizeof(*h)) != 0) return -1;
    if (h->data_length > 0) {
        uint8_t *buf = (uint8_t *)malloc(h->data_length + 1);
        if (!buf) return -1;
        if (read_all(fd, buf, h->data_length) != 0) {
            free(buf);
            return -1;
        }
        buf[h->data_length] = '\0';
        *data_out = buf;
    }
    return 0;
}

int main(int argc, char **argv) {
    const char *command = NULL;
    int i = 1;

    while (i < argc) {
        if (strcmp(argv[i], "-v") == 0 || strcmp(argv[i], "--version") == 0) {
            printf("2.0-car-adb-proxy\n");
            return 0;
        } else if (strcmp(argv[i], "-V") == 0) {
            printf("200\n");
            return 0;
        } else if (strcmp(argv[i], "-c") == 0 && i + 1 < argc) {
            command = argv[i + 1];
            i += 2;
            break;
        } else if (strcmp(argv[i], "root") == 0 || strcmp(argv[i], "0") == 0 ||
                   strcmp(argv[i], "-") == 0 || strcmp(argv[i], "-l") == 0 ||
                   strcmp(argv[i], "--") == 0) {
            i++;
        } else if (argv[i][0] == '-') {
            i++;
        } else {
            break;
        }
    }

    char *full_cmd = NULL;
    if (command != NULL) {
        size_t len = strlen(command) + 1;
        for (int j = i; j < argc; j++) len += strlen(argv[j]) + 1;
        full_cmd = (char *)malloc(len);
        if (!full_cmd) return 1;
        strcpy(full_cmd, command);
        for (int j = i; j < argc; j++) {
            strcat(full_cmd, " ");
            strcat(full_cmd, argv[j]);
        }
    } else if (i < argc) {
        size_t len = 1;
        for (int j = i; j < argc; j++) len += strlen(argv[j]) + 1;
        full_cmd = (char *)malloc(len);
        if (!full_cmd) return 1;
        full_cmd[0] = '\0';
        for (int j = i; j < argc; j++) {
            if (j > i) strcat(full_cmd, " ");
            strcat(full_cmd, argv[j]);
        }
    }

    int sock = socket(AF_INET, SOCK_STREAM, 0);
    if (sock < 0) {
        fprintf(stderr, "su: socket failed: %s\n", strerror(errno));
        free(full_cmd);
        return 1;
    }

    struct sockaddr_in addr;
    memset(&addr, 0, sizeof(addr));
    addr.sin_family = AF_INET;
    addr.sin_port = htons(5555);
    addr.sin_addr.s_addr = htonl(INADDR_LOOPBACK);

    if (connect(sock, (struct sockaddr *)&addr, sizeof(addr)) != 0) {
        fprintf(stderr, "su: connect 127.0.0.1:5555 failed: %s\n", strerror(errno));
        close(sock);
        free(full_cmd);
        return 1;
    }

    const char *cnxn = "host::";
    if (send_adb(sock, A_CNXN, A_VERSION, MAX_DATA, cnxn, (uint32_t)(strlen(cnxn) + 1)) != 0) {
        close(sock);
        free(full_cmd);
        return 1;
    }

    adb_header_t h;
    uint8_t *data = NULL;
    if (recv_adb(sock, &h, &data) != 0 || h.command != A_CNXN) {
        fprintf(stderr, "su: adb handshake failed (cmd=0x%x)\n", h.command);
        free(data);
        close(sock);
        free(full_cmd);
        return 1;
    }
    free(data);

    char *open_str = NULL;
    if (full_cmd) {
        size_t olen = strlen(full_cmd) + 16;
        open_str = (char *)malloc(olen);
        snprintf(open_str, olen, "shell:%s", full_cmd);
    } else {
        open_str = strdup("shell:");
    }
    free(full_cmd);

    uint32_t local_id = 1;
    uint32_t remote_id = 0;
    if (send_adb(sock, A_OPEN, local_id, 0, open_str, (uint32_t)(strlen(open_str) + 1)) != 0) {
        free(open_str);
        close(sock);
        return 1;
    }
    free(open_str);

    int stdin_open = (command == NULL) ? 1 : 0;
    int can_write = 0;

    while (1) {
        fd_set rfds;
        FD_ZERO(&rfds);
        FD_SET(sock, &rfds);
        int maxfd = sock;
        if (stdin_open && can_write) {
            FD_SET(STDIN_FILENO, &rfds);
            if (STDIN_FILENO > maxfd) maxfd = STDIN_FILENO;
        }

        int ret = select(maxfd + 1, &rfds, NULL, NULL, NULL);
        if (ret < 0) {
            if (errno == EINTR) continue;
            break;
        }

        if (FD_ISSET(sock, &rfds)) {
            if (recv_adb(sock, &h, &data) != 0) break;
            if (h.command == A_OKAY) {
                if (remote_id == 0) remote_id = h.arg0;
                can_write = 1;
            } else if (h.command == A_WRTE) {
                if (remote_id == 0) remote_id = h.arg0;
                if (data && h.data_length > 0) {
                    write_all(STDOUT_FILENO, data, h.data_length);
                }
                send_adb(sock, A_OKAY, local_id, remote_id, NULL, 0);
            } else if (h.command == A_CLSE) {
                if (remote_id != 0) {
                    send_adb(sock, A_CLSE, local_id, remote_id, NULL, 0);
                }
                free(data);
                break;
            }
            free(data);
        }

        if (stdin_open && can_write && FD_ISSET(STDIN_FILENO, &rfds)) {
            uint8_t buf[2048];
            ssize_t n = read(STDIN_FILENO, buf, sizeof(buf));
            if (n > 0) {
                send_adb(sock, A_WRTE, local_id, remote_id, buf, (uint32_t)n);
                can_write = 0;
            } else {
                stdin_open = 0;
                const char *exit_cmd = "exit\n";
                send_adb(sock, A_WRTE, local_id, remote_id, exit_cmd, (uint32_t)strlen(exit_cmd));
                can_write = 0;
            }
        }
    }

    close(sock);
    return 0;
}
