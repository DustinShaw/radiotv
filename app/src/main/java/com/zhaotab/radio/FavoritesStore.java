package com.zhaotab.radio;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * 本地偏好存储（v2.0.0）：收藏、最近播放、上次收听、睡眠定时与导航状态。
 * 全部保存在应用私有 SharedPreferences，不联网、不收集数据、免登录。
 * 电台以稳定 id 为键，目录更新后按 id 重新匹配，改名不失联。
 */
public final class FavoritesStore {

    private static final String PREF = "radio_prefs_v2";
    private static final String K_FAV = "favorites";
    private static final String K_RECENT = "recents";
    private static final String K_LAST = "last_id";
    private static final String K_SLEEP = "sleep_min";
    private static final String K_MODE = "view_mode";
    private static final String K_MUSIC = "music_only";
    private static final String K_REGION = "region";
    private static final String K_FIDX = "filter_index";
    private static final String K_POS = "scroll_pos";
    private static final String K_FOCUS = "focus_id";

    private static final int MAX_RECENT = 20;

    private static SharedPreferences prefs(Context ctx) {
        return ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    /** 稳定 ID：目录里已有 id 时用 id，否则用 name|province 兜底，避免同名跨地区串台 */
    public static String keyOf(Station s) {
        if (s == null) return "";
        if (s.id != null && !s.id.trim().isEmpty()) return "id:" + s.id.trim();
        return "n:" + (s.name == null ? "" : s.name) + "|" + (s.province == null ? "" : s.province);
    }

    private static List<String> split(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null || raw.length() == 0) return out;
        for (String p : raw.split(",")) if (p.length() > 0) out.add(p);
        return out;
    }

    private static String join(List<String> list) {
        StringBuilder sb = new StringBuilder();
        for (String s : list) {
            if (sb.length() > 0) sb.append(',');
            sb.append(s);
        }
        return sb.toString();
    }

    // ---------- 收藏 ----------

    public static Set<String> getFavorites(Context ctx) {
        return new LinkedHashSet<>(split(prefs(ctx).getString(K_FAV, "")));
    }

    public static boolean isFavorite(Context ctx, Station s) {
        return getFavorites(ctx).contains(keyOf(s));
    }

    /** 收藏键列表（保持收藏顺序） */
    public static List<String> getFavoriteKeys(Context ctx) {
        return new ArrayList<>(getFavorites(ctx));
    }

    /** 返回 true 表示已收藏 */
    public static boolean toggleFavorite(Context ctx, Station s) {
        String key = keyOf(s);
        if (key.length() == 0) return false;
        Set<String> fav = getFavorites(ctx);
        boolean nowFav;
        if (fav.contains(key)) { fav.remove(key); nowFav = false; }
        else { fav.add(key); nowFav = true; }
        prefs(ctx).edit().putString(K_FAV, join(new ArrayList<>(fav))).apply();
        return nowFav;
    }

    // ---------- 最近播放 / 上次收听 ----------

    public static List<String> getRecents(Context ctx) {
        return split(prefs(ctx).getString(K_RECENT, ""));
    }

    public static void addRecent(Context ctx, Station s) {
        String key = keyOf(s);
        if (key.length() == 0) return;
        List<String> list = new ArrayList<>();
        list.add(key);
        for (String k : getRecents(ctx)) if (!k.equals(key)) list.add(k);
        if (list.size() > MAX_RECENT) list = new ArrayList<>(list.subList(0, MAX_RECENT));
        prefs(ctx).edit()
                .putString(K_RECENT, join(list))
                .putString(K_LAST, key)
                .apply();
    }

    public static String getLastId(Context ctx) {
        return prefs(ctx).getString(K_LAST, "");
    }

    // ---------- 睡眠定时 ----------

    public static int getSleepMinutes(Context ctx) {
        return prefs(ctx).getInt(K_SLEEP, 0);
    }

    public static void setSleepMinutes(Context ctx, int minutes) {
        prefs(ctx).edit().putInt(K_SLEEP, minutes).apply();
    }

    // ---------- 导航状态记忆 ----------

    /** 视图模式：0=全部电台 1=我的收藏 2=最近播放 */
    public static int getViewMode(Context ctx) { return prefs(ctx).getInt(K_MODE, 0); }
    public static void setViewMode(Context ctx, int mode) { prefs(ctx).edit().putInt(K_MODE, mode).apply(); }

    public static boolean getMusicOnly(Context ctx) { return prefs(ctx).getBoolean(K_MUSIC, false); }
    public static String getRegion(Context ctx) { return prefs(ctx).getString(K_REGION, ""); }
    public static int getFilterIndex(Context ctx) { return prefs(ctx).getInt(K_FIDX, 1); }
    public static int getScrollPos(Context ctx) { return prefs(ctx).getInt(K_POS, 0); }
    public static String getFocusId(Context ctx) { return prefs(ctx).getString(K_FOCUS, ""); }

    public static void saveNav(Context ctx, boolean musicOnly, String region, int filterIndex,
                               int scrollPos, String focusId) {
        prefs(ctx).edit()
                .putBoolean(K_MUSIC, musicOnly)
                .putString(K_REGION, region == null ? "" : region)
                .putInt(K_FIDX, filterIndex)
                .putInt(K_POS, scrollPos)
                .putString(K_FOCUS, focusId)
                .apply();
    }

    /** 按稳定 id 从全量目录中找回电台；收藏/最近记录里的失效台返回 null */
    public static Station find(List<Station> all, String key) {
        if (key == null || key.length() == 0) return null;
        for (Station s : all) if (key.equals(keyOf(s))) return s;
        return null;
    }

    public static List<Station> resolve(Context ctx, List<Station> all, List<String> keys) {
        List<Station> out = new ArrayList<>();
        for (String k : keys) {
            Station s = find(all, k);
            if (s != null) out.add(s);
        }
        return out;
    }
}
