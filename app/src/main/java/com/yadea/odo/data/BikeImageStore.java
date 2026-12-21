package com.yadea.odo.data;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;

/**
 * 自定义车辆图片本地存储。
 * 统一压缩到最大边 480px 的 PNG 存放在应用私有目录：
 * - 保留透明通道（支持用户选抠好底的透明车图）
 * - 控制位图体积，避免桌面小部件 RemoteViews 超过 Binder 1MB 上限
 */
public final class BikeImageStore {

    private static final String FILE_NAME = "custom_bike.png";
    private static final int MAX_DIM = 480;

    private BikeImageStore() {}

    private static File file(Context c) {
        return new File(c.getApplicationContext().getFilesDir(), FILE_NAME);
    }

    public static boolean hasCustom(Context c) {
        File f = file(c);
        return f.isFile() && f.length() > 0;
    }

    /** 读取自定义车图；未设置或损坏时返回 null（调用方回退到默认 G26II-M 车图） */
    public static Bitmap loadBitmap(Context c) {
        File f = file(c);
        if (!f.isFile() || f.length() <= 0) return null;
        try {
            return BitmapFactory.decodeFile(f.getAbsolutePath());
        } catch (Throwable ignored) {
            return null;
        }
    }

    /** 从系统相册 Uri 安全解码、按比例缩放并保存为应用内 PNG */
    public static boolean saveFromUri(Context c, Uri uri) {
        if (uri == null) return false;
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream is = c.getContentResolver().openInputStream(uri)) {
                if (is == null) return false;
                BitmapFactory.decodeStream(is, null, bounds);
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false;

            int sample = 1;
            int longSide = Math.max(bounds.outWidth, bounds.outHeight);
            while (longSide / sample > MAX_DIM * 2) sample *= 2;

            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
            Bitmap decoded;
            try (InputStream is = c.getContentResolver().openInputStream(uri)) {
                if (is == null) return false;
                decoded = BitmapFactory.decodeStream(is, null, opts);
            }
            if (decoded == null) return false;

            Bitmap scaled = decoded;
            int w = decoded.getWidth(), h = decoded.getHeight();
            int curMax = Math.max(w, h);
            if (curMax > MAX_DIM) {
                float ratio = MAX_DIM / (float) curMax;
                int nw = Math.max(1, Math.round(w * ratio));
                int nh = Math.max(1, Math.round(h * ratio));
                scaled = Bitmap.createScaledBitmap(decoded, nw, nh, true);
                if (scaled != decoded) decoded.recycle();
            }

            File tmp = new File(c.getApplicationContext().getFilesDir(), FILE_NAME + ".tmp");
            try (FileOutputStream fos = new FileOutputStream(tmp)) {
                if (!scaled.compress(Bitmap.CompressFormat.PNG, 100, fos)) {
                    scaled.recycle();
                    tmp.delete();
                    return false;
                }
            }
            scaled.recycle();

            File target = file(c);
            if (target.exists()) target.delete();
            return tmp.renameTo(target);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 恢复默认车图 */
    public static void clear(Context c) {
        File f = file(c);
        if (f.exists()) f.delete();
    }
}
