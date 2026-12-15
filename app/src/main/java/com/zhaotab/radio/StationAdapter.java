package com.zhaotab.radio;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import java.util.Collections;
import java.util.List;
import java.util.Set;

/**
 * 三状态分离：焦点由系统 selector 表达；选中（收藏）用星标；正在播放用 ▶ 标识。
 * 焦点移动不会改变播放标识，播放电台也不因焦点移动而误变色。
 */
public class StationAdapter extends RecyclerView.Adapter<StationAdapter.VH> {

    public interface Listener {
        void onPlayClicked(Station s);
        void onFavoriteClicked(Station s);
    }

    private final List<Station> data;
    private final Listener listener;
    private String playingKey = "";
    private Set<String> favorites = Collections.emptySet();

    public StationAdapter(List<Station> data, Listener listener) {
        this.data = data;
        this.listener = listener;
    }

    public void setPlaying(Station s) {
        playingKey = FavoritesStore.keyOf(s);
        notifyDataSetChanged();
    }

    public void setFavorites(Set<String> fav) {
        favorites = fav == null ? Collections.<String>emptySet() : fav;
        notifyDataSetChanged();
    }

    static class VH extends RecyclerView.ViewHolder {
        TextView play, name, star, meta;
        VH(View v) {
            super(v);
            play = v.findViewById(R.id.itemPlay);
            name = v.findViewById(R.id.itemName);
            star = v.findViewById(R.id.itemStar);
            meta = v.findViewById(R.id.itemMeta);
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
        h.play.setText(key.equals(playingKey) ? "▶" : "");
        h.star.setText(favorites.contains(key) ? "★" : "☆");
        h.itemView.setOnClickListener(v -> listener.onPlayClicked(s));
        h.itemView.setOnLongClickListener(v -> {
            listener.onFavoriteClicked(s);
            return true;
        });
    }

    @Override public int getItemCount() { return data.size(); }
}
