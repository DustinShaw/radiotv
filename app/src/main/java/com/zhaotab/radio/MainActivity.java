package com.zhaotab.radio;

import android.animation.ObjectAnimator;
import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.view.Gravity;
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
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 横屏 TV 电台随身听。
 * 三层结构：主=快捷栏（全部/收藏/最近/搜索）→ 从=分类区（多行）→ 内容=电台列表。
 * 无控制栏、无暂停、无睡眠定时：遥控器上「焦点即确定，列表确定播放，长按确定收藏，返回逐级上移」。
 */
public class MainActivity extends Activity implements RadioService.Callback,
        StationAdapter.Listener, StationUpdate.Callback {

    private static final int MODE_ALL = 0, MODE_FAV = 1, MODE_RECENT = 2;
    private static final int REQ_SEARCH = 7;
    private static final long BACK_WINDOW = 2500L;
    private static final int FILTER_ROWS = 2;   // 分类区行数上限：屏宽排得下 1 行则 1 行，否则 2 行
    private int filterRows = 1;                 // 实际行数（1 或 2）：按屏宽动态决定
    private int filterRow0Count = 1;            // 第一行项数（两行均分时第一行取 ceil）

    private static final String TIP_SCREENOFF = "　MENU熄屏听";
    private static final String HINT_LIST = "▲▼选台　确定播放　长按收藏　▲回分类" + TIP_SCREENOFF;
    private static final String HINT_FILTER = "◀▶选分类　确定锁定　▲▼换行　▲回顶层" + TIP_SCREENOFF;
    private static final String HINT_QUICK = "◀▶焦点即打开　▼进分类" + TIP_SCREENOFF;

    private List<Station> all = new ArrayList<>();
    private List<Station> shown = new ArrayList<>();
    private StationAdapter adapter;
    private TextView tvHint;
    private LinearLayout filterBar, quickBar;
    private HorizontalScrollView quickScroll;
    private RecyclerView rv;
    private List<TextView> filterBtns = new ArrayList<>();   // 分类文字项扁平顺序，索引即 filterIndex

    private int mode = MODE_ALL;
    private int playFromMode = MODE_ALL;              // 当前播放电台来自哪个顶层菜单
    private int playFromFilter = -1;                  // 当前播放电台来自哪个分类项（索引），-1=无
    private Button[] quickModeBtns = new Button[3];   // 全部/收藏/最近，索引对应 MODE_*
    private final Map<View, Runnable> quickActions = new HashMap<>();  // 快捷栏「焦点即确定」动作
    private boolean musicOnly = false;
    private String region = null;
    private List<String> regionKeys = new ArrayList<>();
    private int filterIndex = 1;
    private Station current;                 // 当前播放电台
    private PlayState state = PlayState.IDLE;
    private boolean switching = false;       // 正在自动换源（UI 状态覆盖层）
    private int failStreak = 0;              // 连续连接失败次数（换源也失败才累加）
    private static final int MAX_FAIL_STREAK = 3;
    private boolean autoJump = false;        // 自动跳台中，避免重置 failStreak
    private long lastBackTs = 0;

    // 当前焦点控件呼吸态：焦点迁移时复用到新控件，增强 TV 远距离视觉定位
    private ObjectAnimator breathAnim;
    private View breathView;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_main);

        tvHint = findViewById(R.id.tvHint);
        filterBar = findViewById(R.id.catBar);
        quickBar = findViewById(R.id.quickBar);
        quickScroll = findViewById(R.id.quickScroll);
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

        adapter = new StationAdapter(shown, this);
        rv.setLayoutManager(new LinearLayoutManager(this));
        rv.setAdapter(adapter);
        rv.setFocusable(true);

        buildQuickBar();
        buildFilterBar();
        applyFilter();
        // 续播台作为焦点目标，避免 restoreNav 的异步抢焦点覆盖到别的台
        Station lastToPlay = findLastStation();
        restoreNav(lastToPlay);

        RadioService.setCallback(this);
        RadioService.query(this);
        autoPlayLast(lastToPlay);   // 启动时自动续播上次电台
        getWindow().getDecorView().getViewTreeObserver()
                .addOnGlobalFocusChangeListener(new ViewTreeObserver.OnGlobalFocusChangeListener() {
                    @Override public void onGlobalFocusChanged(final View oldFocus, final View newFocus) {
                        syncFilterHighlight();
                        syncQuickHighlight();
                        updateHint();
                        updateBreath(oldFocus, newFocus);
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

    /** 分类文字项：纯文字超链接式，无按钮底框；焦点/选中态由 link_bg 高亮文字背景 */
    private TextView linkText(String label, View.OnClickListener click) {
        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTag("filter");
        tv.setBackgroundResource(R.drawable.link_bg);
        tv.setTextColor(getResources().getColorStateList(R.drawable.link_text));
        tv.setGravity(Gravity.CENTER);
        tv.setFocusable(true);
        tv.setClickable(true);
        tv.setOnClickListener(click);
        return tv;
    }

    private void buildQuickBar() {
        quickBar.removeAllViews();
        quickActions.clear();
        quickModeBtns[MODE_ALL] = barButton("全部电台", "quick", v -> switchMode(MODE_ALL));
        quickModeBtns[MODE_FAV] = barButton("我的收藏", "quick", v -> switchMode(MODE_FAV));
        quickModeBtns[MODE_RECENT] = barButton("最近播放", "quick", v -> switchMode(MODE_RECENT));
        Button search = barButton("搜索", "quick", v ->
                startActivityForResult(new Intent(this, SearchActivity.class), REQ_SEARCH));
        quickBar.addView(quickModeBtns[MODE_ALL]);
        quickBar.addView(quickModeBtns[MODE_FAV]);
        quickBar.addView(quickModeBtns[MODE_RECENT]);
        quickBar.addView(search);
        // 焦点即确定：把每个快捷按钮绑定到它的动作，供焦点落位时执行
        quickActions.put(quickModeBtns[MODE_ALL], () -> switchMode(MODE_ALL));
        quickActions.put(quickModeBtns[MODE_FAV], () -> switchMode(MODE_FAV));
        quickActions.put(quickModeBtns[MODE_RECENT], () -> switchMode(MODE_RECENT));
        quickActions.put(search, () -> startActivityForResult(new Intent(this, SearchActivity.class), REQ_SEARCH));
    }

    /** 构建分类区：按钮固定两行、动态列数，放进纵向 LinearLayout */
    private void buildFilterBar() {
        filterBar.removeAllViews();
        filterBtns.clear();
        regionKeys.clear();

        addFilter("音乐台");
        addFilter("全部");

        List<Station> base = musicOnly ? musicSubset() : all;
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (Station s : base) {
            String p = s.province == null ? "" : s.province;
            Integer cnt = counts.get(p);   // 不用 Map.getOrDefault（API 24+，Android 6.0 会崩溃）
            counts.put(p, (cnt == null ? 0 : cnt) + 1);
        }
        addRegion("全部地区", null);
        for (String p : StationStore.REGION_ORDER) {
            if (counts.containsKey(p)) addRegion(StationStore.regionLabel(p), p);
        }
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            String p = e.getKey();
            boolean known = false;
            for (String k : StationStore.REGION_ORDER) if (k.equals(p)) { known = true; break; }
            if (!known) addRegion(StationStore.regionLabel(p), p);
        }
        layoutFilterButtons();
        updateFilterFocus(false);
    }

    /** 纯文字排布：以最小可读字号估算一行能否排完——能则 1 行，否则均分 2 行、每行 weight=1 占满。
     *  行数与列数均由屏宽与分类总数动态算出，不写死。 */
    private void layoutFilterButtons() {
        int n = filterBtns.size();
        if (n == 0) return;
        if (filterIndex >= n) filterIndex = n - 1;

        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        int usablePx = dm.widthPixels - Math.round(40 * dm.density);   // 根布局左右各 20dp padding
        float gapPx = 4f * dm.density;

        // 中文=1、ASCII≈0.55 的等效宽度单位：取最长标签反推每格最小宽度
        float maxUnits = 1f;
        for (int i = 0; i < n; i++) {
            String t = filterBtns.get(i).getText().toString();
            float u = 0f;
            for (int j = 0; j < t.length(); j++) u += t.charAt(j) > 0x2E80 ? 1f : 0.55f;
            if (u > maxUnits) maxUnits = u;
        }

        // 以可读字号下限估算：一行最多能放下几个「不折行」的格子；放不下就均分两行
        final float READABLE_SP = 13f;
        float minCellPx = READABLE_SP * dm.density * (maxUnits + 0.5f) + gapPx;
        int maxColsOneRow = (int) (usablePx / minCellPx);
        filterRows = n <= maxColsOneRow ? 1 : FILTER_ROWS;

        int cols = filterRows == 1 ? n : (n + 1) / 2;   // 两行时第一行 ceil(n/2)
        if (cols < 1) cols = 1;
        filterRow0Count = cols;

        float cellPx = usablePx / (float) cols;
        float textSp = cellPx / dm.density / (maxUnits + 0.5f);
        if (textSp > 20f) textSp = 20f;
        if (textSp < 12f) textSp = 12f;

        filterBar.removeAllViews();
        int idx = 0, remaining = n;
        for (int r = 0; r < filterRows && remaining > 0; r++) {
            int count = r == 0 ? filterRow0Count : Math.min(filterRow0Count, remaining);
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setLayoutParams(new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
            for (int c = 0; c < count; c++) {
                TextView tv = filterBtns.get(idx++);
                tv.setTextSize(textSp);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);   // weight=1 等宽填满
                lp.setMargins(0, 0, Math.round(gapPx), 0);
                tv.setLayoutParams(lp);
                row.addView(tv);
            }
            filterBar.addView(row);
            remaining -= count;
        }
    }

    private void addFilter(String label) {
        final int index = filterBtns.size();
        filterBtns.add(linkText(label, v -> onFilterClick(index)));
    }

    private void addRegion(String label, final String p) {
        final int index = filterBtns.size();
        filterBtns.add(linkText(label, v -> onFilterClick(index)));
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
            if (filterIndex < 0 || filterIndex >= filterBtns.size()) return;
            View cur = filterBtns.get(filterIndex);
            if (grabFocus) cur.requestFocus();
            syncFilterHighlight();
        });
    }

    /** 分类区双语义（与快捷栏相同）：
     *  主语义=当前锁定类别 filterIndex：焦点离开时 selected 兜底高亮。
     *  弱语义=播放来源分类 playFromFilter：正在播放 且 来源≠当前类别时，在该项右侧叠橙色小圆点。 */
    private void syncFilterHighlight() {
        if (mode != MODE_ALL) return;
        for (TextView b : filterBtns) {
            b.setSelected(false);
            b.setCompoundDrawablesWithIntrinsicBounds(null, null, null, null);  // 先清圆点
        }
        View f = getCurrentFocus();
        boolean focusInFilter = f != null && inside(f, filterBar);
        if (!focusInFilter && filterIndex >= 0 && filterIndex < filterBtns.size()) {
            filterBtns.get(filterIndex).setSelected(true);
        }
        // 弱语义比较基准 = 当前「查看」的分类：焦点在分类区时取焦点项（移动即刷新），
        // 焦点离开分类区时取已锁定项 filterIndex。与锁定动作解耦，方向键移动即显示/隐藏圆点。
        int viewing = filterIndex;
        if (focusInFilter) {
            int fi = filterBtns.indexOf(f);
            if (fi >= 0) viewing = fi;
        }
        if (current != null && state != PlayState.IDLE
                && playFromFilter >= 0 && playFromFilter < filterBtns.size()
                && playFromFilter != viewing) {
            filterBtns.get(playFromFilter).setCompoundDrawablesWithIntrinsicBounds(
                    null, null, getDrawable(R.drawable.play_dot), null);
        }
    }

    /** 顶层菜单双语义高亮：
     *  主语义=当前浏览模式 mode：焦点在快捷栏时由 state_focused 蓝底体现（不抢 selected），
     *  焦点离开后按 mode selected 兜底高亮（无论是否播放）。
     *  弱语义=播放来源 playFromMode：正在播放 且 来源≠当前模式时，在该按钮右侧叠橙色小圆点。 */
    private void syncQuickHighlight() {
        for (Button b : quickModeBtns) {
            if (b == null) continue;
            b.setSelected(false);
            b.setCompoundDrawablesWithIntrinsicBounds(null, null, null, null);  // 先清圆点
        }
        View f = getCurrentFocus();
        boolean focusInQuick = f != null && (inside(f, quickBar) || f == quickScroll);
        if (!focusInQuick && mode >= 0 && mode < quickModeBtns.length
                && quickModeBtns[mode] != null) {
            quickModeBtns[mode].setSelected(true);   // 主语义：当前所在菜单始终可见
        }
        if (current != null && state != PlayState.IDLE
                && playFromMode >= 0 && playFromMode < quickModeBtns.length
                && playFromMode != mode && quickModeBtns[playFromMode] != null) {
            android.graphics.drawable.Drawable dot = getDrawable(R.drawable.play_dot);
            quickModeBtns[playFromMode].setCompoundDrawablesWithIntrinsicBounds(
                    null, null, dot, null);          // 弱语义：橙色圆点标出播放来源
        }
    }

    /** 焦点控件呼吸态：alpha 明暗循环（1.0↔0.65），焦点迁移时从旧控件移到新控件。
     *  作用于快捷栏/分类文字；列表项已有 EQ 视觉识别，不再加呼吸态。 */
    private void updateBreath(View oldFocus, View newFocus) {
        if (breathAnim != null) {
            breathAnim.cancel();
            breathAnim = null;
        }
        if (breathView != null) {
            breathView.setAlpha(1f);   // 还原，避免列表项复用时残留半透明
            breathView = null;
        }
        if (newFocus == null || newFocus == quickScroll || rowOf(newFocus) == ROW_NONE) return;
        if (rowOf(newFocus) == ROW_LIST) return;   // 列表项用 EQ 识别，不呼吸
        breathView = newFocus;
        breathAnim = ObjectAnimator.ofFloat(newFocus, "alpha", 1f, 0.65f);
        breathAnim.setDuration(1100);
        breathAnim.setRepeatCount(ObjectAnimator.INFINITE);
        breathAnim.setRepeatMode(ObjectAnimator.REVERSE);
        breathAnim.start();
    }

    /** 停止呼吸并还原 alpha（前后台切换时调用） */
    private void stopBreath() {
        if (breathAnim != null) {
            breathAnim.cancel();
            breathAnim = null;
        }
        if (breathView != null) {
            breathView.setAlpha(1f);
            breathView = null;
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
        filterBar.setVisibility(mode == MODE_ALL ? View.VISIBLE : View.GONE);
        updateUI();
    }

    private void switchMode(int newMode) {
        if (newMode == mode) return;
        saveNav();
        mode = newMode;
        FavoritesStore.setViewMode(this, mode);
        applyFilter();
        rv.scrollToPosition(0);
        // 焦点即确定：动作由快捷栏按钮获焦触发，焦点留在快捷栏，不抢到列表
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

    /** 上次播放电台：按稳定 id 找回；目录已下架返回 null */
    private Station findLastStation() {
        String key = FavoritesStore.getLastId(this);
        return key.length() == 0 ? null : FavoritesStore.find(all, key);
    }

    /** 恢复上次的列表位置与焦点电台（不自动播放）。
     *  preferred 非空时优先定位到该台，供续播与焦点保持一致。 */
    private void restoreNav(Station preferred) {
        String focusKey = preferred != null ? FavoritesStore.keyOf(preferred)
                : FavoritesStore.getFocusId(this);
        int target = -1;
        if (focusKey.length() > 0) {
            for (int i = 0; i < shown.size(); i++) {
                if (focusKey.equals(FavoritesStore.keyOf(shown.get(i)))) { target = i; break; }
            }
        }
        if (target < 0) target = Math.min(FavoritesStore.getScrollPos(this), shown.size() - 1);
        final int idx = Math.max(target, 0);
        final String key = focusKey;
        rv.post(() -> {
            rv.scrollToPosition(idx);
            rv.post(() -> {
                View child = rv.findViewWithTag(key);
                if (child != null) child.requestFocus();
                else {
                    View first = rv.getChildAt(0);
                    if (first != null) first.requestFocus();
                }
                syncFilterHighlight();
            });
        });
    }

    /** 启动时自动续播上次电台：不改导航筛选状态，只在列表中定位并播放。 */
    private void autoPlayLast(Station last) {
        if (last != null) playStation(last);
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

    /** 播放电台：唯一入口，按当前 mode 记录来源，焦点留在电台行 */
    private void playStation(Station s) {
        if (s == null) return;
        if (!autoJump) failStreak = 0;   // 手动/新播放清零连续失败计数；自动跳台保留
        current = s;
        playFromMode = mode;
        playFromFilter = filterIndex;   // 记录播放来源分类，供分类区弱语义圆点
        switching = false;
        FavoritesStore.addRecent(this, s);
        FavoritesStore.setViewMode(this, mode);
        Set<String> fav = FavoritesStore.getFavorites(this);
        adapter.setFavorites(fav);
        adapter.setPlaying(s);
        RadioService.play(this, s.name, s.url);
        keepCurrentVisible();
        focusStation(s);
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
                    autoJumpNext();
                }
                updateUI();
            }
        });
    }

    /** 换源仍失败：按 shown 顺序播下一台，末台回 shown[0] 循环。
     *  连续失败 MAX_FAIL_STREAK 次则停手，焦点回列表并提示，避免死循环。 */
    private void autoJumpNext() {
        failStreak++;
        if (failStreak >= MAX_FAIL_STREAK) {
            toast("连续 " + MAX_FAIL_STREAK + " 次连接失败，请手动选台");
            state = PlayState.FAILED;
            switching = false;
            focusRow(ROW_LIST);
            return;
        }
        if (shown.isEmpty()) return;
        String key = current == null ? "" : FavoritesStore.keyOf(current);
        int idx = -1;
        for (int i = 0; i < shown.size(); i++) {
            if (key.equals(FavoritesStore.keyOf(shown.get(i)))) { idx = i; break; }
        }
        int next = (idx + 1) % shown.size();   // idx=-1 时 next=0，从首台开始
        Station s = shown.get(next);
        autoJump = true;
        playStation(s);
        autoJump = false;
        toast("换源失败 · 自动播放下一台：" + s.name);
    }

    // ---------------- 回调与 UI ----------------

    @Override public void onPlayClicked(Station s) { playStation(s); }

    @Override public void onFavoriteClicked(Station s) {
        boolean fav = FavoritesStore.toggleFavorite(this, s);
        adapter.setFavorites(FavoritesStore.getFavorites(this));
        toast(fav ? "已收藏：" + s.name : "已取消收藏：" + s.name);
    }

    @Override public void onState(PlayState st, String name, String detail) {
        state = st;
        if (st == PlayState.PLAYING) failStreak = 0;   // 成功播放，重置连续失败
        adapter.setPlayState(st);                      // 二义图标：EQ / 缓冲旋转
        if (st == PlayState.FAILED && current != null) tryResolveSource();
        updateUI();
    }

    @Override public void onResult(List<Station> data, String source, boolean fromNetwork) {
        if (fromNetwork && data.size() >= 100) {
            all = data;
            StationStore.sortLikeSite(all);
            buildFilterBar();
            filterIndex = Math.min(filterIndex, filterBtns.size() - 1);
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
                // 搜索台可能不属于当前模式/地区：强制回「全部电台+全部地区」并重建分类，
                // 保证它一定出现在 shown，focusStation 才能找到对应行。
                saveNav();
                mode = MODE_ALL;
                FavoritesStore.setViewMode(this, mode);
                region = null;
                musicOnly = false;
                filterIndex = 1;   // 「全部」项（index 0=音乐台, 1=全部, 2=全部地区）
                buildFilterBar();
                applyFilter();
                playStation(s);
                keepCurrentVisible();
            }
        }
    }

    private void updateUI() {
        syncQuickHighlight();
        syncFilterHighlight();
        updateHint();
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
            default: tvHint.setText(HINT_LIST);
        }
    }

    private void toast(String msg) { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show(); }

    // ---------------- 遥控器：单一入口 + 三层矩阵 ----------------
    // 上=回上层　下=进下层　左右=同层移动　确定=执行　长按确定=收藏　返回=逐级上移
    // 主①快捷栏 → 从②分类区（多行） → 内容③列表；收藏/最近模式无②：①⇄③

    private static final int ROW_NONE = -1, ROW_QUICK = 0, ROW_FILTER = 1, ROW_LIST = 2;

    /** 焦点所属层——唯一判定源，导航与提示都用它 */
    private int rowOf(View f) {
        if (f == null) return ROW_NONE;
        if (inside(f, quickBar) || f == quickScroll) return ROW_QUICK;
        if (mode == MODE_ALL && filterBar.getVisibility() == View.VISIBLE
                && inside(f, filterBar)) return ROW_FILTER;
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

    /** 快捷栏行内左右：边界停住 */
    private void moveQuickFocus(int delta) {
        int count = quickBar.getChildCount();
        if (count == 0) return;
        int cur = quickBar.indexOfChild(getCurrentFocus());
        int next;
        if (cur < 0) next = delta > 0 ? 0 : count - 1;
        else {
            next = cur + delta;
            if (next < 0) next = 0;
            if (next >= count) next = count - 1;
        }
        if (next == cur) return;   // 已在边界：焦点未移动，不重复执行「焦点即确定」动作
        View target = quickBar.getChildAt(next);
        if (target instanceof Button) {
            Button b = (Button) target;
            focusQuickButton(b);
            Runnable action = quickActions.get(b);
            if (action != null) action.run();   // 焦点即确定：获焦即执行该入口
        }
    }

    /** 分类区二维移动：dx=±1 同行换按钮（行首/尾停住）；dy=±1 换行（同列，越界返回 false 交上层）。
     *  焦点即确定：焦点落到哪个分类就立即应用该筛选。 */
    private boolean moveFilterFocus(int dx, int dy) {
        if (filterBtns.isEmpty()) return false;
        int n = filterBtns.size();
        int cur = filterBtns.indexOf(getCurrentFocus());
        if (cur < 0) cur = filterIndex;
        // 按实际排布换算行列：第一行 filterRow0Count 个，其余为第二行
        int row, col, rowStart, rowLen;
        if (cur < filterRow0Count) {
            row = 0; col = cur; rowStart = 0; rowLen = Math.min(filterRow0Count, n);
        } else {
            row = 1; col = cur - filterRow0Count; rowStart = filterRow0Count; rowLen = n - filterRow0Count;
        }
        int next;
        if (dx != 0) {
            int nc = col + dx;
            if (nc < 0 || nc >= rowLen) return true;   // 同行边界停住，不跨行
            next = rowStart + nc;
        } else {
            int nextRow = row + dy;
            if (nextRow < 0 || nextRow >= filterRows) return false;   // 越出分类区，交上层
            if (nextRow == 0) {
                next = Math.min(col, Math.min(filterRow0Count, n) - 1);
            } else {
                int len2 = n - filterRow0Count;
                next = filterRow0Count + Math.min(col, len2 - 1);
            }
        }
        focusFilterItem(next);   // 仅移动焦点高亮，不立即改筛选；按确定键才锁定分类
        return true;
    }

    /** 分类区焦点移动：只移动高亮焦点，不改变已锁定的筛选类别 */
    private void focusFilterItem(int index) {
        if (index < 0 || index >= filterBtns.size()) return;
        filterBtns.get(index).requestFocus();
        syncFilterHighlight();
    }

    /** 确定键锁定当前焦点所在分类：应用该筛选并把焦点下移列表 */
    private void lockFilter() {
        int idx = filterBtns.indexOf(getCurrentFocus());
        if (idx < 0) idx = filterIndex;
        selectFilter(idx, false);   // 焦点即将离开分类区，不再抢回
        if (shown.isEmpty()) {
            toast("该分类暂无电台，请换一个");
            final int target = idx;
            filterBar.post(() -> focusFilterItem(target));   // 焦点留在分类区，避免掉到快捷栏
            return;
        }
        focusListFromFilter();
    }

    /** 焦点落到指定层；返回是否成功 */
    private boolean focusRow(int row) {
        switch (row) {
            case ROW_QUICK:
                // 回顶层落到「当前浏览菜单」，而非播放来源
                Button src = mode >= 0 && mode < quickModeBtns.length
                        ? quickModeBtns[mode] : null;
                if (src == null) src = quickModeBtns[MODE_ALL];
                focusQuickButton(src);
                return true;
            case ROW_FILTER:
                if (mode != MODE_ALL || filterBar.getVisibility() != View.VISIBLE) return false;
                updateFilterFocus(true);
                return true;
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
                if (row == ROW_QUICK) moveQuickFocus(-1);
                else if (row == ROW_FILTER) moveFilterFocus(-1, 0);
                return true;
            case KeyEvent.KEYCODE_DPAD_RIGHT:
                if (row == ROW_QUICK) moveQuickFocus(1);
                else if (row == ROW_FILTER) moveFilterFocus(1, 0);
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

    /** 上下跨层。分类区内上下先换行；列表内上下选台，到顶/到底跨层 */
    private void navVertical(int row, int delta) {
        if (delta < 0) {
            switch (row) {
                case ROW_QUICK: return;                 // 顶层停住
                case ROW_FILTER:
                    if (!moveFilterFocus(0, -1)) focusRow(ROW_QUICK);
                    return;
                case ROW_LIST: {
                    int idx = focusedListIndex();
                    if (idx > 0) { focusListIndex(idx - 1); return; }
                    if (!focusRow(ROW_FILTER)) focusRow(ROW_QUICK);   // 列表顶 → 分类 → 顶层
                    return;
                }
                default: return;
            }
        }
        switch (row) {
            case ROW_QUICK:
                if (!focusRow(ROW_FILTER)) focusRow(ROW_LIST);
                return;
            case ROW_FILTER:
                if (!moveFilterFocus(0, 1)) focusRow(ROW_LIST);
                return;
            case ROW_LIST: {
                int idx = focusedListIndex();
                if (idx >= 0 && idx < shown.size() - 1) focusListIndex(idx + 1);
                return;                                   // 列表底停住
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

    /** 确定键：快捷栏为「焦点即确定」故 no-op；分类区=锁定分类并进列表；列表=播放 */
    private void doConfirm(int row) {
        switch (row) {
            case ROW_QUICK:
                return;   // 快捷栏焦点即执行，确定键不重复动作
            case ROW_FILTER:
                lockFilter();
                return;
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
            // 返回逐级上移：列表 → 分类 → 顶层当前菜单按钮 → 二次确认退出
            Button source = mode >= 0 && mode < quickModeBtns.length
                    ? quickModeBtns[mode] : null;
            if (source == null) source = quickModeBtns[MODE_ALL];
            View f = getCurrentFocus();
            if (f != null && inside(f, rv)) {
                if (!focusRow(ROW_FILTER)) focusQuickButton(source);
                return true;
            }
            if (f != null && rowOf(f) == ROW_FILTER) {
                focusQuickButton(source);
                return true;
            }
            if (f != source) { focusQuickButton(source); return true; }

            long now = SystemClock.elapsedRealtime();
            if (now - lastBackTs > BACK_WINDOW) {
                lastBackTs = now;
                toast(current != null && state != PlayState.IDLE
                        ? "再按一次返回将停止播放并退出" : "再按一次返回将退出");
            } else {
                RadioService.stop(this);
                finish();
            }
            return true;
        }

        if (keyCode == KeyEvent.KEYCODE_MENU || keyCode == KeyEvent.KEYCODE_PROG_RED) {
            enterScreenOff(); return true;
        }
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
        updateBreath(null, getCurrentFocus());   // 恢复呼吸
    }

    @Override protected void onPause() {
        saveNav();
        stopBreath();
        super.onPause();
    }

    @Override protected void onDestroy() {
        saveNav();
        stopBreath();
        if (adapter != null) adapter.release();
        RadioService.setCallback(null);
        super.onDestroy();
    }
}
