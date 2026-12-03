package com.example.carrootfix;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

public class LocalAdbClient {
    private static final int A_CNXN = 0x4e584e43;
    private static final int A_AUTH = 0x48545541;
    private static final int A_OPEN = 0x4e45504f;
    private static final int A_OKAY = 0x59414b4f;
    private static final int A_CLSE = 0x45534c43;
    private static final int A_WRTE = 0x45545257;

    private static final int A_VERSION = 0x01000000;
    private static final int MAX_DATA = 4096;

    private final String host;
    private final int port;

    public LocalAdbClient(String host, int port) {
        this.host = host;
        this.port = port;
    }

    private static class AdbMessage {
        int command;
        int arg0;
        int arg1;
        byte[] data;
    }

    public String execShell(String shellCommand) throws IOException {
        try (Socket socket = new Socket()) {
            socket.connect(new InetSocketAddress(host, port), 3000);
            socket.setSoTimeout(10000);

            OutputStream out = socket.getOutputStream();
            DataInputStream in = new DataInputStream(socket.getInputStream());

            // 1. Send CNXN
            byte[] cnxnData = "host::\0".getBytes(StandardCharsets.UTF_8);
            sendMessage(out, A_CNXN, A_VERSION, MAX_DATA, cnxnData);

            // 2. Wait for CNXN response
            AdbMessage resp = readMessage(in);
            if (resp.command == A_AUTH) {
                throw new IOException("车机 ADB 开启了安全认证(AUTH)，无法免密直连，请改用电脑 ADB 推送 su");
            }
            if (resp.command != A_CNXN) {
                throw new IOException("ADB 握手失败，收到未知指令: 0x" + Integer.toHexString(resp.command));
            }

            // 3. Open shell stream
            int localId = 1;
            int remoteId = 0;
            byte[] openData = ("shell:" + shellCommand + "\0").getBytes(StandardCharsets.UTF_8);
            sendMessage(out, A_OPEN, localId, 0, openData);

            ByteArrayOutputStream result = new ByteArrayOutputStream();

            while (true) {
                AdbMessage msg = readMessage(in);
                if (msg.command == A_OKAY) {
                    if (remoteId == 0) {
                        remoteId = msg.arg0;
                    }
                } else if (msg.command == A_WRTE) {
                    if (remoteId == 0) {
                        remoteId = msg.arg0;
                    }
                    if (msg.data != null && msg.data.length > 0) {
                        result.write(msg.data);
                    }
                    sendMessage(out, A_OKAY, localId, remoteId, null);
                } else if (msg.command == A_CLSE) {
                    if (remoteId != 0) {
                        sendMessage(out, A_CLSE, localId, remoteId, null);
                    }
                    break;
                }
            }

            return result.toString("UTF-8");
        }
    }

    private void sendMessage(OutputStream out, int cmd, int arg0, int arg1, byte[] data) throws IOException {
        int len = (data == null) ? 0 : data.length;
        int crc = 0;
        if (data != null) {
            for (byte b : data) {
                crc += (b & 0xFF);
            }
        }
        ByteBuffer header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN);
        header.putInt(cmd);
        header.putInt(arg0);
        header.putInt(arg1);
        header.putInt(len);
        header.putInt(crc);
        header.putInt(cmd ^ 0xFFFFFFFF);
        out.write(header.array());
        if (len > 0) {
            out.write(data);
        }
        out.flush();
    }

    private AdbMessage readMessage(DataInputStream in) throws IOException {
        byte[] headerBytes = new byte[24];
        in.readFully(headerBytes);
        ByteBuffer buf = ByteBuffer.wrap(headerBytes).order(ByteOrder.LITTLE_ENDIAN);

        AdbMessage msg = new AdbMessage();
        msg.command = buf.getInt();
        msg.arg0 = buf.getInt();
        msg.arg1 = buf.getInt();
        int dataLen = buf.getInt();
        buf.getInt(); // crc
        buf.getInt(); // magic

        if (dataLen > 0) {
            msg.data = new byte[dataLen];
            in.readFully(msg.data);
        }
        return msg;
    }
}
