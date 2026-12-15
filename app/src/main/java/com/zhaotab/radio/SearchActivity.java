package com.zhaotab.radio;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.KeyEvent;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

/** v2.0.0 电台搜索：台名关键词 + 拼音首字母（如 ZGZS / CNR），遥控器与输入法均可操作。 */
public class SearchActivity extends Activity implements StationAdapter.Listener {

    private List<Station> all = new ArrayList<>();
    private List<Station> result = new ArrayList<>();
    private StationAdapter adapter;
    private EditText et;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        setContentView(R.layout.activity_search);

        all = StationUpdate.loadCache(this);
        if (all.isEmpty()) all = StationStore.load(this);
        StationStore.sortLikeSite(all);

        et = findViewById(R.id.etSearch);
        TextView count = findViewById(R.id.tvResultCount);
        Button clear = findViewById(R.id.btnClear);
        RecyclerView rv = findViewById(R.id.rvResult);

        adapter = new StationAdapter(result, this);
        rv.setLayoutManager(new LinearLayoutManager(this));
        rv.setAdapter(adapter);
        adapter.setFavorites(FavoritesStore.getFavorites(this));

        et.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }
            @Override public void afterTextChanged(Editable s) {
                filter(s.toString());
                count.setText("找到 " + result.size() + " 个电台");
            }
        });
        clear.setOnClickListener(v -> { et.setText(""); et.requestFocus(); });
        filter("");
        count.setText("共 " + all.size() + " 个电台，输入台名或拼音首字母筛选");
        et.requestFocus();
    }

    private void filter(String keyword) {
        result.clear();
        for (Station s : all) {
            if (Pinyin.matches(s.name, keyword) || Pinyin.matches(s.province, keyword)) result.add(s);
        }
        adapter.notifyDataSetChanged();
    }

    @Override public void onPlayClicked(Station s) {
        Intent data = new Intent();
        data.putExtra("station_key", FavoritesStore.keyOf(s));
        setResult(RESULT_OK, data);
        finish();
    }

    @Override public void onFavoriteClicked(Station s) {
        boolean fav = FavoritesStore.toggleFavorite(this, s);
        adapter.setFavorites(FavoritesStore.getFavorites(this));
        Toast.makeText(this, fav ? "已收藏" : "已取消收藏", Toast.LENGTH_SHORT).show();
    }

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_SEARCH || keyCode == KeyEvent.KEYCODE_ENTER) {
            if (result.size() > 0) {
                View v = ((RecyclerView) findViewById(R.id.rvResult)).getChildAt(0);
                if (v != null) v.requestFocus();
            }
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }
}
