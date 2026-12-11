package com.yadea.odo.core;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.File;
import java.io.FileWriter;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 进程内日志总线，调试页订阅，联调时可直接复制。
 * 同时输出到：
 *  - logcat，I 级，tag = YadeaOdo（MIUI 会屏蔽第三方 App 的 D 级日志）
 *  - 文件 /sdcard/Android/data/com.yadea.odo/files/yadea_ble.log（超过 1MB 轮转一次）
 */
public final class LogBus {

    public interface Sink { void onLog(String line); }

    public static final String TAG = "YadeaOdo";
    private static final int MAX = 500;
    private static final long FILE_MAX = 1024 * 1024;
    private static final List<String> lines = new ArrayList<>();
    private static final Handler ui = new Handler(Looper.getMainLooper());
    private static final ExecutorService io = Executors.newSingleThreadExecutor();
    private static volatile Sink sink;
    private static File file;
    private static final SimpleDateFormat FMT = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);
    private static final SimpleDateFormat FMT_FILE = new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US);

    private LogBus() {}

    public static synchronized void init(Context c) {
        if (file != null || c == null) return;
        Context app = c.getApplicationContext();
        File dir = app.getExternalFilesDir(null);
        if (dir == null) dir = app.getFilesDir();
        File f = new File(dir, "yadea_ble.log");
        if (f.length() > FILE_MAX) {
            File old = new File(dir, "yadea_ble.log.1");
            old.delete();
            f.renameTo(old);
            f = new File(dir, "yadea_ble.log");
        }
        file = f;
    }

    public static synchronized String filePath() {
        return file == null ? "（未初始化）" : file.getAbsolutePath();
    }

    public static synchronized void add(String tag, String msg) {
        Date now = new Date();
        String line = FMT.format(now) + " [" + tag + "] " + msg;
        Log.i(TAG, "[" + tag + "] " + msg);
        lines.add(line);
        if (lines.size() > MAX) lines.remove(0);
        final File f = file;
        if (f != null) {
            final String fl = FMT_FILE.format(now) + " [" + tag + "] " + msg + "\n";
            io.execute(() -> {
                try (FileWriter w = new FileWriter(f, true)) { w.write(fl); } catch (Exception ignored) {}
            });
        }
        Sink s = sink;
        if (s != null) ui.post(() -> s.onLog(line));
    }

    public static synchronized String dump() {
        StringBuilder sb = new StringBuilder();
        for (String l : lines) sb.append(l).append('\n');
        return sb.toString();
    }

    public static synchronized void clear() { lines.clear(); }

    public static void setSink(Sink s) { sink = s; }
}
