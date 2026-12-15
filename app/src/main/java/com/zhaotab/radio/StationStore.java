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

    /** 收集所有分类，用于左侧分类栏 */
    public static List<String> categories(List<Station> all) {
        List<String> cats = new ArrayList<>();
        cats.add("全部");
        String[] fixed = {"音乐", "新闻", "交通", "经济", "文艺", "生活", "综合", "戏曲", "体育"};
        for (String f : fixed) {
            boolean exists = false;
            for (Station s : all) if (f.equals(s.category)) { exists = true; break; }
            if (exists && !cats.contains(f)) cats.add(f);
        }
        for (Station s : all) {
            String c = s.category;
            if (c != null && !c.isEmpty() && !cats.contains(c)) cats.add(c);
        }
        return cats;
    }

    /** 收集所有地区，用于地区筛选 */
    public static List<String> provinces(List<Station> all) {
        List<String> ps = new ArrayList<>();
        ps.add("全部");
        for (Station s : all) {
            String p = s.province;
            if (p != null && !p.isEmpty() && !ps.contains(p)) ps.add(p);
        }
        return ps;
    }
}
