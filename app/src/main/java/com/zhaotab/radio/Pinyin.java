package com.zhaotab.radio;

import java.io.UnsupportedEncodingException;

/**
 * 轻量拼音首字母工具：用 GB2312 区位边界取首字母，无需第三方库。
 * 只用于搜索匹配（首字母/全拼首字母串），不用于显示，匹配失败时退回原字符。
 * API 23 兼容。
 */
public final class Pinyin {

    // GB2312 一级汉字按拼音排序的每个首字母起始区位码
    private static final int[] BOUNDARY = {
            0xB0A1, 0xB0C5, 0xB2C1, 0xB4EE, 0xB6EA, 0xB7A2, 0xB8C1, 0xB9FE,
            0xBBF7, 0xBFA6, 0xC0AC, 0xC2E8, 0xC4C3, 0xC5B6, 0xC5BE, 0xC6DA,
            0xC8BB, 0xC8F6, 0xCBFA, 0xCDDA, 0xCEF4, 0xD1B9, 0xD4D1
    };
    private static final char[] INITIAL = "ABCDEFGHJKLMNOPQRSTWXYZ".toCharArray();

    /** 取单个汉字的首字母；非汉字返回大写原字符 */
    public static char first(char c) {
        if (c < 0x1100) return Character.toUpperCase(c);
        byte[] bytes;
        try {
            bytes = String.valueOf(c).getBytes("GB2312");
        } catch (UnsupportedEncodingException e) {
            return Character.toUpperCase(c);
        }
        if (bytes.length != 2) return Character.toUpperCase(c);
        int code = ((bytes[0] & 0xFF) << 8) | (bytes[1] & 0xFF);
        if (code < BOUNDARY[0] || code > 0xD7F9) return Character.toUpperCase(c);
        for (int i = BOUNDARY.length - 1; i >= 0; i--) {
            if (code >= BOUNDARY[i]) return INITIAL[i];
        }
        return Character.toUpperCase(c);
    }

    /** 取整串首字母，例如 "中国之声" -> "ZGZS"；字母数字保留，标点忽略 */
    public static String initials(String text) {
        if (text == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (Character.isLetterOrDigit(c) || c >= 0x4E00) {
                char f = first(c);
                if ((f >= 'A' && f <= 'Z') || (f >= '0' && f <= '9')) sb.append(f);
            }
        }
        return sb.toString();
    }

    /** 关键词匹配：名称包含（不区分大小写）或首字母串包含关键词 */
    public static boolean matches(String name, String keyword) {
        if (keyword == null || keyword.trim().length() == 0) return true;
        String k = keyword.trim().toUpperCase();
        if (name != null) {
            if (name.toUpperCase().contains(k)) return true;
            if (initials(name).contains(k)) return true;
        }
        return false;
    }
}
