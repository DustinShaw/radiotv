package com.zhaotab.radio;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 电台目录动态更新 + 失效流地址重解析。
 *
 * 借鉴 GitHub 成熟项目 myfm-radio / Michatec/Radio 的做法：
 * 1) 内置 assets —— 首次安装断网也能显示列表（兜底，0 设置）
 * 2) 启动时从原网站解析最新目录 —— 网站更新后 App 自动跟随新流地址
 * 3) 播放失败时按台名从 Radio Browser 多镜像重新解析最新 url —— 地址失效自动换源
 * 4) 成功结果写入本地缓存 —— 下次秒开，失败无损降级到缓存/内置
 *
 * 全部使用 Android 自带 API，不依赖 WebView、不依赖第三方网络库。
 */
public final class StationUpdate {

    private static final String TAG = "StationUpdate";
    private static final String SITE = "https://www.zhaotab.com/radio";
    private static final String CDN = "https://www.zhaotab.com/assets/";
    private static final String CACHE_FILE = "stations_cache.json";
    private static final String PREF = "radio_prefs";
    private static final String KEY_LAST_CHECK = "last_check_ms";
    private static final long CHECK_INTERVAL = 12 * 60 * 60 * 1000L; // 12 小时节流

    // Radio Browser 多镜像（借鉴 myfm-radio）
    private static final String[] RB_HOSTS = {
            "de1.api.radio-browser.info",
            "all.api.radio-browser.info",
            "fr1.api.radio-browser.info"
    };

    public interface Callback {
        void onResult(List<Station> data, String source, boolean fromNetwork);
    }

    public interface UrlCallback {
        void onUrl(String newUrl);
    }

