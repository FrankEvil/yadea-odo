package com.yadea.odo.core;

import android.os.Handler;
import android.os.Looper;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** 进程内日志总线，调试页订阅，联调时可直接复制。 */
public final class LogBus {

    public interface Sink { void onLog(String line); }

    private static final int MAX = 500;
    private static final List<String> lines = new ArrayList<>();
    private static final Handler ui = new Handler(Looper.getMainLooper());
    private static Sink sink;
    private static final SimpleDateFormat FMT = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);

    private LogBus() {}

    public static synchronized void add(String tag, String msg) {
        String line = FMT.format(new Date()) + " [" + tag + "] " + msg;
        lines.add(line);
        if (lines.size() > MAX) lines.remove(0);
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
