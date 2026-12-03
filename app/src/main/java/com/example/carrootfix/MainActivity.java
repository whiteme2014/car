package com.example.carrootfix;

import android.app.Activity;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;

public class MainActivity extends Activity {
    private static final String ADB_HOST = "127.0.0.1";
    private static final int ADB_PORT = 5555;

    private TextView statusView;
    private TextView logView;
    private ScrollView scrollView;
    private Button btnCheck;
    private Button btnInstall;
    private Button btnRestore;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(36, 28, 36, 28);

        TextView title = new TextView(this);
        title.setText("车机无限制 Root 修复工具 v1.0 (armv7l)");
        title.setTextSize(20);
        title.setTextColor(Color.BLACK);
        root.addView(title);

        statusView = new TextView(this);
        statusView.setText("状态：点击【检测状态】开始");
        statusView.setTextSize(15);
        statusView.setPadding(0, 12, 0, 16);
        root.addView(statusView);

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.START);

        btnCheck = new Button(this);
        btnCheck.setText("1. 检测状态");

        btnInstall = new Button(this);
        btnInstall.setText("2. 一键替换无限制 SU");

        btnRestore = new Button(this);
        btnRestore.setText("3. 恢复原版备份");

        btnRow.addView(btnCheck);
        btnRow.addView(btnInstall);
        btnRow.addView(btnRestore);
        root.addView(btnRow);

        scrollView = new ScrollView(this);
        LinearLayout.LayoutParams svParams = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f);
        svParams.topMargin = 16;
        scrollView.setLayoutParams(svParams);
        scrollView.setBackgroundColor(Color.parseColor("#F5F5F5"));

        logView = new TextView(this);
        logView.setTextSize(13);
        logView.setPadding(20, 20, 20, 20);
        logView.setTextColor(Color.DKGRAY);
        logView.setText("就绪。将通过本机 ADB (127.0.0.1:5555) 替换 /system/xbin/su。\n");
        scrollView.addView(logView);

        root.addView(scrollView);
        setContentView(root);

        btnCheck.setOnClickListener(v -> runTask(this::doCheck));
        btnInstall.setOnClickListener(v -> runTask(this::doInstall));
        btnRestore.setOnClickListener(v -> runTask(this::doRestore));

        // 启动时自动检测一次
        runTask(this::doCheck);
    }

    private void runTask(Runnable task) {
        setButtonsEnabled(false);
        new Thread(() -> {
            try {
                task.run();
            } catch (Exception e) {
                appendLog("[异常] " + e.getMessage());
            } finally {
                runOnUiThread(() -> setButtonsEnabled(true));
            }
        }).start();
    }

    private void setButtonsEnabled(boolean enabled) {
        btnCheck.setEnabled(enabled);
        btnInstall.setEnabled(enabled);
        btnRestore.setEnabled(enabled);
    }

    private void clearLog() {
        runOnUiThread(() -> logView.setText(""));
    }

    private void appendLog(String line) {
        runOnUiThread(() -> {
            logView.append(line + "\n");
            scrollView.post(() -> scrollView.fullScroll(ScrollView.FOCUS_DOWN));
        });
    }

    private void setStatus(String text, int color) {
        runOnUiThread(() -> {
            statusView.setText(text);
            statusView.setTextColor(color);
        });
    }

    private void doCheck() {
        clearLog();
        appendLog("=== 开始检测环境 ===");

        boolean adbRootOk = false;
        try {
            LocalAdbClient adb = new LocalAdbClient(ADB_HOST, ADB_PORT);
            String idOut = adb.execShell("id").trim();
            appendLog("[本机ADB] id -> " + idOut);
            if (idOut.contains("uid=0")) {
                adbRootOk = true;
            }
        } catch (Exception e) {
            appendLog("[本机ADB] 连接失败: " + e.getMessage());
        }

        String suTest = execLocal("su -c id 2>&1");
        appendLog("[普通App调用su] su -c id ->\n" + suTest.trim());
        boolean suOk = suTest.contains("uid=0");

        String summary = "本机ADB(root): " + (adbRootOk ? "通" : "不通")
                + "   |   su 可用: " + (suOk ? "是 (Root已生效!)" : "否");
        setStatus(summary, suOk ? Color.parseColor("#1B8A3E") : Color.parseColor("#C62828"));
    }

    private void doInstall() {
        clearLog();
        appendLog("=== 开始一键替换无限制 SU ===");

        try {
            // 1. 释放内置的 su 到私有缓存目录
            File extracted = new File(getCacheDir(), "su_unrestricted");
            try (InputStream is = getAssets().open("su");
                 FileOutputStream fos = new FileOutputStream(extracted)) {
                byte[] buf = new byte[4096];
                int n;
                while ((n = is.read(buf)) > 0) {
                    fos.write(buf, 0, n);
                }
            }
            extracted.setReadable(true, false);
            appendLog("1. 已释放内置 su 文件: " + extracted.getAbsolutePath() + " (" + extracted.length() + " 字节)");

            // 2. 通过本机 ADB 替换 /system/xbin/su
            LocalAdbClient adb = new LocalAdbClient(ADB_HOST, ADB_PORT);
            String script = ""
                    + "set -e\n"
                    + "echo '[ADB] 挂载 /system 为可写...'\n"
                    + "mount -o remount,rw /system\n"
                    + "if [ -f /system/xbin/su ] && [ ! -f /system/xbin/su.bak ]; then\n"
                    + "  cp /system/xbin/su /system/xbin/su.bak\n"
                    + "  echo '[ADB] 已备份原 su 到 /system/xbin/su.bak'\n"
                    + "fi\n"
                    + "cp " + extracted.getAbsolutePath() + " /system/xbin/su\n"
                    + "chown 0:0 /system/xbin/su\n"
                    + "chmod 6755 /system/xbin/su\n"
                    + "rm -f /system/bin/su\n"
                    + "ln -s /system/xbin/su /system/bin/su\n"
                    + "sync\n"
                    + "mount -o remount,ro /system\n"
                    + "ls -la /system/xbin/su /system/bin/su\n"
                    + "echo 'REPLACE_SUCCESS'\n";

            appendLog("2. 正在通过本机 ADB 写入系统分区...");
            String out = adb.execShell(script);
            appendLog(out.trim());

            if (!out.contains("REPLACE_SUCCESS")) {
                appendLog("[失败] 写入过程未返回成功标记，请检查上方日志。");
                setStatus("替换失败，请查看日志", Color.parseColor("#C62828"));
                return;
            }

            // 3. 验证普通 App 调用 su
            appendLog("3. 正在验证普通 App 调用 su...");
            String verify = execLocal("su -c id 2>&1");
            appendLog("su -c id -> " + verify.trim());

            if (verify.contains("uid=0")) {
                appendLog("=== 恭喜！无限制 Root 替换并验证成功！ ===");
                setStatus("替换成功！当前 su 可用 (uid=0)", Color.parseColor("#1B8A3E"));
            } else {
                appendLog("[警告] 写入成功但验证未返回 uid=0，请尝试重启车机后再检测。");
                setStatus("写入完成但验证未通过，请查看日志", Color.parseColor("#E65100"));
            }

        } catch (Exception e) {
            appendLog("[错误] " + e.getMessage());
            setStatus("替换出错: " + e.getMessage(), Color.parseColor("#C62828"));
        }
    }

    private void doRestore() {
        clearLog();
        appendLog("=== 开始恢复原版 SU 备份 ===");
        try {
            LocalAdbClient adb = new LocalAdbClient(ADB_HOST, ADB_PORT);
            String script = ""
                    + "if [ ! -f /system/xbin/su.bak ]; then\n"
                    + "  echo 'NO_BACKUP_FOUND'\n"
                    + "  exit 1\n"
                    + "fi\n"
                    + "mount -o remount,rw /system\n"
                    + "cp /system/xbin/su.bak /system/xbin/su\n"
                    + "chown 0:0 /system/xbin/su\n"
                    + "chmod 6755 /system/xbin/su\n"
                    + "sync\n"
                    + "mount -o remount,ro /system\n"
                    + "echo 'RESTORE_SUCCESS'\n";
            String out = adb.execShell(script);
            appendLog(out.trim());
            if (out.contains("RESTORE_SUCCESS")) {
                setStatus("已恢复原版 su 备份", Color.parseColor("#1565C0"));
            } else if (out.contains("NO_BACKUP_FOUND")) {
                setStatus("未找到备份文件 (/system/xbin/su.bak)", Color.parseColor("#E65100"));
            }
        } catch (Exception e) {
            appendLog("[错误] " + e.getMessage());
            setStatus("恢复出错: " + e.getMessage(), Color.parseColor("#C62828"));
        }
    }

    private String execLocal(String cmd) {
        StringBuilder out = new StringBuilder();
        try {
            Process p = Runtime.getRuntime().exec(new String[]{"sh", "-c", cmd});
            BufferedReader br = new BufferedReader(new InputStreamReader(p.getInputStream()));
            BufferedReader err = new BufferedReader(new InputStreamReader(p.getErrorStream()));
            String line;
            while ((line = br.readLine()) != null) out.append(line).append("\n");
            while ((line = err.readLine()) != null) out.append(line).append("\n");
            p.waitFor();
            out.append("(exitCode=").append(p.exitValue()).append(")");
        } catch (Exception e) {
            out.append("[EXCEPTION] ").append(e.getMessage());
        }
        return out.toString();
    }
}
