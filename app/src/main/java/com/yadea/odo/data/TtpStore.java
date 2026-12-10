package com.yadea.odo.data;

import android.content.Context;
import android.content.SharedPreferences;

/** 全量车况的本地快照，各页面与小部件共用。 */
public final class TtpStore {

    private static final String SP = "yadea_ttp";

    private TtpStore() {}

    private static SharedPreferences sp(Context c) {
        return c.getApplicationContext().getSharedPreferences(SP, Context.MODE_PRIVATE);
    }

    public static void save(Context c, TtpData d) {
        sp(c).edit().putString("data", d.toJson()).apply();
    }

    public static TtpData read(Context c) {
        return TtpData.fromJson(sp(c).getString("data", ""));
    }

    public static void clear(Context c) {
        sp(c).edit().remove("data").apply();
    }
}
