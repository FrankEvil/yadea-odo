package com.yadea.odo.core;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Arrays;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 纯原生轻量静态路网瓦片加载器（零第三方地图 SDK）：
 * - 拉取高德极简浅灰中文路网瓦片（GCJ-02 坐标系，与国内定位零偏移）
 * - 二级缓存：内存 LruCache（48 张） + 磁盘 cacheDir/map_tiles（最多 80 张，~1.5 MB）
 * - 离线/弱网静默降级，绝不抛异常或阻塞主线程
 */
public final class TileMapLoader {

    private static final int MAX_MEM_TILES = 48;
    private static final int MAX_DISK_TILES = 80;
    private static final int CONNECT_TIMEOUT_MS = 4500;
    private static final int READ_TIMEOUT_MS = 6000;

    private static final LruCache<String, Bitmap> MEM = new LruCache<String, Bitmap>(MAX_MEM_TILES);
    private static final Set<String> IN_FLIGHT = ConcurrentHashMap.newKeySet();
    private static final ExecutorService POOL = Executors.newFixedThreadPool(3);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private TileMapLoader() {}

    public static String key(int z, int x, int y) {
        return z + "_" + x + "_" + y;
    }

    /** 仅查内存缓存（用于 View.onDraw 无阻塞绘制） */
    public static Bitmap getMemoryTile(int z, int x, int y) {
        return MEM.get(key(z, x, y));
    }

    /** 异步补齐指定瓦片矩阵；任意一张加载完成后回调 onUpdated（在主线程） */
    public static void prefetchGrid(Context ctx, int z, int xMin, int xMax, int yMin, int yMax,
                                    Runnable onUpdated) {
        final Context app = ctx.getApplicationContext();
        int maxIdx = (1 << z) - 1;
        int cX0 = Math.max(0, xMin), cX1 = Math.min(maxIdx, xMax);
        int cY0 = Math.max(0, yMin), cY1 = Math.min(maxIdx, yMax);
        for (int tx = cX0; tx <= cX1; tx++) {
            for (int ty = cY0; ty <= cY1; ty++) {
                final int fx = tx, fy = ty;
                final String k = key(z, fx, fy);
                if (MEM.get(k) != null) continue;
                if (!IN_FLIGHT.add(k)) continue;
                POOL.execute(() -> {
                    try {
                        Bitmap bmp = loadFromDiskOrNet(app, z, fx, fy, k);
                        if (bmp != null) {
                            MEM.put(k, bmp);
                            if (onUpdated != null) MAIN.post(onUpdated);
                        }
                    } finally {
                        IN_FLIGHT.remove(k);
                    }
                });
            }
        }
    }

    private static Bitmap loadFromDiskOrNet(Context app, int z, int x, int y, String k) {
        File dir = new File(app.getCacheDir(), "map_tiles");
        if (!dir.exists()) dir.mkdirs();
        File file = new File(dir, k + ".png");
        if (file.exists() && file.length() > 100) {
            Bitmap cached = BitmapFactory.decodeFile(file.getAbsolutePath());
            if (cached != null) {
                file.setLastModified(System.currentTimeMillis());
                return cached;
            }
        }
        int sub = (Math.abs(x + y) % 4) + 1;
        String urlStr = String.format(Locale.US,
                "https://webrd0%d.is.autonavi.com/appmaptile?lang=zh_cn&size=1&scale=1&style=8&x=%d&y=%d&z=%d",
                sub, x, y, z);
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14)");
            if (conn.getResponseCode() != 200) return null;
            InputStream in = conn.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream(16384);
            byte[] buf = new byte[4096];
            int n;
            while ((n = in.read(buf)) != -1) bos.write(buf, 0, n);
            in.close();
            byte[] data = bos.toByteArray();
            Bitmap bmp = BitmapFactory.decodeByteArray(data, 0, data.length);
            if (bmp != null) {
                writeQuietly(file, data);
                trimDiskCache(dir);
            }
            return bmp;
        } catch (Exception ignored) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static void writeQuietly(File file, byte[] data) {
        try (FileOutputStream fos = new FileOutputStream(file)) {
            fos.write(data);
        } catch (Exception ignored) {}
    }

    private static void trimDiskCache(File dir) {
        try {
            File[] files = dir.listFiles();
            if (files == null || files.length <= MAX_DISK_TILES) return;
            Arrays.sort(files, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
            int remove = files.length - MAX_DISK_TILES;
            for (int i = 0; i < remove; i++) files[i].delete();
        } catch (Exception ignored) {}
    }
}
