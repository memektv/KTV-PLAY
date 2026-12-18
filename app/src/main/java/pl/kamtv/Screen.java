package pl.kamtv;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.ContextThemeWrapper;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;

import java.util.ArrayDeque;

/**
 * I show every KamTV screen (Settings, source forms) as a full-screen window inside MainActivity
 * instead of a separate activity. Android ignores an app's refresh-rate wish while activities
 * open or close, which made the TV blink 50 → 60 → 50 Hz; a window inside the same activity
 * never causes such a transition, so the chosen rate simply stays.
 *
 * I made the API mimic the Activity methods the screens use (onCreate, onResume, onDestroy,
 * setContentView, getIntent, finish, startActivity), so they read like activities.
 */
abstract class Screen extends ContextThemeWrapper {
    private static final ArrayDeque<Screen> stack = new ArrayDeque<>();
    private static Runnable onAllClosed;

    private Intent intent;
    private Dialog dialog;
    private boolean finished;

    /** Opens the screen named by the intent's component; returns false if it is not a Screen. */
    static boolean open(Activity host, Intent i) {
        Screen s;
        try {
            Class<?> c = Class.forName(i.getComponent().getClassName());
            if (!Screen.class.isAssignableFrom(c)) return false;
            s = (Screen) c.getDeclaredConstructor().newInstance();
        } catch (Exception e) {
            return false;
        }
        s.attachBaseContext(host);
        s.setTheme(R.style.KamTheme);
        s.intent = i;
        s.dialog = new Dialog(host, R.style.KamTheme) {
            @Override public void onBackPressed() { s.onBack(); }   // a screen may ask before closing
        };
        Window w = s.dialog.getWindow();
        w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        w.setWindowAnimations(0);
        w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        if (android.os.Build.VERSION.SDK_INT >= 28) {    // phones: cover the camera-cutout strip like the main screen
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            w.setAttributes(lp);
        }
        w.getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        s.dialog.setCancelable(true);
        s.dialog.setOnCancelListener(d -> s.finish());    // BACK
        DisplayRate.applyTo(w, c(s));                     // before the window shows: no 60 Hz moment
        stack.push(s);
        KamLog.i("screen", "open " + c(s));
        s.onCreate(null);
        s.dialog.show();
        s.onResume();
        return true;
    }

    private static String c(Screen s) { return s.getClass().getSimpleName(); }

    /** Called once when the last open screen closes (MainActivity refreshes its menu then). */
    static void setOnAllClosed(Runnable r) { onAllClosed = r; }

    static boolean anyOpen() { return !stack.isEmpty(); }

    /** The host activity is going away: close everything without callbacks. */
    static void closeAll() {
        while (!stack.isEmpty()) {
            Screen s = stack.pop();
            s.finished = true;
            try { s.dialog.dismiss(); } catch (Exception ignored) { }
            s.onDestroy();
        }
    }

    protected void onCreate(Bundle b) { }
    protected void onResume() { DisplayRate.applyTo(dialog.getWindow(), c(this)); }
    protected void onDestroy() { }
    /** BACK on the remote; by default the screen closes, a form may ask about unsaved changes first. */
    protected void onBack() { finish(); }

    Intent getIntent() { return intent; }
    Window getWindow() { return dialog.getWindow(); }
    void setContentView(View v) { dialog.setContentView(v); }

    void finish() {
        if (finished) return;
        finished = true;
        stack.remove(this);
        KamLog.i("screen", "close " + c(this));
        dialog.dismiss();
        onDestroy();
        Screen top = stack.peek();
        if (top != null) top.onResume();
        else if (onAllClosed != null) onAllClosed.run();
    }

    @Override
    public void startActivity(Intent i) {
        Context host = getBaseContext();
        if (!(host instanceof Activity) || !open((Activity) host, i)) super.startActivity(i);
    }
}
