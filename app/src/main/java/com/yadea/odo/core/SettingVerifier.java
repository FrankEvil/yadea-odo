package com.yadea.odo.core;

/** 只比较同车同字段的原始值。读数缺失时传 null，不要用默认值或展示文本补齐。 */
public final class SettingVerifier {
    private SettingVerifier() {}

    enum Verdict {
        MISSING("缺少读数或目标值，无法核验"),
        ALREADY("已是目标值，无需写入"),
        UNCHANGED("读数未变化，未确认生效"),
        MISMATCH("读回值与目标不符"),
        MATCH("读数已变为目标值");

        final String message;
        Verdict(String message) { this.message = message; }
    }

    static boolean missing(String value) {
        if (value == null) return true;
        String clean = value.trim();
        return clean.isEmpty() || "--".equals(clean) || "未上报".equals(clean);
    }

    static Verdict verify(String before, String after, String expected) {
        if (missing(before) || missing(after) || missing(expected)) return Verdict.MISSING;
        if (before.equals(after)) {
            return expected.equals(before) ? Verdict.ALREADY : Verdict.UNCHANGED;
        }
        return expected.equals(after) ? Verdict.MATCH : Verdict.MISMATCH;
    }

    public static String describe(String before, String after, String expected) {
        return verify(before, after, expected).message;
    }
}