    /** 读取缓存；无缓存返回空列表 */
    public static List<Station> loadCache(Context ctx) {
        try {
            FileInputStream fis = ctx.openFileInput(CACHE_FILE);
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = fis.read(buf)) != -1) bos.write(buf, 0, n);
            fis.close();
            return parseJson(new String(bos.toByteArray(), StandardCharsets.UTF_8));
        } catch (Exception e) {
            return new ArrayList<>();
        }
    }

    public static boolean shouldCheck(Context ctx) {
        try {
            long last = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                    .getLong(KEY_LAST_CHECK, 0L);
            boolean hasCache = ctx.getFileStreamPath(CACHE_FILE).exists();
            if (!hasCache) return true;
            return System.currentTimeMillis() - last >= CHECK_INTERVAL;
        } catch (Exception e) {
            return true;
        }
    }

    /** 异步检查目录更新 */
    public static void checkAsync(final Context ctx, final Callback cb) {
        new Thread(new Runnable() {
            @Override public void run() {
                final List<Station> data = fetchFromSite();
                final boolean ok = data != null && data.size() >= 100;
                if (ok) {
                    try {
                        FileOutputStream fos = ctx.openFileOutput(CACHE_FILE, Context.MODE_PRIVATE);
                        fos.write(toJsonArray(data).toString().getBytes(StandardCharsets.UTF_8));
                        fos.close();
                        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
                                .edit().putLong(KEY_LAST_CHECK, System.currentTimeMillis()).apply();
                    } catch (Exception e) {
                        Log.w(TAG, "save cache failed", e);
                    }
                }
                new android.os.Handler(ctx.getMainLooper()).post(new Runnable() {
                    @Override public void run() {
                        if (ok) cb.onResult(data, "在线目录", true);
                        else cb.onResult(new ArrayList<Station>(), "", false);
                    }
                });
            }
        }, "station-check").start();
    }

    /**
     * 播放失败时按台名从 Radio Browser 重新解析最新流地址（地址会变也不怕）。
     * 借鉴 Michatec/Radio「按稳定标识刷新流地址」与 myfm-radio「多镜像 + url_resolved」。
     */
    public static void resolveUrlAsync(final String stationName, final UrlCallback cb) {
        new Thread(new Runnable() {
            @Override public void run() {
                final String url = resolveByName(stationName);
                new android.os.Handler(android.os.Looper.getMainLooper()).post(new Runnable() {
                    @Override public void run() { cb.onUrl(url); }
                });
            }
        }, "resolve-url").start();
    }

    private static String resolveByName(String name) {
        if (name == null || name.trim().isEmpty()) return null;
        try {
            String path = "/json/stations/search?name=" + URLEncoder.encode(name.trim(), "UTF-8")
                    + "&limit=10&hidebroken=true&order=clickcount&reverse=true";
            for (String host : RB_HOSTS) {
                try {
                    String resp = httpGet("https://" + host + path);
                    if (resp == null) continue;
                    JSONArray arr = new JSONArray(resp);
                    for (int i = 0; i < arr.length(); i++) {
                        JSONObject o = arr.getJSONObject(i);
                        String u = o.optString("url_resolved", "");
                        if (u.isEmpty()) u = o.optString("url", "");
                        if (u.startsWith("http")) return u;
                    }
                } catch (Exception ignored) { }
            }
        } catch (Exception ignored) { }
        return null;
    }

    /** 从原网站解析最新电台目录：index -> RadioPlayer chunk -> Ot=[...] */
    private static List<Station> fetchFromSite() {
        try {
            String html = httpGet(SITE);
            if (html == null || html.isEmpty()) return null;

            Matcher m = Pattern.compile("assets/(RadioPlayer-[A-Za-z0-9_-]+\\.js)").matcher(html);
            if (!m.find()) return null;
            String js = httpGet(CDN + m.group(1));
            if (js == null || js.isEmpty()) return null;

            int idx = js.indexOf("Ot=[");
            if (idx < 0) return null;
            int start = idx + 3;
            int end = matchBracket(js, start);
            if (end <= start) return null;
            String raw = js.substring(start, end + 1);
            String json = raw.replaceAll("([{,])(\\w+):", "$1\"$2\":")
                    .replace("!0", "true").replace("!1", "false");
            List<Station> list = parseJson(json);
            return list.size() >= 100 ? list : null;
        } catch (Exception e) {
            Log.w(TAG, "fetch failed", e);
            return null;
        }
    }

    private static int matchBracket(String s, int start) {
        int depth = 0;
        char quote = 0;
        boolean esc = false;
        for (int i = start; i < s.length(); i++) {
            char c = s.charAt(i);
            if (quote != 0) {
                if (esc) esc = false;
                else if (c == '\\') esc = true;
                else if (c == quote) quote = 0;
                continue;
            }
            if (c == '"' || c == '\'') quote = c;
            else if (c == '[') depth++;
            else if (c == ']') { depth--; if (depth == 0) return i; }
        }
        return -1;
    }

    private static String httpGet(String urlStr) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlStr).openConnection();
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(10000);
        conn.setReadTimeout(15000);
        conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 6.0; TV)");
        try {
            if (conn.getResponseCode() != 200) return null;
            InputStream is = conn.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) != -1) bos.write(buf, 0, n);
            is.close();
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        } finally {
            conn.disconnect();
        }
    }

    private static List<Station> parseJson(String json) {
        List<Station> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                String name = o.optString("name", "");
                String url = o.optString("url", "");
                if (name.isEmpty() || !(url.startsWith("http://") || url.startsWith("https://"))) continue;
                out.add(new Station(
                        o.optString("id", ""), name, url,
                        o.optBoolean("hls", url.contains(".m3u8")),
                        o.optString("p", ""), o.optString("c", ""), o.optString("f", "")));
            }
        } catch (Exception e) {
            Log.w(TAG, "parse failed", e);
        }
        return out;
    }

    private static JSONArray toJsonArray(List<Station> list) throws Exception {
        JSONArray arr = new JSONArray();
        for (Station s : list) {
            JSONObject o = new JSONObject();
            o.put("id", s.id); o.put("name", s.name); o.put("url", s.url);
            o.put("hls", s.hls); o.put("p", s.province); o.put("c", s.category);
            o.put("f", s.freq == null ? "" : s.freq);
            arr.put(o);
        }
        return arr;
    }
}
