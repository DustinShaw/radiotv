package com.zhaotab.radio;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.view.KeyEvent;
import android.view.View;
import android.widget.Button;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 横屏 TV 主界面（与原站 zhaotab.com/radio 维度一致）：
 * 顶部两个筛选维度 —— 波段（音乐台/全部）+ 地区（全部地区/中央台/各省带数量）；
 * 右侧电台列表，遥控器上下选台、确定播放；筛选栏左右切换、中心键选中。
 */
public class MainActivity extends Activity implements RadioService.Callback,
        StationAdapter.Listener, StationUpdate.Callback {

    private static final String HINT = "▲▼ 选台　◀▶ 切换筛选　确定 播放　菜单键/播放键 熄屏听　返回 退出";

    private List<Station> all = new ArrayList<>();
    private List<Station> shown = new ArrayList<>();
    private StationAdapter adapter;
    private TextView tvNow, tvHint;
    private LinearLayout filterBar;
    private HorizontalScrollView filterScroll;
    private RecyclerView rv;
    private FrequencyDialView freqDial;
    private VuMeterView vuMeter;

    private boolean musicOnly = false;      // 波段：false=全部，true=音乐台
    private String region = null;           // 地区：null=全部地区
    private List<String> regionKeys = new ArrayList<>();  // 地区栏对应原始 p（null=全部）
    private int filterIndex = 0;            // 当前焦点在筛选栏第几项
    private Station current;                // 当前播放电台（常驻视野 + 高亮）
    private boolean resolving = false;
    private boolean playing = false;        // 是否正在播放（驱动 VU 动画兜底）
    private boolean realLevel = false;      // 是否收到真实电平（Visualizer 可用）

    private final Handler handler = new Handler();
    private long animTick = 0;
    /** 无真实电平时用动画律动兜底，保证画面始终有动态视觉 */
    private final Runnable vuAnim = new Runnable() {
        @Override public void run() {
            if (playing && !realLevel) {
                double a = Math.sin(animTick * 0.7) * 0.5 + Math.sin(animTick * 1.9) * 0.3;
                double b = Math.sin(animTick * 5.3) * 0.12;
                float lvl = (float) (0.45 + a * 0.32 + b);
                if (lvl < 0.08f) lvl = 0.08f;
                if (lvl > 1f) lvl = 1f;
                vuMeter.setLevel(lvl);
                animTick++;
            }
            handler.postDelayed(this, 90);
        }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_main);

        tvNow = findViewById(R.id.tvNow);
        tvHint = findViewById(R.id.tvHint);
        filterBar = findViewById(R.id.catBar);
        filterScroll = findViewById(R.id.filterScroll);
        rv = findViewById(R.id.rvStations);
        freqDial = findViewById(R.id.freqDial);
        vuMeter = findViewById(R.id.vuMeter);

        all = StationUpdate.loadCache(this);
        if (all.isEmpty()) all = StationStore.load(this);
        StationStore.sortLikeSite(all);

        adapter = new StationAdapter(shown, this);
        rv.setLayoutManager(new LinearLayoutManager(this));
        rv.setAdapter(adapter);
        rv.setFocusable(true);

        buildFilterBar();
        applyFilter();
        RadioService.setCallback(this);
        tvHint.setText(HINT);
        handler.post(vuAnim);   // VU 表动画循环（播放时才律动）

        // 0 设置：后台静默更新目录；失败不影响使用（有节流）
        if (StationUpdate.shouldCheck(this)) {
            StationUpdate.checkAsync(this, this);
        }
    }

    /** 构建筛选栏：波段开关 + 地区（全部地区 + 中央台 + 各省，带数量），顺序/计数与原站一致 */
    private void buildFilterBar() {
        filterBar.removeAllViews();
        regionKeys.clear();

        // 波段开关：音乐台 / 全部
        addFilter("音乐台");   // index 0 -> 切换 musicOnly=true
        addFilter("全部");     // index 1 -> 切回 musicOnly=false

        // 地区（按当前波段统计数量）
        List<Station> base = musicOnly ? musicSubset() : all;
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (Station s : base) {
            String p = s.province == null ? "" : s.province;
            Integer cnt = counts.get(p);   // 不用 Map.getOrDefault（API 24+，Android 6.0 会崩溃）
            counts.put(p, (cnt == null ? 0 : cnt) + 1);
        }
        // 全部地区
        addRegion("全部地区", null, base.size());
        // 按原站固定顺序
        for (String p : StationStore.REGION_ORDER) {
            if (counts.containsKey(p)) {
                addRegion(StationStore.regionLabel(p), p, counts.get(p));
            }
        }
        // 其他未列入顺序的地区补在末尾
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            String p = e.getKey();
            boolean known = false;
            for (String k : StationStore.REGION_ORDER) if (k.equals(p)) { known = true; break; }
            if (!known) addRegion(StationStore.regionLabel(p), p, e.getValue());
        }

        updateFilterFocus(false);   // 重建筛选栏时不抢焦点（焦点在列表上）
        highlightCurrentRegion();   // 重建后恢复当前播放地区的橙框标记
    }

    private void addFilter(String label) {
        Button btn = new Button(this);
        btn.setText(label);
        // 可聚焦：遥控器焦点落到标签上，HorizontalScrollView 自动跟随，不会滚出视野
        btn.setBackgroundResource(R.drawable.cat_selector);
        btn.setTextColor(getResources().getColorStateList(R.drawable.cat_text));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 8, 0);
        btn.setLayoutParams(lp);
        filterBar.addView(btn);
    }

    private void addRegion(String label, String p, int count) {
        Button btn = new Button(this);
        btn.setText(label + " " + count);
        btn.setBackgroundResource(R.drawable.cat_selector);
        btn.setTextColor(getResources().getColorStateList(R.drawable.cat_text));
        btn.setTag(p);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 8, 0);
        btn.setLayoutParams(lp);
        filterBar.addView(btn);
        regionKeys.add(p);
    }

    private List<Station> musicSubset() {
        List<Station> out = new ArrayList<>();
        for (Station s : all) if (StationStore.isMusic(s)) out.add(s);
        return out;
    }

    private void updateFilterFocus(final boolean grabFocus) {
        for (int i = 0; i < filterBar.getChildCount(); i++) {
            filterBar.getChildAt(i).setSelected(i == filterIndex);
        }
        // 布局完成后再取坐标：让选中项居中显示，且（用户主动切换时）获得真实焦点
        // 焦点态有蓝底+描边，遥控器一眼可见，不会被滚出视野
        filterBar.post(new Runnable() {
            @Override public void run() {
                View cur = filterBar.getChildAt(filterIndex);
                if (cur == null) return;
                if (grabFocus) cur.requestFocus();
                int target = cur.getLeft() + cur.getWidth() / 2 - filterScroll.getWidth() / 2;
                int max = filterBar.getWidth() - filterScroll.getWidth();
                if (max < 0) max = 0;
                if (target < 0) target = 0;
                if (target > max) target = max;
                filterScroll.scrollTo(target, 0);
            }
        });
    }

    /** 应用筛选：波段 + 地区（与原站 Yt(t,e) 逻辑一致） */
    private void applyFilter() {
        shown.clear();
        List<Station> base = musicOnly ? musicSubset() : all;
        for (Station s : base) {
            if (region == null || region.equals(s.province)) shown.add(s);
        }
        adapter.notifyDataSetChanged();

        String band = musicOnly ? "音乐台" : "全部";
        String area = region == null ? "全部地区" : StationStore.regionLabel(region);
        // 正在播放时标题栏优先显示播放电台，保持视觉焦点；否则显示筛选摘要
        if (playing && current != null) {
            tvNow.setText("▶ " + current.name);
        } else {
            tvNow.setText(band + " · " + area + " · " + shown.size() + " 个台");
        }
        tvHint.setText(HINT);   // 任何筛选操作都恢复正常提示（修复"已停止"残留）
    }

    /** 筛选栏第 index 项被确定：前两项切波段，其余切地区 */
    private void selectFilter(int index) {
        filterIndex = index;
        if (index == 0 || index == 1) {
            boolean newMusic = (index == 0);
            boolean bandChanged = newMusic != musicOnly;
            musicOnly = newMusic;
            if (bandChanged) {
                buildFilterBar();          // 音乐台模式地区数量随波段变化，重建
                filterIndex = index;
            }
        } else {
            region = index - 2 < regionKeys.size() ? regionKeys.get(index - 2) : null;
        }
        updateFilterFocus(true);    // 用户左右键切换：选中标签获得焦点并居中，明确可见
        highlightCurrentRegion();   // 保留当前播放地区标记，避免播放台丢失视觉焦点
        applyFilter();
        rv.scrollToPosition(0);
    }

    /** 当前播放电台滚动到列表可见区域（居中），保证不失去视觉焦点 */
    private void keepCurrentVisible() {
        if (current == null) return;
        int idx = shown.indexOf(current);
        if (idx < 0) return;
        LinearLayoutManager lm = (LinearLayoutManager) rv.getLayoutManager();
        // smoothScrollToPositionInCenter 在部分旧 TV 上不稳，用 scrollToPositionWithOffset 居中
        int first = lm.findFirstVisibleItemPosition();
        int last = lm.findLastVisibleItemPosition();
        if (idx < first || idx > last) {
            int offset = rv.getHeight() / 2;
            rv.post(() -> lm.scrollToPositionWithOffset(idx, offset));
        }
    }

    /** 当前播放电台所在地区标签：保留一个专门的橙框标记，切换筛选时也不丢失 */
    private void highlightCurrentRegion() {
        if (current == null) return;
        String p = current.province == null ? "" : current.province;
        // 找到当前台对应的筛选栏索引：波段项(0/1)之后，regionKeys 从索引2开始
        int target = -1;
        for (int i = 0; i < regionKeys.size(); i++) {
            String rk = regionKeys.get(i) == null ? "" : regionKeys.get(i);
            if (rk.equals(p)) { target = i + 2; break; }
        }
        for (int i = 0; i < filterBar.getChildCount(); i++) {
            View child = filterBar.getChildAt(i);
            // 非选中项才显示播放地区橙框；选中项仍保持蓝色焦点
            if (i == target && i != filterIndex) {
                child.setBackgroundResource(R.drawable.cat_playing);
            } else {
                child.setBackgroundResource(R.drawable.cat_selector);
            }
        }
    }

    /** 熄屏听：仅在正在播放时进入，避免误触黑屏无声音 */
    private void enterScreenOff() {
        if (current == null) {
            Toast.makeText(this, "请先选台播放，再按熄屏听", Toast.LENGTH_SHORT).show();
            return;
        }
        startActivity(new Intent(this, ScreenOffActivity.class));
        overridePendingTransition(0, 0);
    }

    @Override public void onPlayClicked(Station s) {
        current = s;
        resolving = false;
        playing = true;
        realLevel = false;
        tvNow.setText("正在播放：" + s.name);
        freqDial.setFrequency(s.freq);   // 频率刻度指针（无频率自动隐藏）
        vuMeter.reset();
        adapter.setCurrent(s);           // 列表里当前台高亮
        adapter.notifyDataSetChanged();
        keepCurrentVisible();            // 当前台保持在视野内
        highlightCurrentRegion();        // 当前台所在地区标签高亮
        RadioService.play(this, s.name, s.url);
    }

    @Override public void onPlaying(String name) {
        playing = true;
        tvNow.setText("正在播放：" + name);
        tvHint.setText(HINT);        // 播放成功恢复提示，避免"已停止"残留
    }

    @Override public void onStopped() {
        playing = false;
        realLevel = false;
        vuMeter.reset();
        tvHint.setText("已停止 · ▲▼ 选台　确定 播放");
    }

    @Override public void onLevel(float level) {
        // 收到真实电平时以它为准，停用动画兜底
        realLevel = true;
        vuMeter.setLevel(level);
    }

    @Override public void onError(String msg) {
        tvNow.setText(current != null ? current.name + " 信号中断，正在换源…" : msg);
        if (current != null && !resolving) {
            resolving = true;
            StationUpdate.resolveUrlAsync(current.name, new StationUpdate.UrlCallback() {
                @Override public void onUrl(String newUrl) {
                    if (newUrl != null && !newUrl.equals(current.url)) {
                        current = new Station(current.id, current.name, newUrl,
                                newUrl.contains(".m3u8"), current.province,
                                current.category, current.freq);
                        RadioService.play(MainActivity.this, current.name, current.url);
                        tvNow.setText("已换源：" + current.name);
                    } else {
                        tvNow.setText("换源失败，请 ▲▼ 选其他台");
                    }
                    resolving = false;
                }
            });
        }
    }

    @Override public void onResult(List<Station> data, String source, boolean fromNetwork) {
        if (fromNetwork && data.size() >= 100) {
            all = data;
            StationStore.sortLikeSite(all);
            buildFilterBar();
            filterIndex = Math.min(filterIndex, filterBar.getChildCount() - 1);
            applyFilter();
            Toast.makeText(this, "目录已更新 · " + data.size() + " 个台", Toast.LENGTH_SHORT).show();
        }
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            RadioService.stop(this);
            finish();
            return true;
        }

        // 熄屏听快捷键：任意焦点位置直达（列表几百项，方向键几乎无法滚到底部按钮）
        // 覆盖常见 TV 遥控器：菜单键 / 播放暂停键 / 红色键
        if (keyCode == KeyEvent.KEYCODE_MENU
                || keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                || keyCode == KeyEvent.KEYCODE_PROG_RED) {
            enterScreenOff();
            return true;
        }

        View focus = getCurrentFocus();

        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
            // 左右键用于切筛选项（与原站横向筛选一致）
            int delta = keyCode == KeyEvent.KEYCODE_DPAD_LEFT ? -1 : 1;
            int next = filterIndex + delta;
            if (next < 0) next = 0;
            if (next >= filterBar.getChildCount()) next = filterBar.getChildCount() - 1;
            selectFilter(next);
            return true;
        }

        if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            // 列表上移到顶后，焦点回到筛选栏
            if (focus != null && focus.getParent() == rv) {
                int first = ((LinearLayoutManager) rv.getLayoutManager()).findFirstVisibleItemPosition();
                if (first <= 0) {
                    filterBar.getChildAt(filterIndex).requestFocus();
                    return true;
                }
            }
            return super.onKeyDown(keyCode, event);
        }

        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            // 从筛选栏下到列表
            if (focus != null && focus.getParent() == filterBar) {
                View child = rv.getChildAt(0);
                if (child != null) { child.requestFocus(); return true; }
            }
            return super.onKeyDown(keyCode, event);
        }

        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
            // 焦点在筛选栏：确定选中该项
            if (focus != null && focus.getParent() == filterBar) {
                selectFilter(filterIndex);
                return true;
            }
            // 焦点在列表项：由 item 的 onClick 处理播放
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override protected void onDestroy() {
        handler.removeCallbacks(vuAnim);
        RadioService.setCallback(null);
        super.onDestroy();
    }
}
