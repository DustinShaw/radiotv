package com.zhaotab.radio;

import android.animation.ValueAnimator;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.LinearInterpolator;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * 三状态分离：焦点由系统 selector 表达；选中（收藏）用星标；正在播放用二义图标：
 *   播放态 ▶ + 右侧 EQ 跳动 / 缓冲态旋转 ProgressBar（CONNECTING/BUFFERING/RECONNECTING/SWITCHING）。
 * 焦点保护：setHasStableIds(true) + 播放/缓冲状态仅局部刷新，避免 notifyDataSetChanged
 * 整表重绑抢走当前播放行焦点。
 * EQ 动画：Adapter 级 ValueAnimator 持续供相位，直接写播放行 4 根柱 scaleY；
 *   不依赖 View 动画，rebind / viewholder 复用 / 息屏均不会让柱子变静止。
 */
public class StationAdapter extends RecyclerView.Adapter<StationAdapter.VH> {

    public interface Listener {
        void onPlayClicked(Station s);
        void onFavoriteClicked(Station s);
    }

    private static final float[] EQ_PHASE = {0f, 0.37f, 0.68f, 0.19f};

    private final List<Station> data;
    private final Listener listener;
    private String playingKey = "";
    private PlayState playState = PlayState.IDLE;
    private Set<String> favorites = Collections.emptySet();

    private ValueAnimator eqEngine;   // 全局相位引擎（与应用生命周期一致）
    private VH eqHolder;              // 当前显示 EQ 的播放行 holder

    public StationAdapter(List<Station> data, Listener listener) {
        this.data = data;
        this.listener = listener;
        setHasStableIds(true);
    }

    public void setPlaying(Station s) {
        String oldKey = playingKey;
        String newKey = FavoritesStore.keyOf(s);
        if (newKey.equals(oldKey)) return;
        playingKey = newKey;
        notifyKey(oldKey);
        notifyKey(newKey);
    }

    /** 播放态 ▶ / 缓冲态旋转图标：只影响正在播放的那一行（局部刷新，保护焦点） */
    public void setPlayState(PlayState st) {
        playState = st == null ? PlayState.IDLE : st;
        notifyKey(playingKey);
    }

    public void setFavorites(Set<String> fav) {
        favorites = fav == null ? Collections.<String>emptySet() : fav;
        notifyDataSetChanged();
    }

    private void notifyKey(String key) {
        if (key == null || key.length() == 0) return;
        for (int i = 0; i < data.size(); i++) {
            if (key.equals(FavoritesStore.keyOf(data.get(i)))) {
                notifyItemChanged(i);
                return;
            }
        }
    }

    /** 释放 EQ 引擎（Activity onDestroy 调用） */
    public void release() {
        if (eqEngine != null) {
            eqEngine.cancel();
            eqEngine = null;
        }
        eqHolder = null;
    }

    private void ensureEqEngine() {
        if (eqEngine != null) return;
        eqEngine = ValueAnimator.ofFloat(0f, 1f);
        eqEngine.setDuration(1400);
        eqEngine.setInterpolator(new LinearInterpolator());
        eqEngine.setRepeatCount(ValueAnimator.INFINITE);
        eqEngine.addUpdateListener(a -> {
            VH h = eqHolder;
            if (h == null) return;
            float p = (Float) a.getAnimatedValue();
            for (int i = 0; i < h.eqBars.length; i++) {
                View b = h.eqBars[i];
                float height = b.getHeight();
                if (height > 0f && b.getPivotY() != height) b.setPivotY(height);
                float s = 0.62f + 0.38f * (float) Math.sin(2 * Math.PI * (p + EQ_PHASE[i]));
                b.setScaleY(s);
            }
        });
        eqEngine.start();
    }

    static class VH extends RecyclerView.ViewHolder {
        TextView play, name, star, meta;
        ProgressBar buffering;
        LinearLayout eq;
        View[] eqBars;
        VH(View v) {
            super(v);
            play = v.findViewById(R.id.itemPlay);
            buffering = v.findViewById(R.id.itemBuffering);
            name = v.findViewById(R.id.itemName);
            star = v.findViewById(R.id.itemStar);
            meta = v.findViewById(R.id.itemMeta);
            eq = v.findViewById(R.id.itemEq);
            eqBars = new View[]{
                    eq.getChildAt(0), eq.getChildAt(1), eq.getChildAt(2), eq.getChildAt(3)
            };
        }
    }

    @Override public VH onCreateViewHolder(ViewGroup parent, int vt) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_station, parent, false);
        return new VH(v);
    }

    @Override public void onBindViewHolder(final VH h, int pos) {
        final Station s = data.get(pos);
        h.name.setText(s.name);
        h.meta.setText(s.meta());
        String key = FavoritesStore.keyOf(s);
        h.itemView.setTag(key);
        boolean playing = key.equals(playingKey);
        boolean buffering = playing && isBuffering(playState);
        boolean showEq = playing && playState == PlayState.PLAYING;
        h.play.setText(playing && !buffering ? "▶" : "");
        h.buffering.setVisibility(buffering ? View.VISIBLE : View.GONE);
        h.star.setText(favorites.contains(key) ? "★" : "☆");
        syncEq(h, showEq);
        h.itemView.setOnClickListener(v -> listener.onPlayClicked(s));
        h.itemView.setOnLongClickListener(v -> {
            listener.onFavoriteClicked(s);
            return true;
        });
    }

    private void syncEq(VH h, boolean show) {
        if (!show) {
            if (eqHolder == h) eqHolder = null;
            h.eq.setVisibility(View.GONE);
            for (View b : h.eqBars) b.setScaleY(1f);
            return;
        }
        h.eq.setVisibility(View.VISIBLE);
        eqHolder = h;
        ensureEqEngine();
        // 首帧即写入，避免短暂显示整齐柱
        float p = eqEngine != null ? (float) eqEngine.getAnimatedValue() : 0f;
        for (int i = 0; i < h.eqBars.length; i++) {
            float height = h.eqBars[i].getHeight();
            if (height > 0f) h.eqBars[i].setPivotY(height);
            h.eqBars[i].setScaleY(0.62f + 0.38f * (float) Math.sin(
                    2 * Math.PI * (p + EQ_PHASE[i])));
        }
    }

    @Override public void onViewRecycled(VH h) {
        if (eqHolder == h) eqHolder = null;
        for (View b : h.eqBars) b.setScaleY(1f);
        super.onViewRecycled(h);
    }

    private static boolean isBuffering(PlayState st) {
        return st == PlayState.CONNECTING || st == PlayState.BUFFERING
                || st == PlayState.RECONNECTING || st == PlayState.SWITCHING;
    }

    @Override public long getItemId(int position) {
        String key = FavoritesStore.keyOf(data.get(position));
        return key.hashCode();
    }

    @Override public int getItemCount() { return data.size(); }
}
