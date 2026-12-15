package com.zhaotab.radio;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.recyclerview.widget.RecyclerView;

import java.util.List;

public class StationAdapter extends RecyclerView.Adapter<StationAdapter.VH> {

    public interface Listener { void onPlayClicked(Station s); }

    private final List<Station> data;
    private final Listener listener;
    private Station current;   // 当前播放电台（高亮）

    public StationAdapter(List<Station> data, Listener listener) {
        this.data = data;
        this.listener = listener;
    }

    public void setCurrent(Station s) { this.current = s; }

    static class VH extends RecyclerView.ViewHolder {
        TextView name, meta;
        VH(View v) {
            super(v);
            name = v.findViewById(R.id.itemName);
            meta = v.findViewById(R.id.itemMeta);
        }
    }

    @Override public VH onCreateViewHolder(ViewGroup parent, int vt) {
        View v = LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_station, parent, false);
        return new VH(v);
    }

    @Override public void onBindViewHolder(VH h, int pos) {
        Station s = data.get(pos);
        boolean isCurrent = current != null
                && ((current.id != null && !current.id.isEmpty() && current.id.equals(s.id))
                    || (current.url != null && current.url.equals(s.url)));
        h.name.setText((isCurrent ? "▶ " : "") + s.name);
        h.name.setTextColor(isCurrent ? 0xFFFFD24A : 0xFFFFFFFF);
        h.meta.setText(s.meta());
        h.itemView.setBackgroundColor(isCurrent ? 0xFF2A3348 : 0x00000000);
        h.itemView.setOnClickListener(v -> listener.onPlayClicked(s));
    }

    @Override public int getItemCount() { return data.size(); }
}
