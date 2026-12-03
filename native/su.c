#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <sys/types.h>
#include <grp.h>
#include <errno.h>

#define SU_VERSION "1.0-car-unrestricted"
#define DEFAULT_SHELL "/system/bin/sh"

static int is_number(const char *s) {
    if (!s || !*s) return 0;
    for (; *s; s++) {
        if (*s < '0' || *s > '9') return 0;
    }
    return 1;
}

int main(int argc, char **argv) {
    uid_t uid = 0;
    gid_t gid = 0;
    const char *shell = DEFAULT_SHELL;
    const char *command = NULL;
    int i = 1;

    while (i < argc) {
        if (strcmp(argv[i], "-v") == 0 || strcmp(argv[i], "--version") == 0) {
            printf("%s\n", SU_VERSION);
            return 0;
        } else if (strcmp(argv[i], "-V") == 0) {
            printf("100\n");
            return 0;
        } else if (strcmp(argv[i], "-c") == 0) {
            if (i + 1 < argc) {
                command = argv[i + 1];
                i += 2;
                break;
            } else {
                fprintf(stderr, "su: -c requires an argument\n");
                return 1;
            }
        } else if (strcmp(argv[i], "-s") == 0) {
            if (i + 1 < argc) {
                shell = argv[i + 1];
                i += 2;
            } else {
                fprintf(stderr, "su: -s requires an argument\n");
                return 1;
            }
        } else if (strcmp(argv[i], "-") == 0 || strcmp(argv[i], "-l") == 0 || strcmp(argv[i], "--login") == 0) {
            i++;
        } else if (strcmp(argv[i], "--") == 0) {
            i++;
            break;
        } else if (argv[i][0] == '-') {
            // Ignore other unknown short flags for compatibility
            i++;
        } else {
            if (strcmp(argv[i], "root") == 0) {
                uid = 0;
                gid = 0;
                i++;
            } else if (is_number(argv[i])) {
                uid = (uid_t)atoi(argv[i]);
                gid = (gid_t)uid;
                i++;
            } else {
                break;
            }
        }
    }

    // Drop supplementary groups and elevate to target uid/gid
    setgroups(0, NULL);
    if (setgid(gid) != 0) {
        fprintf(stderr, "su: setgid(%u) failed: %s\n", gid, strerror(errno));
        return 1;
    }
    if (setuid(uid) != 0) {
        fprintf(stderr, "su: setuid(%u) failed: %s\n", uid, strerror(errno));
        return 1;
    }

    // Ensure standard Android PATH is available
    setenv("PATH", "/sbin:/vendor/bin:/system/sbin:/system/bin:/system/xbin", 0);

    if (command != NULL) {
        // If extra args follow -c, join them into a single command string
        if (i < argc) {
            size_t total_len = strlen(command) + 1;
            for (int j = i; j < argc; j++) {
                total_len += strlen(argv[j]) + 1;
            }
            char *full_cmd = (char *)malloc(total_len);
            if (!full_cmd) {
                fprintf(stderr, "su: out of memory\n");
                return 1;
            }
            strcpy(full_cmd, command);
            for (int j = i; j < argc; j++) {
                strcat(full_cmd, " ");
                strcat(full_cmd, argv[j]);
            }
            char *exec_args[] = { (char *)shell, "-c", full_cmd, NULL };
            execv(shell, exec_args);
            free(full_cmd);
        } else {
            char *exec_args[] = { (char *)shell, "-c", (char *)command, NULL };
            execv(shell, exec_args);
        }
    } else if (i < argc) {
        // Pass remaining arguments directly to shell
        int extra = argc - i;
        char **exec_args = (char **)malloc(sizeof(char *) * (extra + 2));
        if (!exec_args) {
            fprintf(stderr, "su: out of memory\n");
            return 1;
        }
        exec_args[0] = (char *)shell;
        for (int j = 0; j < extra; j++) {
            exec_args[j + 1] = argv[i + j];
        }
        exec_args[extra + 1] = NULL;
        execv(shell, exec_args);
        free(exec_args);
    } else {
        char *exec_args[] = { (char *)shell, NULL };
        execv(shell, exec_args);
    }

    fprintf(stderr, "su: execv(%s) failed: %s\n", shell, strerror(errno));
    return 127;
}
