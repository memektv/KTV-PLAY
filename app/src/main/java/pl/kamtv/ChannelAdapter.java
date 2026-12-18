package pl.kamtv;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.List;

public class ChannelAdapter extends RecyclerView.Adapter<ChannelAdapter.VH> {
    public interface Listener {
        void onFocus(int pos);
        void onPick(int pos);
        void onLongPick(int pos);
    }

    static final Object EPG = new Object();

    private final List<Channel> data;
    private final Listener l;
    private final PiconLoader picons;
    private final int piconH;
    private Source client;
    private int playing = -1;

    public ChannelAdapter(List<Channel> data, Listener l, PiconLoader picons, int piconH) {
        this.data = data;
        this.l = l;
        this.picons = picons;
        this.piconH = piconH;
        setHasStableIds(true);
    }

    public void setClient(Source c) { client = c; }

    public void setPlaying(int pos) {
        int old = playing;
        playing = pos;
        if (old >= 0) notifyItemChanged(old, EPG);
        if (pos >= 0) notifyItemChanged(pos, EPG);
    }

    @Override public long getItemId(int position) { return data.get(position).sref.hashCode() * 31L + position; }

    @Override public int getItemCount() { return data.size(); }

    @NonNull @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_channel, parent, false);
        VH vh = new VH(v);
        v.setOnFocusChangeListener((view, has) -> {
            vh.prog.setLook(has);
            int p = vh.getBindingAdapterPosition();
            if (has && p != RecyclerView.NO_POSITION) l.onFocus(p);
        });
        v.setOnClickListener(view -> {
            int p = vh.getBindingAdapterPosition();
            if (p != RecyclerView.NO_POSITION) l.onPick(p);
        });
        v.setOnLongClickListener(view -> {
            int p = vh.getBindingAdapterPosition();
            if (p != RecyclerView.NO_POSITION) l.onLongPick(p);
            return true;
        });
        return vh;
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int pos, @NonNull List<Object> payloads) {
        if (payloads.isEmpty()) onBindViewHolder(h, pos);
        else bindEpg(h, data.get(pos), pos);
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int pos) {
        Channel c = data.get(pos);
        h.num.setText(String.valueOf(c.num));
        h.name.setText(c.name);
        picons.load(h.picon, client == null ? null : client.piconUrl(c), client == null ? null : client.auth(), piconH);
        bindEpg(h, c, pos);
    }

    private void bindEpg(VH h, Channel c, int pos) {
        long now = System.currentTimeMillis() / 1000;
        if (c.info != null) {   // a recording or a planned timer: its own short line, no progress
            h.now.setText(c.info);
            h.prog.setVisibility(View.INVISIBLE);
            h.itemView.setActivated(pos == playing);
            return;
        }
        h.now.setText(c.now == null ? "" : c.now.title);
        h.prog.setProgress(c.now == null ? 0 : c.now.progress(now));
        h.prog.setVisibility(c.now == null ? View.INVISIBLE : View.VISIBLE);
        h.itemView.setActivated(pos == playing);
    }

    static class VH extends RecyclerView.ViewHolder {
        final TextView num, name, now;
        final ImageView picon;
        final ProgressLine prog;

        VH(View v) {
            super(v);
            num = v.findViewById(R.id.num);
            name = v.findViewById(R.id.name);
            now = v.findViewById(R.id.now);
            picon = v.findViewById(R.id.picon);
            prog = v.findViewById(R.id.prog);
        }
    }
}
