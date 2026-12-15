package com.zhaotab.radio;

/** 电台条目，字段与内置 stations.json 一致 */
public class Station {
    public final String id;
    public final String name;
    public final String url;
    public final boolean hls;
    public final String province;   // 省份/地区
    public final String category;   // 分类：音乐/新闻/交通...
    public final String freq;       // 频率，如 "FM 94.7"，可能为空

    public Station(String id, String name, String url, boolean hls,
                   String province, String category, String freq) {
        this.id = id;
        this.name = name;
        this.url = url;
        this.hls = hls;
        this.province = province;
        this.category = category;
        this.freq = freq;
    }

    /** 列表第二行：频率 · 地区 · 分类 */
    public String meta() {
        StringBuilder sb = new StringBuilder();
        if (freq != null && !freq.isEmpty()) sb.append(freq).append(" · ");
        sb.append(province);
        if (category != null && !category.isEmpty()) sb.append(" · ").append(category);
        return sb.toString();
    }
}
