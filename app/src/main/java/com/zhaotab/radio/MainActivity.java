package com.zhaotab.radio;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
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
import java.util.Set;

/**
 * 横屏 TV 主界面 v2.0.0：
 * 顶部状态 + 快捷入口（全部/收藏/最近/搜索/熄屏听）+ 筛选 + 播放控制条 + 电台列表 + 上下文提示。
 * 焦点 Focus / 选中 Selected / 播放 Playing 三状态彻底分离。
 */
public class MainActivity extends Activity implements RadioService.Callback,
        StationAdapter.Listener, StationUpdate.Callback {

    private static final int MODE_ALL = 0, MODE_FAV = 1, MODE_RECENT = 2;
    private static final int REQ_SEARCH = 7;
    private static final long BACK_WINDOW = 2500L;
    private static final int[] SLEEP_STEPS = {0, 15, 30, 45, 60, 90};

    private static final String HINT_LIST = "▲▼ 选台　确定 播放　长按确定 收藏　▲到顶 回控制条";
    private static final String HINT_FILTER = "◀▶ 移焦点　确定 切类别入列表　▲ 顶层　▼ 控制条";
    private static final String HINT_QUICK = "◀▶ 移焦点　确定 打开　▼ 筛选";
    private static final String HINT_PLAY = "◀▶ 移焦点　确定 执行　▲ 筛选　▼ 列表";

    private List<Station> all = new ArrayList<>();
    private List<Station> shown = new ArrayList<>();
    private StationAdapter adapter;
    private TextView tvNow, tvHint, tvSleep, tvPlayInfo;
    private LinearLayout filterBar, quickBar, playBar;
    private HorizontalScrollView filterScroll, quickScroll;
    private RecyclerView rv;
    private Button btnPlayPause, btnStar;

    private int mode = MODE_ALL;
    private int playFromMode = MODE_ALL;              // 当前播放电台来自哪个顶层菜单
    private Button[] quickModeBtns = new Button[3];   // 全部/收藏/最近，索引对应 MODE_*
    private boolean musicOnly = false;
    private String region = null;
    private List<String> regionKeys = new ArrayList<>();
    private int filterIndex = 1;
    private Station current;                 // 当前播放电台
    private PlayState state = PlayState.IDLE;
    private boolean switching = false;       // 正在自动换源（UI 状态覆盖层）
    private int sleepMinutes = 0;
    private long lastBackTs = 0;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_main);

        tvNow = findViewById(R.id.tvNow);
        tvHint = findViewById(R.id.tvHint);
        tvSleep = findViewById(R.id.tvSleep);
        tvPlayInfo = findViewById(R.id.tvPlayInfo);
        filterBar = findViewById(R.id.catBar);
        filterScroll = findViewById(R.id.filterScroll);
        quickBar = findViewById(R.id.quickBar);
        quickScroll = findViewById(R.id.quickScroll);
        playBar = findViewById(R.id.playBar);
        rv = findViewById(R.id.rvStations);

        all = StationUpdate.loadCache(this);
        if (all.isEmpty()) all = StationStore.load(this);
        StationStore.sortLikeSite(all);

        // 恢复上次导航状态（只恢复界面，不自动出声）
        musicOnly = FavoritesStore.getMusicOnly(this);
        String savedRegion = FavoritesStore.getRegion(this);
        region = savedRegion.length() == 0 ? null : savedRegion;
        filterIndex = FavoritesStore.getFilterIndex(this);
        mode = FavoritesStore.getViewMode(this);
        sleepMinutes = FavoritesStore.getSleepMinutes(this);

        adapter = new StationAdapter(shown, this);
        rv.setLayoutManager(new LinearLayoutManager(this));
        rv.setAdapter(adapter);
        rv.setFocusable(true);

        buildQuickBar();
        buildPlayBar();
        buildFilterBar();
        applyFilter();
        restoreNav();

        RadioService.setCallback(this);
        RadioService.query(this);
        getWindow().getDecorView().getViewTreeObserver()
                .addOnGlobalFocusChangeListener(new ViewTreeObserver.OnGlobalFocusChangeListener() {
                    @Override public void onGlobalFocusChanged(View oldFocus, View newFocus) {
                        syncFilterHighlight();
                        syncQuickHighlight();
                        updateHint();
                    }
                });

        if (StationUpdate.shouldCheck(this)) StationUpdate.checkAsync(this, this);
    }

    // ---------------- 构建栏位 ----------------

    private Button barButton(String label, String tag, View.OnClickListener click) {
        Button btn = new Button(this);
        btn.setText(label);
        btn.setTag(tag);
        btn.setBackgroundResource(R.drawable.cat_selector);
        btn.setTextColor(getResources().getColorStateList(R.drawable.cat_text));
        btn.setTextSize(17f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, 0, 10, 0);
        btn.setLayoutParams(lp);
        btn.setOnClickListener(click);
        return btn;
    }

    private void buildQuickBar() {
        quickBar.removeAllViews();
        quickModeBtns[MODE_ALL] = barButton("全部电台", "quick", v -> switchMode(MODE_ALL));
        quickModeBtns[MODE_FAV] = barButton("我的收藏", "quick", v -> switchMode(MODE_FAV));
        quickModeBtns[MODE_RECENT] = barButton("最近播放", "quick", v -> switchMode(MODE_RECENT));
        quickBar.addView(quickModeBtns[MODE_ALL]);
        quickBar.addView(quickModeBtns[MODE_FAV]);
        quickBar.addView(quickModeBtns[MODE_RECENT]);
        quickBar.addView(barButton("搜索", "quick", v ->
                startActivityForResult(new Intent(this, SearchActivity.class), REQ_SEARCH)));
        quickBar.addView(barButton("熄屏听", "quick", v -> enterScreenOff()));
    }

    private void buildPlayBar() {
        playBar.removeAllViews();
        playBar.addView(barButton("◀ 上一台", "play", v -> stepStation(-1)));
        btnPlayPause = barButton("▶ 播放/继续", "play", v -> togglePlayPause());
        playBar.addView(btnPlayPause);
        playBar.addView(barButton("下一台 ▶", "play", v -> stepStation(1)));
        btnStar = barButton("☆ 收藏", "play", v -> {
            if (current == null) { toast("请先选台播放"); return; }
            boolean fav = FavoritesStore.toggleFavorite(this, current);
            adapter.setFavorites(FavoritesStore.getFavorites(this));
            toast(fav ? "已收藏" : "已取消收藏");
            updatePlayBar();
        });
        playBar.addView(btnStar);
        playBar.addView(barButton("睡眠定时", "play", v -> cycleSleep()));
        playBar.addView(barButton("停止", "play", v -> {
            RadioService.stop(this);
            toast("已停止播放");
        }));
        playBar.addView(tvPlayInfo);
    }

    /** 构建筛选栏：波段开关 + 地区（全部地区 + 中央台 + 各省带数量） */
    private void buildFilterBar() {
        filterBar.removeAllViews();
        regionKeys.clear();

        addFilter("音乐台", 0);
        addFilter("全部", 1);

        List<Station> base = musicOnly ? musicSubset() : all;
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (Station s : base) {
            String p = s.province == null ? "" : s.province;
            Integer cnt = counts.get(p);   // 不用 Map.getOrDefault（API 24+，Android 6.0 会崩溃）
            counts.put(p, (cnt == null ? 0 : cnt) + 1);
        }
        addRegion("全部地区", null, base.size());
        for (String p : StationStore.REGION_ORDER) {
            if (counts.containsKey(p)) addRegion(StationStore.regionLabel(p), p, counts.get(p));
        }
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            String p = e.getKey();
            boolean known = false;
            for (String k : StationStore.REGION_ORDER) if (k.equals(p)) { known = true; break; }
            if (!known) addRegion(StationStore.regionLabel(p), p, e.getValue());
        }
        if (filterIndex >= filterBar.getChildCount()) filterIndex = filterBar.getChildCount() - 1;
        updateFilterFocus(false);
    }

    private void addFilter(String label, final int index) {
        Button btn = barButton(label, "filter", v -> onFilterClick(index));
        filterBar.addView(btn);
    }

    private void addRegion(String label, final String p, int count) {
        Button btn = barButton(label + " " + count, "filter", null);
        btn.setTag("filter");
        btn.setOnClickListener(v -> onFilterClick(filterBar.indexOfChild(btn)));
        filterBar.addView(btn);
        regionKeys.add(p);
    }

    /** 筛选按钮确定：先应用该类别，再把焦点下移列表 */
    private void onFilterClick(final int index) {
        selectFilter(index, false);   // 焦点即将离开筛选栏，不必抢回
        focusListFromFilter();
    }

    private List<Station> musicSubset() {
        List<Station> out = new ArrayList<>();
        for (Station s : all) if (StationStore.isMusic(s)) out.add(s);
        return out;
    }

    private void updateFilterFocus(final boolean grabFocus) {
        filterBar.post(() -> {
            View cur = filterBar.getChildAt(filterIndex);
            if (cur == null) return;
            if (grabFocus) cur.requestFocus();
            // 仅在标签不可见时做最小滚动让它露出，不刻意居中
            int left = cur.getLeft(), right = cur.getRight();
            int sLeft = filterScroll.getScrollX(), sRight = sLeft + filterScroll.getWidth();
            if (left < sLeft) filterScroll.scrollTo(left, 0);
            else if (right > sRight) filterScroll.scrollTo(right - filterScroll.getWidth(), 0);
            syncFilterHighlight();
        });
    }

    /** 焦点在标签栏 → 只有焦点标签高亮；焦点在列表 → 当前筛选类别 selected 兜底高亮 */
    private void syncFilterHighlight() {
        if (mode != MODE_ALL) return;
        for (int i = 0; i < filterBar.getChildCount(); i++) filterBar.getChildAt(i).setSelected(false);
        View f = getCurrentFocus();
        if (f != null && (inside(f, filterBar) || f == filterScroll)) return;
        if (filterIndex >= 0 && filterIndex < filterBar.getChildCount()) {
            filterBar.getChildAt(filterIndex).setSelected(true);
        }
    }

    /** 顶层菜单高亮：焦点在快捷栏 → 只有焦点按钮高亮；
     *  焦点离开且正在播放 → 按播放来源 playFromMode selected 兜底高亮。 */
    private void syncQuickHighlight() {
        for (Button b : quickModeBtns) if (b != null) b.setSelected(false);
        View f = getCurrentFocus();
        if (f != null && (inside(f, quickBar) || f == quickScroll)) return;
        if (current != null && state != PlayState.IDLE
                && playFromMode >= 0 && playFromMode < quickModeBtns.length
                && quickModeBtns[playFromMode] != null) {
            quickModeBtns[playFromMode].setSelected(true);
        }
    }

    // ---------------- 数据 / 模式 ----------------

    private void applyFilter() {
        shown.clear();
        if (mode == MODE_ALL) {
            List<Station> base = musicOnly ? musicSubset() : all;
            for (Station s : base) if (region == null || region.equals(s.province)) shown.add(s);
        } else if (mode == MODE_FAV) {
            shown.addAll(FavoritesStore.resolve(this, all, FavoritesStore.getFavoriteKeys(this)));
        } else {
            shown.addAll(FavoritesStore.resolve(this, all, FavoritesStore.getRecents(this)));
        }
        adapter.notifyDataSetChanged();
        adapter.setPlaying(current);
        filterScroll.setVisibility(mode == MODE_ALL ? View.VISIBLE : View.GONE);
        updateUI();
    }

    private void switchMode(int newMode) {
        if (newMode == mode) return;
        saveNav();
        mode = newMode;
        FavoritesStore.setViewMode(this, mode);
        applyFilter();
        rv.scrollToPosition(0);
        rv.post(() -> {
            View first = rv.getChildAt(0);
            if (first != null) first.requestFocus();
        });
        toast(newMode == MODE_FAV ? "我的收藏" : newMode == MODE_RECENT ? "最近播放" : "全部电台");
    }

    private void selectFilter(int index) { selectFilter(index, true); }

    /** grabFocus 只由显式导航决定，不在这里异步抢焦点（焦点归属唯一入口是 dispatchKeyEvent） */
    private void selectFilter(int index, boolean grabFocus) {
        filterIndex = index;
        if (index == 0 || index == 1) {
            boolean newMusic = index == 0;
            musicOnly = newMusic;
            buildFilterBar();
            filterIndex = index;
        } else {
            region = index - 2 < regionKeys.size() ? regionKeys.get(index - 2) : null;
        }
        updateFilterFocus(grabFocus);
        applyFilter();
        rv.scrollToPosition(0);
    }

    /** 恢复上次的列表位置与焦点电台（不自动播放） */
    private void restoreNav() {
        String focusKey = FavoritesStore.getFocusId(this);
        int target = -1;
        if (focusKey.length() > 0) {
            for (int i = 0; i < shown.size(); i++) {
                if (focusKey.equals(FavoritesStore.keyOf(shown.get(i)))) { target = i; break; }
            }
        }
        if (target < 0) target = Math.min(FavoritesStore.getScrollPos(this), shown.size() - 1);
        final int idx = Math.max(target, 0);
        rv.post(() -> {
            rv.scrollToPosition(idx);
            rv.post(() -> {
                View child = rv.findViewWithTag(FavoritesStore.getFocusId(this));
                if (child != null) child.requestFocus();
                else {
                    View first = rv.getChildAt(0);
                    if (first != null) first.requestFocus();
                }
                syncFilterHighlight();
            });
        });
    }

    private void saveNav() {
        int pos = 0;
        String focusKey = "";
        View f = getCurrentFocus();
        if (f != null && inside(f, rv) && f.getTag() instanceof String) focusKey = (String) f.getTag();
        LinearLayoutManager lm = (LinearLayoutManager) rv.getLayoutManager();
        if (lm != null) pos = Math.max(lm.findFirstVisibleItemPosition(), 0);
        FavoritesStore.saveNav(this, musicOnly, region, filterIndex, pos, focusKey);
    }

    // ---------------- 播放 ----------------

    private void playStation(Station s) { playStation(s, true, true); }

    /** moveFocusToList=true：从列表/搜索发起播放时把焦点还给电台行；
     *  false：从播放控制条发起（上一台/下一台/重试）时焦点必须留在按下的按钮上。
     *  recordSource=true：从列表/搜索点播，按当前 mode 记住播放来源；false：控制条切台，沿用原来源。 */
    private void playStation(Station s, boolean moveFocusToList) { playStation(s, moveFocusToList, false); }

    private void playStation(Station s, boolean moveFocusToList, boolean recordSource) {
        if (s == null) return;
        current = s;
        if (recordSource) playFromMode = mode;
        switching = false;
        FavoritesStore.addRecent(this, s);
        FavoritesStore.setViewMode(this, mode);
        Set<String> fav = FavoritesStore.getFavorites(this);
        adapter.setFavorites(fav);
        adapter.setPlaying(s);
        RadioService.play(this, s.name, s.url);
        keepCurrentVisible();
        if (moveFocusToList) focusStation(s);
        updateUI();
    }

    /** 滚动/刷新后把焦点还给电台行，避免焦点掉到快捷栏导致上下键失效 */
    private void focusStation(final Station s) {
        if (s == null) return;
        final String key = FavoritesStore.keyOf(s);
        rv.post(() -> {
            View v = rv.findViewWithTag(key);
            if (v != null) v.requestFocus();
        });
    }

    /** 筛选栏按确定键：焦点下移到列表。
     *  该筛选下正在播放的台优先；否则落到列表第一项。 */
    private void focusListFromFilter() {
        if (shown.isEmpty()) return;
        String key = current == null ? "" : FavoritesStore.keyOf(current);
        int idx = -1;
        if (key.length() > 0) {
            for (int i = 0; i < shown.size(); i++) {
                if (key.equals(FavoritesStore.keyOf(shown.get(i)))) { idx = i; break; }
            }
        }
        final int target = idx >= 0 ? idx : 0;
        final String targetKey = key;
        final boolean hasPlaying = idx >= 0;
        // 筛选类别切换会 notifyDataSetChanged + 重建标签栏，列表当帧还未 layout，
        // 同步 findViewWithTag 必为 null，焦点会落到快捷栏。等一帧再抢回列表。
        rv.post(() -> {
            rv.scrollToPosition(target);
            rv.post(() -> {
                View v = hasPlaying ? rv.findViewWithTag(targetKey) : null;
                if (v == null) {
                    RecyclerView.ViewHolder vh = rv.findViewHolderForAdapterPosition(target);
                    if (vh != null) v = vh.itemView;
                }
                if (v == null) v = rv.getChildAt(0);
                if (v != null) v.requestFocus();
                syncFilterHighlight();
            });
        });
    }

    /** 当前播放台仅在不可见时最小滚动露出 */
    private void keepCurrentVisible() {
        if (current == null) return;
        String key = FavoritesStore.keyOf(current);
        int idx = -1;
        for (int i = 0; i < shown.size(); i++) {
            if (key.equals(FavoritesStore.keyOf(shown.get(i)))) { idx = i; break; }
        }
        final int target = idx;
        if (target >= 0) rv.post(() -> rv.scrollToPosition(target));
    }

    private void stepStation(int delta) {
        if (shown.isEmpty()) { toast("列表为空"); return; }
        int idx = -1;
        if (current != null) {
            String key = FavoritesStore.keyOf(current);
            for (int i = 0; i < shown.size(); i++) {
                if (key.equals(FavoritesStore.keyOf(shown.get(i)))) { idx = i; break; }
            }
        }
        int next = idx < 0 ? 0 : (idx + delta + shown.size()) % shown.size();
        playStation(shown.get(next), false);   // 焦点留在「上一台/下一台」按钮上
    }

    private void togglePlayPause() {
        if (current == null) {
            if (!shown.isEmpty()) playStation(shown.get(0), false, true);  // 首播：按当前 mode 记录来源
            else toast("请先选台");
        } else if (state == PlayState.PAUSED) {
            RadioService.resume(this);
        } else if (state == PlayState.PLAYING || state == PlayState.BUFFERING
                || state == PlayState.CONNECTING) {
            RadioService.pause(this);
        } else {
            playStation(current, false);   // 失败后重试，焦点留在播放按钮上
        }
    }

    private void cycleSleep() {
        int next = 0;
        for (int m : SLEEP_STEPS) if (m > sleepMinutes) { next = m; break; }
        RadioService.sleep(this, next);
        sleepMinutes = next;
        toast(next == 0 ? "已取消睡眠定时" : "睡眠定时 " + next + " 分钟");
        updateUI();
    }

    private void enterScreenOff() {
        if (current == null) {
            toast("请先选台播放，再按熄屏听");
            return;
        }
        startActivity(new Intent(this, ScreenOffActivity.class));
        overridePendingTransition(0, 0);
    }

    private void tryResolveSource() {
        if (current == null || switching) return;
        switching = true;
        updateUI();
        Station target = current;
        StationUpdate.resolveUrlAsync(target.name, new StationUpdate.UrlCallback() {
            @Override public void onUrl(String newUrl) {
                switching = false;
                if (newUrl != null && !newUrl.equals(target.url)) {
                    current = new Station(target.id, target.name, newUrl,
                            newUrl.contains(".m3u8"), target.province, target.category, target.freq);
                    adapter.setPlaying(current);
                    RadioService.play(MainActivity.this, current.name, current.url);
                    toast("已切换备用音源");
                } else {
                    toast("换源失败 · 请上下键换台");
                    state = PlayState.FAILED;
                }
                updateUI();
            }
        });
    }

    // ---------------- 回调与 UI ----------------

    @Override public void onPlayClicked(Station s) { playStation(s); }

    @Override public void onFavoriteClicked(Station s) {
        boolean fav = FavoritesStore.toggleFavorite(this, s);
        adapter.setFavorites(FavoritesStore.getFavorites(this));
        toast(fav ? "已收藏：" + s.name : "已取消收藏：" + s.name);
        updatePlayBar();
    }

    @Override public void onState(PlayState st, String name, String detail) {
        state = st;
        if (st == PlayState.FAILED && current != null) tryResolveSource();
        updateUI();
    }

    @Override public void onSleepTick(int minutes) { sleepMinutes = minutes; updateUI(); }

    @Override public void onResult(List<Station> data, String source, boolean fromNetwork) {
        if (fromNetwork && data.size() >= 100) {
            all = data;
            StationStore.sortLikeSite(all);
            buildFilterBar();
            filterIndex = Math.min(filterIndex, filterBar.getChildCount() - 1);
            applyFilter();
            toast("目录已更新 · " + data.size() + " 个台");
        }
    }

    @Override protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (req == REQ_SEARCH && result == RESULT_OK && data != null) {
            String key = data.getStringExtra("station_key");
            Station s = FavoritesStore.find(all, key);
            if (s != null) {
                switchMode(MODE_ALL);
                playStation(s);
                keepCurrentVisible();
            }
        }
    }

    private void updateUI() {
        String s = state == PlayState.FAILED && switching ? "正在换源" : state.label;
        tvNow.setText(current == null || state == PlayState.IDLE
                ? "电台随身听　·　选择电台开始收听"
                : "电台随身听　·　" + s + "：" + current.name);
        tvSleep.setText(sleepMinutes > 0 ? "睡眠 " + sleepMinutes + " 分钟" : "");
        updatePlayBar();
        syncQuickHighlight();
        updateHint();
    }

    private void updatePlayBar() {
        if (current == null || state == PlayState.IDLE) {
            tvPlayInfo.setText("未播放 · 选择电台开始收听");
        } else {
            String detail = state == PlayState.FAILED && switching ? "正在尝试备用音源" : state.label;
            tvPlayInfo.setText("▶ " + current.name + " · " + detail);
        }
        if (btnPlayPause != null) {
            btnPlayPause.setText(state == PlayState.PLAYING ? "暂停"
                    : state == PlayState.PAUSED ? "▶ 继续" : "▶ 播放/重试");
        }
        if (btnStar != null) {
            btnStar.setText(current != null && FavoritesStore.isFavorite(this, current)
                    ? "★ 已收藏" : "☆ 收藏");
        }
    }

    /** 焦点可能在 ScrollView 容器上，需要按祖先判断所属区域 */
    private boolean inside(View v, View group) {
        while (v != null) {
            if (v == group) return true;
            v = v.getParent() instanceof View ? (View) v.getParent() : null;
        }
        return false;
    }

    private void updateHint() {
        if (tvHint == null) return;
        switch (rowOf(getCurrentFocus())) {
            case ROW_QUICK: tvHint.setText(HINT_QUICK); break;
            case ROW_FILTER: tvHint.setText(HINT_FILTER); break;
            case ROW_PLAY: tvHint.setText(HINT_PLAY); break;
            default: tvHint.setText(HINT_LIST);
        }
    }

    private void toast(String msg) { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show(); }

    // ---------------- 遥控器：单一入口 + 四行矩阵 ----------------
    // 矩阵（行：①快捷栏 / ②筛选栏 / ③控制条 / ④列表）：
    //   上   ①停住   ②→①      ③→②      ④→③
    //   下   ①→②    ②→③      ③→④      ④停住
    //   左   行内移  行内移    行内移    忽略
    //   右   行内移  行内移    行内移    忽略
    //   确定 执行    切类别入列表 执行   播放该台
    // 收藏/最近模式无②：①⇄③⇄④

    private static final int ROW_NONE = -1, ROW_QUICK = 0, ROW_FILTER = 1,
            ROW_PLAY = 2, ROW_LIST = 3;

    /** 焦点所属行——唯一判定源，导航与提示都用它 */
    private int rowOf(View f) {
        if (f == null) return ROW_NONE;
        if (inside(f, quickBar) || f == quickScroll) return ROW_QUICK;
        if (mode == MODE_ALL && filterScroll.getVisibility() == View.VISIBLE
                && (inside(f, filterBar) || f == filterScroll)) return ROW_FILTER;
        if (inside(f, playBar)) return ROW_PLAY;
        if (inside(f, rv)) return ROW_LIST;
        return ROW_NONE;
    }

    /** 把焦点移到快捷栏指定按钮，仅在不可见时最小滚动露出 */
    private void focusQuickButton(final Button target) {
        if (target == null) return;
        target.post(() -> {
            int left = target.getLeft(), right = target.getRight();
            int sLeft = quickScroll.getScrollX(), sRight = sLeft + quickScroll.getWidth();
            if (left < sLeft) quickScroll.scrollTo(left, 0);
            else if (right > sRight) quickScroll.scrollTo(right - quickScroll.getWidth(), 0);
            target.requestFocus();
        });
    }

    /** 行内左右移动：到边界就停在边界，不交给系统（否则会跨行） */
    private void moveFocusInRow(LinearLayout row, int delta) {
        List<View> items = new ArrayList<>();
        for (int i = 0; i < row.getChildCount(); i++) {
            View v = row.getChildAt(i);
            if (v.isFocusable()) items.add(v);
        }
        if (items.isEmpty()) return;
        int cur = items.indexOf(getCurrentFocus());
        int next;
        if (cur < 0) next = delta > 0 ? 0 : items.size() - 1;
        else {
            next = cur + delta;
            if (next < 0) next = 0;
            if (next >= items.size()) next = items.size() - 1;
        }
        View target = items.get(next);
        if (row == quickBar && target instanceof Button) focusQuickButton((Button) target);
        else target.requestFocus();
    }

    /** 焦点落到指定行；返回是否成功（空列表/无目标返回 false） */
    private boolean focusRow(int row) {
        switch (row) {
            case ROW_QUICK:
                Button src = playFromMode >= 0 && playFromMode < quickModeBtns.length
                        ? quickModeBtns[playFromMode] : null;
                if (src == null) src = quickModeBtns[MODE_ALL];
                focusQuickButton(src);
                return true;
            case ROW_FILTER:
                if (mode != MODE_ALL || filterScroll.getVisibility() != View.VISIBLE) return false;
                updateFilterFocus(true);
                return true;
            case ROW_PLAY: {
                View target = playBar.getChildAt(0);
                if (target == null) return false;
                target.requestFocus();
                return true;
            }
            case ROW_LIST:
                if (shown.isEmpty()) return false;
                focusListFromFilter();
                return true;
            default:
                return false;
        }
    }

    /** 唯一按键入口：Button 会先消费按键，onKeyDown 收不到，必须在此统一拦截 */
    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        int action = event.getAction();

        // 返回/菜单/媒体/搜索键不属五键矩阵，走原有 onKeyDown
        if (code == KeyEvent.KEYCODE_BACK || code == KeyEvent.KEYCODE_MENU
                || code == KeyEvent.KEYCODE_PROG_RED || code == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                || code == KeyEvent.KEYCODE_SEARCH) {
            return super.dispatchKeyEvent(event);
        }

        if (code != KeyEvent.KEYCODE_DPAD_UP && code != KeyEvent.KEYCODE_DPAD_DOWN
                && code != KeyEvent.KEYCODE_DPAD_LEFT && code != KeyEvent.KEYCODE_DPAD_RIGHT
                && code != KeyEvent.KEYCODE_DPAD_CENTER && code != KeyEvent.KEYCODE_ENTER) {
            return super.dispatchKeyEvent(event);
        }

        // 长按确定（列表内）＝收藏；在 ACTION_DOWN 起计时，UP 取消
        if (code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER) {
            if (event.getRepeatCount() > 0) return true;
            if (action == KeyEvent.ACTION_DOWN) {
                confirmFired = false;
                navHandler.removeCallbacks(confirmLongPress);
                navHandler.postDelayed(confirmLongPress, 600);
                return true;
            }
            if (action == KeyEvent.ACTION_UP) {
                navHandler.removeCallbacks(confirmLongPress);
                if (!confirmFired) doConfirm(rowOf(getCurrentFocus()));
                return true;
            }
        }

        // 方向键只在 DOWN 处理一次，UP 直接吞掉，避免系统默认导航叠加
        if (action != KeyEvent.ACTION_DOWN) return true;
        if (event.getRepeatCount() > 0 && code != KeyEvent.KEYCODE_DPAD_UP
                && code != KeyEvent.KEYCODE_DPAD_DOWN) return true;

        int row = rowOf(getCurrentFocus());
        switch (code) {
            case KeyEvent.KEYCODE_DPAD_LEFT:
                if (row == ROW_QUICK || row == ROW_FILTER || row == ROW_PLAY)
                    moveFocusInRow(row == ROW_QUICK ? quickBar
                            : row == ROW_FILTER ? filterBar : playBar, -1);
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (row == ROW_QUICK || row == ROW_FILTER || row == ROW_PLAY)
                    moveFocusInRow(row == ROW_QUICK ? quickBar
                            : row == ROW_FILTER ? filterBar : playBar, 1);
                return true;
            case KeyEvent.KEYCODE_DPAD_UP:
                navVertical(row, -1);
                return true;
            case KeyEvent.KEYCODE_DPAD_DOWN:
                navVertical(row, 1);
                return true;
            default:
                return true;
        }
    }

    /** 上下跨行。列表内上键：列表未到顶仍选台，到顶才跨到③；列表下键到底停住 */
    private void navVertical(int row, int delta) {
        if (delta < 0) {
            switch (row) {
                case ROW_QUICK: return;                 // ①顶层停住
                case ROW_FILTER: focusRow(ROW_QUICK); return;
                case ROW_PLAY:
                    if (!focusRow(ROW_FILTER)) focusRow(ROW_QUICK);
                    return;
                case ROW_LIST: {
                    int idx = focusedListIndex();
                    if (idx > 0) { focusListIndex(idx - 1); return; }
                    focusRow(ROW_PLAY);   // 列表顶 → ③
                    return;
                }
                default: return;
            }
        }
        switch (row) {
            case ROW_QUICK:
                if (!focusRow(ROW_FILTER)) focusRow(ROW_PLAY);
                return;
            case ROW_FILTER: focusRow(ROW_PLAY); return;
            case ROW_PLAY: focusRow(ROW_LIST); return;
            case ROW_LIST: {
                int idx = focusedListIndex();
                if (idx >= 0 && idx < shown.size() - 1) focusListIndex(idx + 1);
                return;                                   // ④底层停住
            }
            default: return;
        }
    }

    /** 当前焦点电台在 shown 中的下标；焦点不在列表上返回 -1 */
    private int focusedListIndex() {
        Station s = stationOfFocus();
        if (s == null) return -1;
        String key = FavoritesStore.keyOf(s);
        for (int i = 0; i < shown.size(); i++)
            if (key.equals(FavoritesStore.keyOf(shown.get(i)))) return i;
        return -1;
    }

    /** 焦点移到列表指定下标，必要时先滚动露出 */
    private void focusListIndex(int idx) {
        if (idx < 0 || idx >= shown.size()) return;
        rv.scrollToPosition(idx);
        rv.post(() -> {
            View v = rv.findViewWithTag(FavoritesStore.keyOf(shown.get(idx)));
            if (v != null) v.requestFocus();
        });
    }

    private final Handler navHandler = new Handler();
    private boolean confirmFired;
    private final Runnable confirmLongPress = () -> {
        if (rowOf(getCurrentFocus()) == ROW_LIST) {
            Station s = stationOfFocus();
            if (s != null) { onFavoriteClicked(s); confirmFired = true; }
        }
    };

    /** 确定键：按行执行对应动作 */
    private void doConfirm(int row) {
        View f = getCurrentFocus();
        switch (row) {
            case ROW_QUICK:
            case ROW_PLAY:
                if (f instanceof Button) ((Button) f).performClick();
                return;
            case ROW_FILTER: {
                int idx = filterBar.indexOfChild(f);
                if (idx < 0) idx = filterIndex;
                onFilterClick(idx);
                return;
            }
            case ROW_LIST: {
                Station s = stationOfFocus();
                if (s != null) playStation(s);
                return;
            }
            default:
        }
    }

    private Station stationOfFocus() {
        View f = getCurrentFocus();
        while (f != null && !(f.getParent() instanceof RecyclerView)) {
            ViewParent p = f.getParent();
            if (!(p instanceof View)) return null;
            f = (View) p;
        }
        if (f == null) return null;
        Object tag = f.getTag();
        if (!(tag instanceof String)) return null;
        for (Station s : shown) if (tag.equals(FavoritesStore.keyOf(s))) return s;
        return null;
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            // 播放中返回按焦点层级逐级上移：列表 → 控制条 → 筛选栏 → 顶层来源按钮 → 二次确认退出
            if (current != null && state != PlayState.IDLE) {
                Button source = playFromMode >= 0 && playFromMode < quickModeBtns.length
                        ? quickModeBtns[playFromMode] : null;
                if (source == null) source = quickModeBtns[MODE_ALL];
                View f = getCurrentFocus();
                if (f != source) {
                    if (f != null && inside(f, rv)) {
                        View target = playBar.getChildAt(0);
                        if (target != null) { target.requestFocus(); return true; }
                    } else if (f != null && inside(f, playBar)) {
                        if (mode == MODE_ALL && filterScroll.getVisibility() == View.VISIBLE) {
                            updateFilterFocus(true);
                        } else {
                            focusQuickButton(source);
                        }
                        return true;
                    }
                    focusQuickButton(source);
                    return true;
                }
                long now = SystemClock.elapsedRealtime();
                if (now - lastBackTs > BACK_WINDOW) {
                    lastBackTs = now;
                    toast("再按一次返回将停止播放并退出");
                } else {
                    RadioService.stop(this);
                    finish();
                }
                return true;
            }
            if (mode != MODE_ALL) { switchMode(MODE_ALL); return true; }
            RadioService.stop(this);
            finish();
            return true;
        }

        if (keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_PROG_RED) {
            enterScreenOff(); return true;
        }
        if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) { togglePlayPause(); return true; }
        if (keyCode == KeyEvent.KEYCODE_SEARCH) {
            startActivityForResult(new Intent(this, SearchActivity.class), REQ_SEARCH);
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override protected void onResume() {
        super.onResume();
        RadioService.setCallback(this);
        RadioService.query(this);
        updateUI();
    }

    @Override protected void onPause() {
        saveNav();
        super.onPause();
    }

    @Override protected void onDestroy() {
        saveNav();
        RadioService.setCallback(null);
        super.onDestroy();
    }
}
