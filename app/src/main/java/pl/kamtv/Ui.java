package pl.kamtv;

import android.content.Context;
import android.graphics.Typeface;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Small builders so every screen uses the same focus-highlighted controls. */
final class Ui {
    private Ui() {}

    static int dp(Context c, float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics()));
    }

    static LinearLayout.LayoutParams wrap() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    static LinearLayout.LayoutParams fill() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    static TextView text(Context c, String s, float sp, int color, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    static TextView section(Context c, String s) {
        TextView t = text(c, s, 12, 0xFFF5C000, true);
        t.setLetterSpacing(0.06f);
        t.setPadding(0, dp(c, 18), 0, dp(c, 6));
        return t;
    }

    static Button button(Context c, String s) {
        Button b = new Button(c, null, 0, R.style.Btn);
        b.setText(s);
        b.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        return b;
    }

    static EditText field(Context c, String value, boolean password, boolean number) {
        EditText e = new EditText(c, null, 0, R.style.Field);
        e.setText(value);
        if (password) e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        else if (number) e.setInputType(InputType.TYPE_CLASS_NUMBER);
        else e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        // Remote: arrows move between fields, OK opens the keyboard, "Gotowe" closes it and the focus stays here.
        e.setShowSoftInputOnFocus(false);
        e.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE
                | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        InputMethodManager imm = (InputMethodManager) c.getSystemService(Context.INPUT_METHOD_SERVICE);
        e.setOnClickListener(v -> imm.showSoftInput(v, 0));
        e.setOnFocusChangeListener((v, has) -> {
            if (has) e.setSelection(e.length());
            if (has && v.isInTouchMode()) imm.showSoftInput(v, 0);
            if (!has) imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
        });
        e.setOnKeyListener((v, k, ev) -> {
            if (ev.getAction() != KeyEvent.ACTION_DOWN) return false;
            int dir;
            switch (k) {
                case KeyEvent.KEYCODE_DPAD_UP: dir = View.FOCUS_UP; break;
                case KeyEvent.KEYCODE_DPAD_DOWN: dir = View.FOCUS_DOWN; break;
                case KeyEvent.KEYCODE_DPAD_LEFT:
                    if (e.getSelectionStart() > 0) return false;
                    dir = View.FOCUS_LEFT; break;
                case KeyEvent.KEYCODE_DPAD_RIGHT:
                    if (e.getSelectionEnd() < e.length()) return false;
                    dir = View.FOCUS_RIGHT; break;
                default: return false;
            }
            View n = v.focusSearch(dir);
            if (n != null && n != v) { n.requestFocus(dir); return true; }
            return false;
        });
        e.setOnEditorActionListener((v, actionId, ev) -> {
            imm.hideSoftInputFromWindow(v.getWindowToken(), 0);
            v.requestFocus();
            return true;
        });
        return e;
    }

    static CheckBox check(Context c, String s, boolean checked) {
        CheckBox b = new CheckBox(c, null, 0, R.style.Check);
        b.setText(s);
        b.setChecked(checked);
        return b;
    }

    /**
     * "Zaznacz wszystkie / Odznacz wszystkie" with the count "3/8" over the group list of a profile form.
     * It works on whatever the list shows: the chosen groups before fetching, the full list after it.
     */
    static final class SelectAll {
        final LinearLayout row;
        private final TextView count;
        private final java.util.List<CheckBox> boxes;

        SelectAll(Context c, java.util.List<CheckBox> boxes) {
            this.boxes = boxes;
            row = new LinearLayout(c);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            Button all = button(c, "Zaznacz wszystkie"), none = button(c, "Odznacz wszystkie");
            all.setOnClickListener(v -> setAll(true));
            none.setOnClickListener(v -> setAll(false));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(c, 8);
            row.addView(all, lp);
            row.addView(none, new LinearLayout.LayoutParams(lp));
            count = text(c, "", 13, 0xFFA1A1A8, false);
            count.setPadding(dp(c, 6), 0, 0, 0);
            row.addView(count);
            row.setVisibility(View.GONE);
        }

        /** I call it for every checkbox put on the list, so ticking one by one also updates the count. */
        void track(CheckBox b) {
            b.setOnCheckedChangeListener((v, on) -> update());
            update();
        }

        void update() {
            int n = 0;
            for (CheckBox b : boxes) if (b.isChecked()) n++;
            count.setText(n + "/" + boxes.size());
            row.setVisibility(boxes.isEmpty() ? View.GONE : View.VISIBLE);
        }

        private void setAll(boolean on) {
            for (CheckBox b : boxes) b.setChecked(on);
            update();
        }
    }

    static TextView label(Context c, String s) {
        TextView t = new TextView(c, null, 0, R.style.Label);
        t.setText(s);
        return t;
    }
}
