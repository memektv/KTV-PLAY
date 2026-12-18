package pl.kamtv;

import android.content.Intent;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** "Dodaj źródło": choose Enigma2, TVHeadend or IPTV, then the matching (empty) form opens. */
public class AddSourceActivity extends Screen {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(0xFF0B0B0C);
        root.setPadding(Ui.dp(this, 48), Ui.dp(this, 24), Ui.dp(this, 48), Ui.dp(this, 14));
        root.addView(SettingsActivity.header(this, "Ustawienia", "Dodaj źródło"));

        TextView q = Ui.text(this, "JAKIE ŹRÓDŁO?", 12, 0xFFA1A1A8, true);
        q.setLetterSpacing(0.08f);
        q.setPadding(Ui.dp(this, 2), Ui.dp(this, 16), 0, Ui.dp(this, 7));
        root.addView(q);

        LinearLayout row = new LinearLayout(this);
        row.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        View first = choice(row, R.drawable.ic_tv, "Enigma2", "dekoder satelitarny / kablowy",
                new Intent(this, ProfileEditActivity.class).putExtra("type", Profile.TYPE_E2));
        choice(row, R.drawable.ic_s_server, "TVHeadend", "serwer TVHeadend",
                new Intent(this, ProfileEditActivity.class).putExtra("type", Profile.TYPE_TVH));
        choice(row, R.drawable.ic_s_globe, "IPTV", "lista M3U lub Xtream Codes (tylko TV na żywo)",
                new Intent(this, IptvEditActivity.class));
        root.addView(row, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 150)));

        root.addView(new View(this), new LinearLayout.LayoutParams(1, 0, 1));
        setContentView(root);
        first.requestFocus();
    }

    private View choice(LinearLayout row, int icon, String label, String sub, Intent form) {
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setGravity(Gravity.CENTER);
        t.setBackgroundResource(R.drawable.bg_tile);
        t.setPadding(Ui.dp(this, 14), Ui.dp(this, 8), Ui.dp(this, 14), Ui.dp(this, 8));
        t.setFocusable(true);
        t.setClickable(true);
        t.setOnClickListener(v -> { finish(); startActivity(form); });

        ImageView iv = new ImageView(this);
        iv.setImageResource(icon);
        iv.setDuplicateParentStateEnabled(true);
        iv.setImageTintList(getColorStateList(R.color.tile_icon));
        t.addView(iv, new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)));
        TextView l = Ui.text(this, label, 19, 0xFFF2F2F2, true);
        l.setPadding(0, Ui.dp(this, 8), 0, 0);
        t.addView(l, Ui.wrap());
        TextView s = new TextView(this);
        s.setText(sub);
        s.setTextSize(13);
        s.setGravity(Gravity.CENTER);
        s.setMaxLines(2);
        s.setEllipsize(TextUtils.TruncateAt.END);
        s.setDuplicateParentStateEnabled(true);
        s.setTextColor(getColorStateList(R.color.tile_sub));
        t.addView(s, Ui.wrap());

        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1);
        lp.leftMargin = row.getChildCount() == 0 ? 0 : Ui.dp(this, 10);
        row.addView(t, lp);
        return t;
    }
}
