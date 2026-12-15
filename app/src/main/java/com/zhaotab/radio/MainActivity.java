package com.zhaotab.radio;

import android.app.Activity;
import android.os.Bundle;
import android.view.KeyEvent;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/** 横屏 TV 主界面：左侧分类（遥控器左右切换），右侧电台列表（上下选台、确定播放）。 */
public class MainActivity extends Activity implements RadioService.Callback,
        StationAdapter.Listener, StationUpdate.Callback {

    private List<Station> all = new ArrayList<>();
    private List<Station> shown = new ArrayList<>();
    private StationAdapter adapter;
    private TextView tvNow, tvHint;
    private LinearLayout catBar;
    private RecyclerView rv;
    private int catIndex = 0;
    private List<String> cats = new ArrayList<>();
    private Station current;
    private boolean resolving = false;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_main);

        tvNow = findViewById(R.id.tvNow);
        tvHint = findViewById(R.id.tvHint);
        catBar = findViewById(R.id.catBar);
        rv = findViewById(R.id.rvStations);

        all = StationUpdate.loadCache(this);
        if (all.isEmpty()) all = StationStore.load(this);
        cats = StationStore.categories(all);

        adapter = new StationAdapter(shown, this);
        rv.setLayoutManager(new LinearLayoutManager(this));
        rv.setAdapter(adapter);
        rv.setFocusable(true);

        buildCategoryBar();
        applyFilter(0);
        RadioService.setCallback(this);

        tvHint.setText("▲▼ 选台　◀▶ 切换分类　确定 播放　返回 退出");

        // 0 设置：后台静默更新目录；失败不影响使用（有节流）
        if (StationUpdate.shouldCheck(this)) {
            StationUpdate.checkAsync(this, this);
        }
    }

    private void buildCategoryBar() {
        catBar.removeAllViews();
        for (int i = 0; i < cats.size(); i++) {
            final int idx = i;
            Button btn = new Button(this);
            btn.setText(cats.get(i));
            btn.setFocusable(true);
            btn.setBackgroundResource(R.drawable.cat_selector);
            btn.setTextColor(getResources().getColorStateList(R.drawable.cat_text));
            btn.setOnClickListener(v -> applyFilter(idx));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, 0, 8, 0);
            btn.setLayoutParams(lp);
            catBar.addView(btn);
        }
        updateCatFocus();
    }

    private void updateCatFocus() {
        for (int i = 0; i < catBar.getChildCount(); i++) {
            catBar.getChildAt(i).setSelected(i == catIndex);
        }
    }

    private void applyFilter(int idx) {
        catIndex = idx;
        updateCatFocus();
        String cat = cats.get(idx);
        shown.clear();
        if ("全部".equals(cat)) {
            shown.addAll(all);
        } else {
            for (Station s : all) if (cat.equals(s.category)) shown.add(s);
        }
        adapter.notifyDataSetChanged();
        tvNow.setText("共 " + shown.size() + " 个台 · " + cat);
        if (rv.getChildCount() > 0) rv.getChildAt(0).requestFocus();
    }

    @Override public void onPlayClicked(Station s) {
        current = s;
        resolving = false;
        tvNow.setText("正在播放：" + s.name);
        RadioService.play(this, s.name, s.url);
    }

    @Override public void onPlaying(String name) {
        tvNow.setText("正在播放：" + name);
    }

    @Override public void onStopped() {
        tvHint.setText("已停止 · ▲▼ 选台　确定 播放");
    }

    @Override public void onError(String msg) {
        tvNow.setText(current != null ? current.name + " 信号中断，正在换源…" : msg);
        // 地址会变：按台名从 Radio Browser 重新解析最新流地址后自动重播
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
            cats = StationStore.categories(all);
            buildCategoryBar();
            applyFilter(Math.min(catIndex, cats.size() - 1));
            Toast.makeText(this, "目录已更新 · " + data.size() + " 个台", Toast.LENGTH_SHORT).show();
        }
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            RadioService.stop(this);
            finish();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || keyCode == KeyEvent.KEYCODE_DPAD_CENTER) {
            // 焦点在列表上时交给 item 的 onClick 处理播放
            View f = getCurrentFocus();
            if (f == null || f.getParent() != rv) return super.onKeyDown(keyCode, event);
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override protected void onDestroy() {
        RadioService.setCallback(null);
        super.onDestroy();
    }
}
