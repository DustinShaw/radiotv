package com.zhaotab.radio;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/** 从 assets/stations.json 读取内置电台目录，无需网络即可显示列表 */
public final class StationStore {

    public static List<Station> load(Context ctx) {
        List<Station> out = new ArrayList<>();
        try {
            InputStream is = ctx.getAssets().open("stations.json");
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) != -1) bos.write(buf, 0, n);
            is.close();
            String json = new String(bos.toByteArray(), StandardCharsets.UTF_8);
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                String freq = o.optString("f", "");
                out.add(new Station(
                        o.optString("id", ""),
                        o.optString("name", ""),
                        o.optString("url", ""),
                        o.optBoolean("hls", false),
                        o.optString("p", ""),
                        o.optString("c", ""),
                        freq
                ));
            }
        } catch (Exception e) {
            out.clear();
        }
        return out;
    }

    /** 原站固定的地区顺序（Ye），与 zhaotab.com/radio 一致 */
    public static final String[] REGION_ORDER = {
            "全国", "北京", "天津", "上海", "重庆", "河北", "山西", "内蒙古", "辽宁", "吉林",
            "黑龙江", "江苏", "浙江", "安徽", "福建", "江西", "山东", "河南", "湖北", "湖南",
            "广东", "广西", "海南", "四川", "贵州", "云南", "西藏", "陕西", "甘肃", "青海",
            "宁夏", "新疆", "香港", "澳门", "其他"
    };

    /** 地区显示名：全国 -> 中央台（与原站一致） */
    public static String regionLabel(String p) {
        return "全国".equals(p) ? "中央台" : p;
    }

    /** 地区排序权重：按原站固定顺序，未知排最后 */
    public static int regionRank(String p) {
        for (int i = 0; i < REGION_ORDER.length; i++) {
            if (REGION_ORDER[i].equals(p)) return i;
        }
        return REGION_ORDER.length;
    }

    /** 是否音乐台（原站波段判定 st：c === "音乐"） */
    public static boolean isMusic(Station s) {
        return "音乐".equals(s.category);
    }

    /** 按原站逻辑排序：地区顺序 -> 频率 -> 名称 */
    public static void sortLikeSite(List<Station> list) {
        java.util.Collections.sort(list, (a, b) -> {
            int r = regionRank(a.province) - regionRank(b.province);
            if (r != 0) return r;
            float fa = freqNum(a.freq), fb = freqNum(b.freq);
            if (fa != fb) return Float.compare(fa, fb);
            return a.name.compareTo(b.name);
        });
    }

    private static float freqNum(String f) {
        // 原站：f ? parseFloat(f.slice(3)) : 999，如 "FM 94.7" -> 94.7
        if (f == null || f.length() < 3) return 999f;
        try { return Float.parseFloat(f.substring(3).trim()); }
        catch (Exception e) { return 999f; }
    }
}
}
