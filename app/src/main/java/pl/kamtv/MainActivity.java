package pl.kamtv;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.os.Build;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.TrackSelectionParameters;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.Tracks;
import androidx.media3.common.VideoSize;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.extractor.DefaultExtractorsFactory;
import androidx.media3.extractor.ts.DefaultTsPayloadReaderFactory;
import androidx.media3.ui.PlayerView;
import androidx.recyclerview.widget.RecyclerView;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity implements ChannelAdapter.Listener {
    private static final int MENU = 0, LIST = 1, WATCH = 2, INFO = 3, TRACKS = 4, BRAKE = 5, EPG = 6;
    private static final long BRAKE_AFTER_MS = 12L * 3600 * 1000;
    private static final int BRAKE_SECONDS = 60;
    private static final long LONG_OK_MS = 550;

    private final Handler h = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newFixedThreadPool(2);
    private final ExecutorService epgIo = Executors.newFixedThreadPool(3);
    private final Locale pl = new Locale("pl", "PL");
    private final SimpleDateFormat hm = new SimpleDateFormat("HH:mm", pl);
    private final SimpleDateFormat dateFmt = new SimpleDateFormat("EEEE, d MMMM", pl);

    private int state = MENU, stateBeforeBrake = WATCH, epgReturn = WATCH, infoReturn = WATCH;
    private PiconLoader picons;
    private List<Profile> profiles = new ArrayList<>();
    private Profile profile;
    private Source client;
    private final List<Channel> channels = new ArrayList<>();
    /** Every channel of the profile; {@link #channels} is the part shown for the chosen group. */
    private final List<Channel> allChannels = new ArrayList<>();
    /** Group tabs ([0] id, [1] name; "*" = all), only when the profile has more than one group. */
    private final List<String[]> groups = new ArrayList<>();
    private int group = 0;
    private boolean tabsFocus = false;
    /** IPTV lists have many groups: they are chosen in a panel sliding in from the left instead of tabs. */
    private android.widget.ScrollView groupPanel;
    private LinearLayout groupPanelList;
    private boolean groupPanelOpen;

    /** IPTV channel search in the list header; searchQuery = normalised text being searched ("" = off). */
    private android.widget.EditText search;
    private String searchQuery = "";
    private final Runnable searchRun = () -> {
        String q = norm(search.getText().toString());
        if (q.equals(searchQuery)) return;
        searchQuery = q;
        refilter(false);
    };

    /** Lower case without Polish (and other) accents, so "zrodlo" finds "Źródło". */
    static String norm(String s) {
        if (s == null) return "";
        String n = java.text.Normalizer.normalize(s.trim().toLowerCase(java.util.Locale.ROOT), java.text.Normalizer.Form.NFD);
        return n.replaceAll("\\p{M}+", "").replace('ł', 'l');
    }

    /** IPTV channel order button next to the search: Oryginalna / A–Z / Z–A, remembered per group. */
    private TextView sortBtn;
    private TextView groupChip;     // "◀ 24 grupy" / "◀ 8 bukietów" / "◀ 5 tagów" next to the list title
    private static final String[] SORT_NAMES = {"Oryginalna", "A–Z", "Z–A"};
    private java.text.Collator collator;

    /** Group key the order is remembered under: the group shown, or "?" for search results. */
    private String sortGroup() {
        if (!searchQuery.isEmpty()) return "?";
        return groups.isEmpty() ? "" : groups.get(group)[0];
    }

    private int sortMode() {
        return profile == null || !profile.isIptv() ? 0 : ProfileStore.sortMode(this, profile.id, sortGroup());
    }

    private void updateSortBtn() {
        if (sortBtn != null) sortBtn.setText("Kolejność: " + SORT_NAMES[sortMode()]);
    }

    /** Sort key: Polish alphabet, numbers by value ("TVP 2" before "TVP 10"). */
    private java.text.CollationKey sortKey(Channel c) {
        if (c.sortKey == null) {
            if (collator == null) {
                collator = java.text.Collator.getInstance(new java.util.Locale("pl", "PL"));
                collator.setStrength(java.text.Collator.SECONDARY);
            }
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\d+").matcher(c.name == null ? "" : c.name);
            StringBuffer sb = new StringBuffer();
            while (m.find()) {
                String d = m.group().replaceFirst("^0+(?=.)", "");
                m.appendReplacement(sb, "0000000000".substring(Math.min(10, d.length())) + d);
            }
            m.appendTail(sb);
            c.sortKey = collator.getCollationKey(sb.toString().trim());
        }
        return c.sortKey;
    }

    /** Groups (IPTV), bouquets (Enigma2) and tags (TVHeadend) all go in the side panel: a row of tabs ran off the screen. */
    private boolean sideGroups() { return profile != null && groups.size() > 1; }

    /** "5 bukietów", "3 tagi", "24 grupy": the word for the profile's groups with the right Polish ending. */
    private String groupCount(int n) {
        int m10 = n % 10, m100 = n % 100;
        int form = n == 1 ? 0 : m10 >= 2 && m10 <= 4 && (m100 < 12 || m100 > 14) ? 1 : 2;
        String[] w = profile.isIptv() ? new String[]{"grupa", "grupy", "grup"}
                : profile.isTvh() ? new String[]{"tag", "tagi", "tagów"} : new String[]{"bukiet", "bukiety", "bukietów"};
        return n + " " + w[form];
    }

    /** Panel heading and hint word: GRUPY / BUKIETY / TAGI. */
    private String groupsWord() { return profile.isIptv() ? "grupy" : profile.isTvh() ? "tagi" : "bukiety"; }
    /** Channel still streaming while the chosen group does not contain it. */
    private Channel detached;
    /** Enigma2: the box's recordings and its planned timers, two more entries in the side panel. */
    private static final String REC = "#rec", TIM = "#tim";
    private final List<Channel> recRows = new ArrayList<>(), timRows = new ArrayList<>();
    private final List<E2Source.Timer> timers = new ArrayList<>();
    private boolean recLoaded, timLoaded;
    // The recordings stay in memory (one list, replaced on each refresh) until another source is opened,
    // so coming back to them shows the list at once while the box is asked again.
    private String recFor;                 // the profile whose recordings recRows holds
    private int recGen;                    // the newest refresh; older ones that come back late are dropped
    private String recProgress = "";       // "folder 3 z 8" while the box is still read
    private final java.util.Set<String> recDeleted = new java.util.HashSet<>();
    private int timerTicks, recZoom;
    /** The recording now playing (null on live TV) and its controls. */
    private Channel recPlaying;
    private RecUi recUi;
    // Timeshift (Enigma2): the box records the channel on screen to its own disk; ◀ goes back in that file.
    private final ExecutorService tsIo = Executors.newSingleThreadExecutor();   // start / stop / clean up, in order
    private volatile E2Source.TsRec tsRec;        // the box's recording of the channel on screen (null: none)
    private int tsIdx = -1;                       // the channel it records
    private volatile int tsWant;                  // a start in progress is still wanted while this is unchanged
    private boolean tsStarting, tsPlay;           // tsPlay: the recording plays (false: live)
    private long tsBaseMs;                        // the recording's time where the current playback began
    private long tsPendingMs = -1;                // a seek waiting for more key presses
    private boolean tsPausePending;
    private String tsFail;                        // why the box does not record this channel
    private volatile java.util.concurrent.Future<?> tsStopping;
    private long tsDelayMs = 4000;                // seconds on a channel before timeshift starts (the box's setting)
    private LinearLayout listTabs;
    private ChannelAdapter adapter;
    private MarginLayoutManager lm;
    private int current = -1, pending = -1, focused = 0, tuneToken = 0, retries = 0, lastTile = 0;
    private ExoPlayer player;
    private long lastActivity = SystemClock.elapsedRealtime();
    private int brakeLeft;
    private boolean okArmed, okLong, swallowOkUp;
    private final StringBuilder numBuf = new StringBuilder();

    private FrameLayout root, previewFrame, epgPreview;
    private EpgView epg;
    private View epgScreen;
    private TextView epgTitle, epgDate, epgClock, epgPreviewHint, eChannel, eTitle, eTime, eDesc, eTimer;
    private ProgressLine eProg;
    private View listScreen, menuScreen, touchLayer, infobar, trackPanel, brake;
    private android.widget.ScrollView infoPanel;
    private PlayerView playerView;
    private RecyclerView rv;
    private LinearLayout tiles, trackList;
    private boolean touchUi;   // phone/tablet without a remote: touch hints
    private TextView listTitle, listCount, listDate, listClock, listEmpty, previewHint, menuClock, menuDate, menuHint;
    private TextView dChannel, dTitle, dTime, dDesc, dNext, ibName, ibTitle, ibTime, ibNext, ibNextTime;
    private TextView tagRes, tagAudio, tagSubs, clockChip, msg, brakeCount;
    private TextView inChannel, inTitle, inDesc, inNext, inTech;
    private ImageView ibPicon, inPicon;
    private ProgressLine dProg, ibProg, inProg;

    // ---------------------------------------------------------------- lifecycle

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        E2Source.init(getSharedPreferences("e2_zaps", MODE_PRIVATE));
        KamLog.init(this);
        Xmltv.cacheDir = getCacheDir();
        if (Build.VERSION.SDK_INT >= 28) {               // phones: video also under the camera cutout
            WindowManager.LayoutParams lp = getWindow().getAttributes();
            lp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(lp);
        }
        setContentView(R.layout.activity_main);
        bindViews();
        picons = new PiconLoader(this);
        lm = new MarginLayoutManager(this);
        rv.setLayoutManager(lm);
        rv.setItemAnimator(null);
        rv.setHasFixedSize(true);
        adapter = new ChannelAdapter(channels, this, picons, dp(28));
        rv.setAdapter(adapter);
        setupTouch();
        recUi = new RecUi(this, new RecUi.Host() {
            @Override public Player player() { return player; }
            @Override public void tracks() { showTracks(); }
            @Override public void zoom() { nextZoom(); }
            @Override public void exit() { recExit(); }
            @Override public String tech() { return videoTech(); }
        }, touchUi);
        root.addView(recUi.root, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        epg.setup(epgHost, picons);
        findViewById(R.id.brakeContinue).setOnClickListener(v -> brakeContinue());
        findViewById(R.id.brakeStop).setOnClickListener(v -> stopToMenu());
        previewFrame.addOnLayoutChangeListener((v, l, t, r, bt, ol, ot, or, ob) -> {
            int want = (r - l) * 9 / 16;
            if (touchUi) {
                // Phone: a lower preview, so the description and "Następnie" fit under it.
                int hdp = getResources().getConfiguration().screenHeightDp;
                want = Math.min(want, dp(Math.max(90, Math.min(190, hdp * 28 / 100))));
            }
            if (want > 0 && Math.abs((bt - t) - want) > 2) {
                ViewGroup.LayoutParams lp = v.getLayoutParams();
                lp.height = want;
                v.setLayoutParams(lp);
            }
            if (state == LIST && playerView.getVisibility() == View.VISIBLE) h.post(() -> placePlayerIn(previewFrame));
        });
    }


    @Override
    protected void onResume() {
        super.onResume();
        KamLog.init(this);
        KamLog.i("app", "onResume");
        DisplayRate.applyTo(this);   // keep the refresh rate KamTV already chose (no blink)
    }

    /** Settings and the source forms were closed: profiles, decoder, buffer or subtitle settings may have changed. */
    private void reloadAfterSettings() {
        profiles = ProfileStore.load(this);
        profile = null;
        client = null;
        channels.clear();
        adapter.notifyDataSetChanged();
        stopStream();
        releasePlayer();          // decoder / buffer settings may have changed
        createPlayer();
        SubStyle.apply(this, playerView.getSubtitleView());
        buildMenu();
        showMenu();
    }

    @Override
    protected void onStart() {
        super.onStart();
        hideSystemUi();
        profiles = ProfileStore.load(this);
        profile = null;
        client = null;
        channels.clear();
        adapter.notifyDataSetChanged();
        createPlayer();
        SubStyle.apply(this, playerView.getSubtitleView());
        buildMenu();
        showMenu();
        h.post(clockTick);
        h.postDelayed(brakeCheck, 60_000);
    }

    @Override
    protected void onStop() {
        // Leaving the app (Back, Home, screen off) always ends the stream.
        KamLog.i("app", "onStop (app left: Back, Home or screen off)");
        stopStream();
        releasePlayer();
        h.removeCallbacksAndMessages(null);
        state = MENU;
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        Screen.closeAll();
        io.shutdownNow();
        epgIo.shutdownNow();
        super.onDestroy();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) hideSystemUi();
    }

    private void hideSystemUi() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }

    private void bindViews() {
        root = findViewById(R.id.root);
        listScreen = findViewById(R.id.listScreen);
        menuScreen = findViewById(R.id.menuScreen);
        playerView = findViewById(R.id.player);
        touchLayer = findViewById(R.id.touchLayer);
        infobar = findViewById(R.id.infobar);
        infoPanel = findViewById(R.id.infoPanel);
        trackPanel = findViewById(R.id.trackPanel);
        trackList = findViewById(R.id.trackList);
        brake = findViewById(R.id.brake);
        brakeCount = findViewById(R.id.brakeCount);
        rv = findViewById(R.id.channels);
        tiles = findViewById(R.id.tiles);
        previewFrame = findViewById(R.id.previewFrame);
        previewHint = findViewById(R.id.previewHint);
        listTitle = findViewById(R.id.listTitle);
        touchUi = !getPackageManager().hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK);
        if (touchUi) {
            ((TextView) findViewById(R.id.barHint)).setText("dotknij: lista   ▲ lista   ▼ przewodnik   2× dotknij: info   przytrzymaj: audio i napisy");
            ((TextView) findViewById(R.id.infoHint)).setText("dotknij / WSTECZ zamknij");
            ((TextView) findViewById(R.id.epgHint)).setText("Dotknij programu: przełącz na kanał   WSTECZ powrót");
            listTitle.setOnClickListener(v -> {           // IPTV groups panel by touch
                if (state != LIST || !sideGroups()) return;
                if (groupPanelOpen) closeGroupPanel(); else openGroupPanel();
            });
        }
        listCount = findViewById(R.id.listCount);
        search = Ui.field(this, "", false, false);
        search.setHint("Szukaj kanału");
        search.setTextSize(13);
        search.setMinHeight(0);
        search.setMinimumHeight(0);
        search.setPadding(dp(10), dp(3), dp(10), dp(3));
        search.setVisibility(View.GONE);
        {
            LinearLayout header = (LinearLayout) listCount.getParent();
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(220), ViewGroup.LayoutParams.WRAP_CONTENT);
            slp.leftMargin = dp(14);
            header.addView(search, header.indexOfChild(listCount), slp);
            sortBtn = new TextView(this);
            sortBtn.setTextSize(12);
            sortBtn.setTypeface(Typeface.DEFAULT_BOLD);
            sortBtn.setSingleLine(true);
            sortBtn.setBackgroundResource(R.drawable.bg_grouptab);
            sortBtn.setTextColor(getColorStateList(R.color.grouptab_text));
            sortBtn.setPadding(dp(11), dp(5), dp(11), dp(5));
            sortBtn.setFocusable(true);
            sortBtn.setVisibility(View.GONE);
            sortBtn.setOnClickListener(v -> {
                if (profile == null) return;
                ProfileStore.setSortMode(this, profile.id, sortGroup(), (sortMode() + 1) % SORT_NAMES.length);
                refilter(false, true);
            });
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            blp.leftMargin = dp(8);
            header.addView(sortBtn, header.indexOfChild(listCount), blp);
            groupChip = new TextView(this);
            groupChip.setTextSize(13);
            groupChip.setSingleLine(true);
            groupChip.setVisibility(View.GONE);
            groupChip.setOnClickListener(v -> {            // on a phone the chip opens the groups like the title
                if (state != LIST || !sideGroups()) return;
                if (groupPanelOpen) closeGroupPanel(); else openGroupPanel();
            });
            LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            glp.leftMargin = dp(12);
            header.addView(groupChip, header.indexOfChild(listTitle) + 1, glp);
            if (touchUi) {
                // Phone: the search box takes the space that is left (at least ~120 dp); the date steps aside
                // when the header row does not fit, the clock always stays.
                slp.width = 0;
                slp.weight = 1;
                search.setMinWidth(dp(120));
                search.setMinimumWidth(dp(120));
                header.getViewTreeObserver().addOnGlobalLayoutListener(() -> fitHeader(header));
            }
        }
        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence t, int a, int b, int c) { }
            @Override public void onTextChanged(CharSequence t, int a, int b, int c) { }
            @Override public void afterTextChanged(android.text.Editable t) {
                h.removeCallbacks(searchRun);
                h.postDelayed(searchRun, 250);
            }
        });
        listTabs = findViewById(R.id.listTabs);
        listDate = findViewById(R.id.listDate);
        listClock = findViewById(R.id.listClock);
        listEmpty = findViewById(R.id.listEmpty);
        menuClock = findViewById(R.id.menuClock);
        menuDate = findViewById(R.id.menuDate);
        menuHint = findViewById(R.id.menuHint);
        dChannel = findViewById(R.id.dChannel);
        dTitle = findViewById(R.id.dTitle);
        dTime = findViewById(R.id.dTime);
        dProg = findViewById(R.id.dProg);
        dDesc = findViewById(R.id.dDesc);
        dNext = findViewById(R.id.dNext);
        // A long description ends with "…" on the last whole line that fits (the font stays as it is).
        dDesc.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int lh = dDesc.getLineHeight();
            if (lh <= 0) return;
            int n = (b - t - dDesc.getPaddingTop() - dDesc.getPaddingBottom()) / lh;
            // Not even one whole line fits (small phone, big font): no half-cut line, the text steps aside.
            int vis = n < 1 ? View.INVISIBLE : View.VISIBLE;
            if (dDesc.getMaxLines() != Math.max(1, n) || dDesc.getVisibility() != vis) h.post(() -> {
                dDesc.setMaxLines(Math.max(1, n));
                dDesc.setVisibility(vis);
            });
        });
        ibName = findViewById(R.id.ibName);
        ibPicon = findViewById(R.id.ibPicon);
        ibTitle = findViewById(R.id.ibTitle);
        ibTime = findViewById(R.id.ibTime);
        ibProg = findViewById(R.id.ibProg);
        ibNext = findViewById(R.id.ibNext);
        ibNextTime = findViewById(R.id.ibNextTime);
        tagRes = findViewById(R.id.tagRes);
        tagAudio = findViewById(R.id.tagAudio);
        tagSubs = findViewById(R.id.tagSubs);
        clockChip = findViewById(R.id.clockChip);
        msg = findViewById(R.id.msg);
        inPicon = findViewById(R.id.inPicon);
        inChannel = findViewById(R.id.inChannel);
        inTitle = findViewById(R.id.inTitle);
        inProg = findViewById(R.id.inProg);
        inDesc = findViewById(R.id.inDesc);
        inNext = findViewById(R.id.inNext);
        inTech = findViewById(R.id.inTech);
        epgScreen = findViewById(R.id.epgScreen);
        epg = findViewById(R.id.epg);
        epgPreview = findViewById(R.id.epgPreview);
        epgPreviewHint = findViewById(R.id.epgPreviewHint);
        epgTitle = findViewById(R.id.epgTitle);
        epgDate = findViewById(R.id.epgDate);
        epgClock = findViewById(R.id.epgClock);
        eChannel = findViewById(R.id.eChannel);
        eTitle = findViewById(R.id.eTitle);
        eTime = findViewById(R.id.eTime);
        eProg = findViewById(R.id.eProg);
        eDesc = findViewById(R.id.eDesc);
        eTimer = findViewById(R.id.eTimer);
        // Same as on the list: a long description ends with "…" on the last whole line.
        eDesc.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int lh = eDesc.getLineHeight();
            if (lh <= 0) return;
            int n = (b - t - eDesc.getPaddingTop() - eDesc.getPaddingBottom()) / lh;
            int vis = n < 1 ? View.INVISIBLE : View.VISIBLE;
            if (eDesc.getMaxLines() != Math.max(1, n) || eDesc.getVisibility() != vis) h.post(() -> {
                eDesc.setMaxLines(Math.max(1, n));
                eDesc.setVisibility(vis);
            });
        });
    }

    private int dp(float v) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    // ---------------------------------------------------------------- player

    private final Player.Listener playerListener = new Player.Listener() {
        @Override public void onPlaybackStateChanged(int s) {
            KamLog.i("player", "state " + (s == 1 ? "IDLE" : s == 2 ? "BUFFERING" : s == 3 ? "READY" : "ENDED")
                    + (player != null ? ", buffered " + player.getTotalBufferedDuration() + " ms" : ""));
            if (s == Player.STATE_READY) {
                retries = 0;
                hideMsg();
                // Timeshift: once a channel plays for a few seconds, the box starts recording it.
                if (!tsPlay && tsRec == null && !tsStarting && tsAllowed(current)) {
                    h.removeCallbacks(tsStart);
                    h.postDelayed(tsStart, tsDelayMs);
                }
            }
            if (s == Player.STATE_ENDED && tsPlay) h.post(() -> goLive());
            // A recording played to its end: back to the list of recordings, like on the box.
            if (s == Player.STATE_ENDED && recPlaying != null) h.post(() -> recExit());
        }

        @Override public void onPlayerError(PlaybackException e) {
            KamLog.e("player", "PLAYER ERROR " + e.getErrorCodeName() + " (retries so far " + retries + ", decoder " + videoDecoder + ")", e);
            if (current < 0) return;
            if (tsPlay) {   // the recording could not be read: back to the live picture
                h.post(() -> { goLive(); showMsg("Timeshift: nie udało się odczytać nagrania – wracam na żywo", 4000); });
                return;
            }
            // A hardware video decoder failed: use ours instead of retrying the same decoder.
            if (e instanceof androidx.media3.exoplayer.ExoPlaybackException) {
                androidx.media3.exoplayer.ExoPlaybackException x = (androidx.media3.exoplayer.ExoPlaybackException) e;
                if (x.type == androidx.media3.exoplayer.ExoPlaybackException.TYPE_RENDERER && x.rendererFormat != null
                        && androidx.media3.common.MimeTypes.isVideo(x.rendererFormat.sampleMimeType)
                        && !FfVideo.isSoftware(videoDecoder) && FfVideo.canEscalate(x.rendererFormat, false)) {
                    switchToSoftware(x.rendererFormat, false);
                    return;
                }
                // My software decoder failed: give the hardware decoder this codec back (once).
                if (FfVideo.newRules() && x.type == androidx.media3.exoplayer.ExoPlaybackException.TYPE_RENDERER
                        && x.rendererFormat != null && "KamFfVideo".equals(x.rendererName)
                        && FfVideo.softwareFailed(MainActivity.this, x.rendererFormat)) {
                    backToHardware();
                    return;
                }
            }
            // Right after a zap Enigma2 is still retuning (or still freeing the tuner from the last channel) and
            // answers with an empty stream. Try again quietly, a little later each time (zap included), ~8 s in all.
            if (retries == 0 && client instanceof E2Source && !profile.zap && !profile.transcode && !isLink(current) && recPlaying == null) {
                // Without zapping Enigma2 refuses a channel no free tuner can take: ask before trying again.
                retries++;
                final int idx = current, token = tuneToken;
                final E2Source e2 = (E2Source) client;
                final Channel ch = channels.get(idx);
                io.execute(() -> {
                    E2Source.Busy busy = e2.busyNoTuner(ch);
                    h.post(() -> {
                        if (current != idx || token != tuneToken || state == MENU) return;
                        if (busy != null && !busy.own) {
                            KamLog.i("tune", "no free tuner: " + busy.text);
                            releaseTuner();
                            askBusy(busy, idx, true);
                        } else {
                            // My previous stream still holds the tuner (or the reason is something else):
                            // the usual quiet retries, the first one after RETRY_MS[0].
                            KamLog.i("tune", busy != null ? "tuner still held by my previous stream, retrying" : "not a tuner problem, retrying");
                            h.postDelayed(() -> { if (current == idx && token == tuneToken && state != MENU) doTune(idx, ++tuneToken); }, RETRY_MS[0]);
                        }
                    });
                });
                return;
            }
            if (retries < RETRY_MS.length) {
                long wait = RETRY_MS[retries++];
                KamLog.i("player", "retry " + retries + "/" + RETRY_MS.length + " in " + wait + " ms");
                int idx = current;
                h.postDelayed(() -> { if (current == idx && state != MENU) doTune(idx, ++tuneToken); }, wait);
            } else {
                KamLog.i("player", "giving up after " + retries + " retries");
                releaseTuner();
                if (client instanceof E2Source && !profile.transcode && !isLink(current) && recPlaying == null) {
                    // Even with zapping the box gave nothing: another device's stream may hold the only tuner.
                    final int idx = current, token = tuneToken;
                    final E2Source e2 = (E2Source) client;
                    final Channel ch = channels.get(idx);
                    final String why = reason(e);
                    io.execute(() -> {
                        E2Source.Busy busy = e2.busyNoTuner(ch);
                        h.post(() -> {
                            if (current != idx || token != tuneToken || state == MENU) return;
                            if (busy != null && !busy.canZap && !busy.own) askBusy(busy, idx, false);
                            else showMsg("Nie udało się odtworzyć kanału (" + why + ")", 8000);
                        });
                    });
                } else {
                    showMsg("Nie udało się odtworzyć kanału (" + reason(e) + ")", 8000);
                }
            }
        }

        @Override public void onTracksChanged(Tracks t) {
            updateTags();
            if (state == TRACKS) buildTrackMenu(trackFocusIndex());
        }

        @Override public void onVideoSizeChanged(VideoSize v) {
            updateTags();
            // My decoder queues pictures in the video's own size: the surface must have that size
            // (Android then scales it to the screen), otherwise e.g. 720p pictures are rejected.
            fitSurface(v.width, v.height);
        }

    };

    private String videoDecoder;
    private int fitW, fitH;
    private long fitAtMs;

    /** Software decoding: the surface takes the picture's size (set as early as the format is known). */
    private void fitSurface(int w, int hgt) {
        if (!(playerView.getVideoSurfaceView() instanceof android.view.SurfaceView)) return;
        android.view.SurfaceHolder sh = ((android.view.SurfaceView) playerView.getVideoSurfaceView()).getHolder();
        boolean sw = FfVideo.isSoftware(videoDecoder) && w > 0 && hgt > 0;
        int nw = sw ? w : 0, nh = sw ? hgt : 0;
        if (nw == fitW && nh == fitH) return;
        fitW = nw;
        fitH = nh;
        fitAtMs = SystemClock.elapsedRealtime();
        if (sw) sh.setFixedSize(w, hgt);
        else sh.setSizeFromLayout();
    }
    private long tuneStartedMs;
    private final DisplayRate displayRate = new DisplayRate(this);
    private long lastRendered = -1, lastProgress;

    /**
     * Sound plays but the picture does not start or stands still (hardware decoder hung): switch this device
     * to the software decoder and tune again. I check this every 2 s while a stream is on.
     */
    /** Quiet retries after a failed start (ms before each). */
    private static final long[] RETRY_MS = {300, 700, 1000, 1500, 2000, 2500};
    /** No data at all after a tune: 0 = waiting, 1 = reconnected once, 2 = given up. */
    private int noDataStage;
    /** Bytes of the current stream received from the network (reset on every tune). */
    private volatile long bytesIn;
    private volatile String streamUrl;
    private final androidx.media3.datasource.TransferListener byteCounter = new androidx.media3.datasource.TransferListener() {
        @Override public void onTransferInitializing(androidx.media3.datasource.DataSource s, androidx.media3.datasource.DataSpec d, boolean n) { }
        @Override public void onTransferStart(androidx.media3.datasource.DataSource s, androidx.media3.datasource.DataSpec d, boolean n) { }
        @Override public void onBytesTransferred(androidx.media3.datasource.DataSource s, androidx.media3.datasource.DataSpec d, boolean n, int bytes) {
            if (!d.uri.toString().equals(streamUrl)) return;   // the previous channel's last bytes
            if (bytesIn == 0) {
                long ms = SystemClock.elapsedRealtime() - tuneStartedMs;
                h.post(() -> KamLog.i("tune", "first data from the network " + ms + " ms after tune"));
            }
            bytesIn += bytes;
        }
        @Override public void onTransferEnd(androidx.media3.datasource.DataSource s, androidx.media3.datasource.DataSpec d, boolean n) { }
    };

    private static String reason(PlaybackException e) {
        switch (e.errorCode) {
            case PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED: return "dekoder nie wysyła obrazu";
            case PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS: return "serwer odrzucił połączenie";
            case PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED:
            case PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT: return "brak połączenia z serwerem";
            default: return e.getErrorCodeName();
        }
    }

    /** Stops the stream but keeps the channel selected: the box's tuner is free again, ◀ ▶ still zap. */
    private View videoCover;

    private void coverVideo(boolean on) {
        if (videoCover == null) {
            FrameLayout ov = playerView.getOverlayFrameLayout();
            if (ov == null) return;
            videoCover = new View(this);
            videoCover.setBackgroundColor(0xFF000000);
            ov.addView(videoCover, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        h.removeCallbacks(uncover);
        if (on) firstFrameSeen = false;
        videoCover.setVisibility(on ? View.VISIBLE : View.GONE);
    }

    // The first picture is reported a moment before the screen really shows it at the new size:
    // for that moment the old channel's last frame is still visible, wrongly scaled. Wait a bit.
    // On a size change (e.g. 720p -> 1080) Android drops that first picture, so the old frame stays until
    // playback really runs: the cover goes when there is a picture AND the player plays, plus two frames.
    private final Runnable uncover = () -> { if (videoCover != null) videoCover.setVisibility(View.GONE); };
    private boolean firstFrameSeen;

    private void maybeUncover() {
        if (!firstFrameSeen || player == null || !player.isPlaying()) return;
        h.removeCallbacks(uncover);
        // after a surface size change give Android time to apply it and show a new picture
        long sinceFit = SystemClock.elapsedRealtime() - fitAtMs;
        h.postDelayed(uncover, Math.max(80, 300 - sinceFit));
    }

    private void releaseTuner() {
        if (player == null) return;
        KamLog.i("tune", "stream closed to free the tuner");
        player.stop();
        player.clearMediaItems();
    }

    private final Runnable videoWatchdog = new Runnable() {
        @Override public void run() {
            if (player == null || current < 0) return;
            h.postDelayed(this, 2000);
            if (tsPlay) return;   // the box's recording: no tuner, no decoder rescue here
            long now = android.os.SystemClock.elapsedRealtime();
            androidx.media3.exoplayer.DecoderCounters dc = player.getVideoDecoderCounters();
            long rendered = dc == null ? 0 : dc.renderedOutputBufferCount;
            if (FfVideo.simulatedStall(videoDecoder)) rendered = 0;   // test builds: pretend the picture stands still
            // Not a single byte of the channel after 6 s: reconnect once; then tell the user and free the tuner,
            // so the next channel starts normally.
            // I count it on the network itself: a channel whose data flows but needs longer for its first
            // picture (keyframe, 4K) must not be restarted.
            if (rendered == 0 && noDataStage < 2 && player.getPlaybackState() == Player.STATE_BUFFERING
                    && bytesIn == 0 && now - tuneStartedMs > 6000) {
                if (noDataStage++ == 0) {
                    KamLog.i("tune", "NO DATA for 6 s -> reconnect once");
                    doTune(current, ++tuneToken);
                } else {
                    KamLog.i("tune", "NO DATA again -> channel not sent by the box");
                    showMsg("Kanał nie nadaje – brak danych z dekodera (brak sygnału albo kanał kodowany)", 8000);
                    releaseTuner();
                }
                return;
            }
            // A decoder that never gives a first picture can also hold the player in "buffering" with the
            // data already there (no sound either): that counts as stalled too.
            boolean stuckAtStart = rendered == 0 && player.getPlayWhenReady()
                    && player.getPlaybackState() == Player.STATE_BUFFERING && player.getTotalBufferedDuration() >= 2000;
            if (rendered != lastRendered || (!player.isPlaying() && !stuckAtStart)) {
                lastRendered = rendered;
                lastProgress = now;
                return;
            }
            if (now - lastProgress < (rendered == 0 ? 7000 : 6000)) return;
            lastProgress = now;
            androidx.media3.common.Format f = player.getVideoFormat();
            if (f == null) return;
            if (FfVideo.isSoftware(videoDecoder)) {
                // My decoder cannot keep up (e.g. HEVC on a weak box): back to the hardware decoder, not a black screen.
                if (!FfVideo.newRules()) return;
                if (FfVideo.softwareFailed(MainActivity.this, f)) backToHardware();
                else noRescue();
                return;
            }
            if (FfVideo.canEscalate(f, true)) switchToSoftware(f, true);
            else if (FfVideo.newRules()) noRescue();
        }
    };

    /** Retunes after a stall nothing else can help (the same decoder once more), then only tells the user. */
    private int stallRetunes;
    private boolean stallMsgShown;

    private void noRescue() {
        if (stallRetunes++ == 0) {
            KamLog.i("video", "WATCHDOG: picture stalled on " + videoDecoder + ", nothing to switch to -> retune once");
            doTune(current, ++tuneToken);
        } else if (!stallMsgShown) {
            stallMsgShown = true;
            KamLog.i("video", "WATCHDOG: picture stalled again on " + videoDecoder + ", giving up");
            showMsg("Dekoder nie pokazuje obrazu tego kanału. Spróbuj innego trybu: Ustawienia → Dekodowanie obrazu.", 10000);
        }
    }

    private void backToHardware() {
        KamLog.i("video", "WATCHDOG/ERROR: software decoder stalled or failed -> hardware decoder again, retune");
        android.util.Log.w("KamVideo", "software decoder stalled or failed, back to hardware");
        showMsg("Dekoder programowy nie nadąża – wracam do sprzętowego", 4000);
        final int token = ++tuneToken;
        View sv = playerView.getVideoSurfaceView();
        if (FfVideo.OLD_ANDROID && sv != null) {
            // On Android 9 and older my decoder draws straight onto the picture's surface and keeps it:
            // the hardware decoder cannot take that surface over, so I make a new one first.
            player.stop();
            sv.setVisibility(View.GONE);
            h.post(() -> {
                sv.setVisibility(View.VISIBLE);
                h.postDelayed(() -> doTune(current, token), 150);
            });
        } else {
            doTune(current, token);
        }
    }

    private void switchToSoftware(androidx.media3.common.Format f, boolean stall) {
        if (!FfVideo.canEscalate(f, stall)) return;
        KamLog.i("video", "WATCHDOG/ERROR: picture stalled or decoder failed on " + videoDecoder + " -> software decoder, retune");
        android.util.Log.w("KamVideo", "picture stalled or decoder failed on " + videoDecoder + ", switching to software");
        FfVideo.escalate(this, f, stall);
        showMsg("Problem z obrazem – przełączam na dekoder programowy", 4000);
        doTune(current, ++tuneToken);
    }

    private final androidx.media3.exoplayer.analytics.AnalyticsListener analytics =
            new androidx.media3.exoplayer.analytics.AnalyticsListener() {
                @Override public void onVideoDecoderInitialized(EventTime t, String name, long initializedTimestampMs, long initializationDurationMs) {
                    videoDecoder = name;
                    android.util.Log.i("KamVideo", "video decoder: " + name);
                    KamLog.i("video", "decoder " + name + " (init " + initializationDurationMs + " ms, mode "
                            + FfVideo.MODE_NAMES[FfVideo.mode(MainActivity.this)] + ")");
                }

                @Override public void onAudioDecoderInitialized(EventTime t, String name, long initializedTimestampMs, long initializationDurationMs) {
                    KamLog.i("audio", "decoder " + name);
                }

                @Override public void onVideoInputFormatChanged(EventTime t, Format f, androidx.media3.exoplayer.DecoderReuseEvaluation r) {
                    KamLog.i("video", "format " + f.sampleMimeType + " " + f.width + "x" + f.height
                            + (f.pixelWidthHeightRatio != 1f ? " pixel ratio " + f.pixelWidthHeightRatio : "")
                            + (f.frameRate > 0 ? " " + f.frameRate + " fps" : "") + (FfVideo.isInterlaced(f) ? " interlaced" : ""));
                    fitSurface(f.width, f.height);   // before the first picture: else Android rejects it
                }

                @Override public void onAudioInputFormatChanged(EventTime t, Format f, androidx.media3.exoplayer.DecoderReuseEvaluation r) {
                    KamLog.i("audio", "format " + f.sampleMimeType + " " + f.channelCount + "ch " + f.sampleRate + " Hz lang " + f.language);
                }

                @Override public void onRenderedFirstFrame(EventTime t, Object output, long renderTimeMs) {
                    firstFrameSeen = true;
                    maybeUncover();
                    KamLog.i("video", "FIRST PICTURE " + (android.os.SystemClock.elapsedRealtime() - tuneStartedMs) + " ms after tune");
                }

                @Override public void onDroppedVideoFrames(EventTime t, int dropped, long elapsedMs) {
                    KamLog.i("video", "dropped " + dropped + " frames in " + elapsedMs + " ms");
                }

                @Override public void onLoadError(EventTime t, androidx.media3.exoplayer.source.LoadEventInfo info,
                                                  androidx.media3.exoplayer.source.MediaLoadData data, IOException error, boolean cancelled) {
                    KamLog.e("net", "load error (" + (cancelled ? "cancelled" : "player will retry or fail") + ") "
                            + KamLog.safeUrl(String.valueOf(info.uri)), error);
                }

                @Override public void onIsPlayingChanged(EventTime t, boolean playing) {
                    KamLog.i("player", playing ? "playing" : "not playing");
                    if (playing) maybeUncover();
                }

                @Override public void onAudioUnderrun(EventTime t, int bufferSize, long bufferSizeMs, long elapsedSinceLastFeedMs) {
                    KamLog.i("audio", "underrun (sound gap), " + elapsedSinceLastFeedMs + " ms since last data");
                }
            };

    private void createPlayer() {
        if (player != null) return;
        // Hardware decoders first; FFmpeg only for what the box cannot show (MP2 audio, interlaced video on MediaTek).
        DefaultRenderersFactory rf = new KamRenderers(this)
                .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
                .setEnableDecoderFallback(true);
        DefaultLoadControl lc = NetBuffer.loadControl(this);
        player = new ExoPlayer.Builder(this, rf).setLoadControl(lc).build();
        player.addListener(playerListener);
        player.addAnalyticsListener(analytics);
        player.setVideoFrameMetadataListener((pt, rt, f, mf) -> displayRate.onFrame(pt));
        playerView.setPlayer(player);
    }

    private void releasePlayer() {
        if (player == null) return;
        playerView.setPlayer(null);
        player.removeListener(playerListener);
        player.release();
        player = null;
    }

    private void startStream(String url, Map<String, String> headers, String mime, boolean iptv) {
        if (player == null) return;
        streamUrl = url;
        Map<String, String> hd = new java.util.HashMap<>(headers);
        String ua = hd.remove("User-Agent");
        DefaultHttpDataSource.Factory ds = new DefaultHttpDataSource.Factory()
                .setUserAgent(ua != null ? ua : "KamTV/" + BuildConfig.VERSION_NAME)
                .setConnectTimeoutMs(6000)
                .setReadTimeoutMs(10000)
                .setAllowCrossProtocolRedirects(true)
                .setTransferListener(byteCounter);
        if (!hd.isEmpty()) ds.setDefaultRequestProperties(hd);
        int tsFlags = DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES | DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS;
        MediaSource src;
        if (!iptv) {
            // MPEG-TS with DVB subtitles and teletext subtitle pages (own decoder, see Teletext).
            src = new ProgressiveMediaSource.Factory(ds, Teletext.extractors(tsFlags)).createMediaSource(MediaItem.fromUri(url));
        } else if (MimeTypes.APPLICATION_M3U8.equals(mime)) {
            src = new androidx.media3.exoplayer.hls.HlsMediaSource.Factory(ds)
                    .createMediaSource(new MediaItem.Builder().setUri(url).setMimeType(mime).build());
        } else if (MimeTypes.APPLICATION_MPD.equals(mime)) {
            src = new androidx.media3.exoplayer.dash.DashMediaSource.Factory(ds)
                    .createMediaSource(new MediaItem.Builder().setUri(url).setMimeType(mime).build());
        } else if (url.startsWith("rtsp://")) {
            src = new androidx.media3.exoplayer.rtsp.RtspMediaSource.Factory().createMediaSource(MediaItem.fromUri(url));
        } else {
            // IPTV stream: MPEG-TS as above (teletext too), other containers (MP4, FLV…) as Media3 reads them.
            src = new ProgressiveMediaSource.Factory(ds, Teletext.extractorsWithOthers(tsFlags)).createMediaSource(MediaItem.fromUri(url));
        }
        applyTrackPrefs();
        player.setMediaSource(src);
        player.prepare();
        player.setPlayWhenReady(true);
        videoDecoder = null;
        displayRate.restart();
        if (!DisplayRate.enabled(this)) displayRate.reset();
        lastRendered = -1;
        lastProgress = android.os.SystemClock.elapsedRealtime();
        h.removeCallbacks(videoWatchdog);
        h.postDelayed(videoWatchdog, 2000);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private void stopStream() {
        stopTs();
        if (current >= 0) KamLog.i("tune", "stream stopped");
        h.removeCallbacks(tuneRunnable);
        h.removeCallbacks(videoWatchdog);
        tuneToken++;
        if (player != null) {
            player.stop();
            player.clearMediaItems();
        }
        current = -1;
        pending = -1;
        detached = null;
        if (recPlaying != null) setZoom(0);
        recPlaying = null;
        if (recUi != null) recUi.stop();
        if (adapter != null) adapter.setPlaying(-1);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private void applyTrackPrefs() {
        if (player == null || profile == null) return;
        TrackSelectionParameters.Builder b = player.getTrackSelectionParameters().buildUpon().clearOverrides();
        b.setPreferredAudioLanguage(profile.prefAudio.isEmpty() ? null : profile.prefAudio);
        if (profile.prefText.isEmpty()) {
            b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true);
        } else {
            b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).setPreferredTextLanguage(profile.prefText)
                    .setPreferredTextRoleFlags(profile.prefTextRole);
        }
        player.setTrackSelectionParameters(b.build());
    }

    // ---------------------------------------------------------------- tuning

    private Runnable tuneRunnable = () -> { };

    /** Shows the new channel at once; tunes after a short pause so fast zapping does not hammer the box. */
    private void tune(int index, long delay) {
        if (index < 0 || index >= channels.size()) return;
        retries = 0;      // a new channel gets its own retries (a dead channel must not spoil the next one)
        noDataStage = 0;
        stallRetunes = 0;
        stallMsgShown = false;
        pending = index;
        lastActivity = SystemClock.elapsedRealtime();
        if (index != tsIdx) stopTs();   // another channel: the box stops recording the old one and removes it
        tsFail = null;
        Channel rc = channels.get(index);
        if (rc.file != null && state == WATCH) {
            recUi.start(rc.now.title, rc.name + "   ·   " + dayPrefixAlways(rc.now.begin) + hm.format(new Date(rc.now.begin * 1000)), rc.now.duration);
        } else recUi.stop();
        showInfobar(index);
        final int token = ++tuneToken;
        // Enigma learns a channel's programme only when its tuner is on that transponder. If the guide had
        // nothing for this channel, I let it ask again once the box has had a moment on it (nothing is sent now).
        if (rc.file == null && rc.events.isEmpty() && rc.eventsUntil != 0) {
            h.postDelayed(() -> {
                if (!rc.events.isEmpty() || rc.eventsLoading) return;
                rc.eventsUntil = 0;
                rc.eventsAt = 0;
                if (state == EPG) epg.refresh();
            }, 15_000);
        }
        h.removeCallbacks(tuneRunnable);
        tuneRunnable = () -> doTune(index, token);
        h.postDelayed(tuneRunnable, delay);
    }

    private void doTune(int index, int token) {
        if (token != tuneToken || player == null) return;
        final Channel c = channels.get(index);
        current = index;
        pending = -1;
        detached = null;
        tsPlay = false;   // whatever played before, this is the live channel
        tsPendingMs = -1;
        tsPausePending = false;
        h.removeCallbacks(tsSeekRun);
        adapter.setPlaying(index);
        if (c.file == null) ProfileStore.setLastChannel(this, profile.id, index);
        if ((c.file != null) != (recPlaying != null)) setZoom(0);
        recPlaying = c.file != null ? c : null;
        player.stop();
        coverVideo(true);   // black until the new channel's first picture (no old, wrongly scaled frame)
        final Profile p = profile;
        final Source cl = client;
        tuneStartedMs = SystemClock.elapsedRealtime();
        bytesIn = 0;
        KamLog.i("tune", "channel " + c.num + " \"" + c.name + "\" (" + p.typeName() + ", profile \"" + p.name + "\")");
        final boolean askFirst = zapAllowed != index && retries == 0
                && cl instanceof E2Source && p.zap && !p.transcode && c.url == null && c.file == null
                && !(tsRec != null && tsIdx == index);   // my own timeshift recording of this channel is no reason to ask
        zapAllowed = -1;
        final java.util.concurrent.Future<?> stopping = tsStopping;
        io.execute(() -> {
            // the old channel's timeshift recording must be stopped before the box zaps (one tuner)
            if (stopping != null) try { stopping.get(5, java.util.concurrent.TimeUnit.SECONDS); } catch (Exception ignored) { }
            if (askFirst) {
                E2Source.Busy busy = ((E2Source) cl).busyBeforeZap(c);
                if (busy != null) {
                    KamLog.i("tune", "box busy before zap: " + busy.text);
                    h.post(() -> { if (token == tuneToken) askBusy(busy, index, false); });
                    return;
                }
            }
            String url = null, err = null;
            long t0 = SystemClock.elapsedRealtime();
            try {
                url = cl.prepareStream(c);
                KamLog.i("tune", "stream address ready in " + (SystemClock.elapsedRealtime() - t0) + " ms: " + KamLog.safeUrl(url)
                        + (cl.streamMime() != null ? " (" + cl.streamMime() + ")" : ""));
            } catch (IOException e) {
                err = e.getMessage();
                KamLog.e("tune", "preparing stream failed after " + (SystemClock.elapsedRealtime() - t0) + " ms", e);
            }
            final String u = url, er = err;
            h.post(() -> {
                if (token != tuneToken || player == null) return;
                if (u == null) showMsg("Brak połączenia z serwerem: " + er, 5000);
                else startStream(u, cl.streamHeaders(), cl.streamMime(),
                        p.isIptv() || c.url != null || p.transcode);   // transcoded (TVHeadend, Enigma2): also MKV/WebM/MP4
            });
        });
    }

    /** An Enigma2 bouquet entry that is a web link: played straight from the link, no tuner involved. */
    private boolean isLink(int idx) {
        return client instanceof E2Source && idx >= 0 && idx < channels.size() && channels.get(idx).url != null;
    }

    /** A channel the user agreed to zap the box to, after the busy-tuner question (-1 = none). */
    private int zapAllowed = -1;

    /**
     * The box's tuner is busy (TV or recording): zap anyway or leave it. With zapOnce the profile does not
     * zap by itself, so I zap just this once.
     */
    private void askBusy(E2Source.Busy busy, int index, boolean zapOnce) {
        if (isFinishing() || index < 0 || index >= channels.size()) return;
        coverVideo(false);
        final String msg = busy.text;
        if (!busy.canZap) {
            new android.app.AlertDialog.Builder(this)
                    .setTitle(msg)
                    .setMessage("Dekoder nie odda tunera, dopóki tamto urządzenie ogląda. Spróbuj ponownie później.")
                    .setPositiveButton("OK", null)
                    .show();
            return;
        }
        final Channel c = channels.get(index);
        final Source cl = client;
        new android.app.AlertDialog.Builder(this)
                .setTitle(msg)
                .setMessage("Przełączyć dekoder na „" + c.name + "”?"
                        + (msg.contains("nagrywanie") ? "\nPrzy jednym tunerze może to przerwać nagrywanie." : "\nNa telewizorze przy dekoderze zmieni się kanał."))
                .setPositiveButton("Przełącz kanał", (d, w) -> {
                    if (current != index && pending != index) return;
                    retries = 0;
                    zapAllowed = index;
                    if (!zapOnce) { doTune(index, ++tuneToken); return; }
                    final int token = ++tuneToken;
                    io.execute(() -> {
                        try { ((E2Source) cl).zapOnce(c); } catch (IOException e) { KamLog.e("tune", "zap failed", e); }
                        h.post(() -> { if (token == tuneToken) doTune(index, ++tuneToken); });
                    });
                })
                .setNegativeButton("Anuluj", (d, w) -> showMsg("Kanał nie został przełączony", 3000))
                .show();
    }

    private void zapRelative(int d) {
        leaveSpecial();
        if (channels.isEmpty()) return;
        int base = pending >= 0 ? pending : Math.max(current, 0);
        int n = ((base + d) % channels.size() + channels.size()) % channels.size();
        tune(n, 500);
    }

    // ---------------------------------------------------------------- screens

    private void showMenu() {
        closeGroupPanel();
        state = MENU;
        epgScreen.setVisibility(View.GONE);
        menuScreen.setVisibility(View.VISIBLE);
        listScreen.setVisibility(View.GONE);
        playerView.setVisibility(View.GONE);
        hideOverlays();
        touchLayer.setVisibility(View.GONE);
        int n = tiles.getChildCount();
        if (n > 0) {
            View t = tiles.getChildAt(Math.min(lastTile, n - 1));
            t.requestFocus();
            t.post(() -> { if (state == MENU && !t.hasFocus()) t.requestFocus(); });   // after the window regains focus
        }
        checkUpdate();
    }

    // ---------------------------------------------------------------- updates (GitHub releases)

    private static long lastUpdateCheck;     // elapsedRealtime of the last question to GitHub
    private Updater.Release updateOffer;     // a newer version waiting to be offered in the start menu

    /** On the start menu: ask GitHub at app start (and again after half an hour away), offer only here. */
    private void checkUpdate() {
        long now = SystemClock.elapsedRealtime();
        if (lastUpdateCheck == 0 || now - lastUpdateCheck > 30 * 60_000L) {
            lastUpdateCheck = now;
            Updater.cleanup(this);
            Updater.check((r, err) -> { if (r != null) { updateOffer = r; offerUpdate(); } });
        }
        offerUpdate();
    }

    private void offerUpdate() {
        if (updateOffer == null || state != MENU || Screen.anyOpen() || isFinishing()) return;
        Updater.Release r = updateOffer;
        updateOffer = null;      // "Anuluj": asked again at the next start
        Updater.offer(this, r);
    }

    private void stopToMenu() {
        stopStream();
        profile = null;
        client = null;
        channels.clear();
        allChannels.clear();
        groups.clear();
        tabsFocus = false;
        adapter.notifyDataSetChanged();
        h.removeCallbacks(epgTick);
        showMenu();
    }

    private void hideOverlays() {
        infobar.setVisibility(View.GONE);
        clockChip.setVisibility(View.GONE);
        infoPanel.setVisibility(View.GONE);
        trackPanel.setVisibility(View.GONE);
        brake.setVisibility(View.GONE);
        if (recUi != null) recUi.hide();
    }

    private void buildMenu() {
        tiles.removeAllViews();
        for (int i = 0; i < profiles.size(); i++) {
            Profile p = profiles.get(i);
            final int idx = i;
            // Up to two sources keep the big tiles; more get narrower ones (and the row scrolls if still too wide).
            addTile(R.drawable.ic_tv, "Telewizja", p.name, profiles.size() <= 2 ? 218 : 186, v -> { lastTile = idx; openProfile(p); });
        }
        final int sIdx = profiles.size();
        addTile(R.drawable.ic_settings, "Ustawienia", null, 150, v -> {
            lastTile = sIdx;
            // Settings is a window inside this activity (no activity transition, so the TV keeps its rate).
            Screen.setOnAllClosed(this::reloadAfterSettings);
            Screen.open(this, new Intent(this, SettingsActivity.class));
        });
        // The start menu needs no key hints; only a first start gets a pointer to Settings.
        menuHint.setText(profiles.isEmpty() ? "Zacznij od Ustawień: dodaj dekoder Enigma2." : "");
    }

    private void addTile(int icon, String title, String sub, int widthDp, View.OnClickListener click) {
        LinearLayout t = new LinearLayout(this);
        t.setOrientation(LinearLayout.VERTICAL);
        t.setGravity(Gravity.CENTER);
        t.setBackgroundResource(R.drawable.bg_tile);
        t.setFocusable(true);
        t.setClickable(true);
        t.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(widthDp), dp(200));
        lp.setMargins(dp(13), 0, dp(13), 0);
        tiles.addView(t, lp);

        ImageView iv = new ImageView(this);
        iv.setImageResource(icon);
        iv.setDuplicateParentStateEnabled(true);
        iv.setImageTintList(getColorStateList(R.color.tile_icon));
        t.addView(iv, new LinearLayout.LayoutParams(dp(sub == null ? 44 : 58), dp(sub == null ? 44 : 58)));

        TextView tv = new TextView(this);
        tv.setText(title);
        tv.setTextSize(sub == null ? 17 : 21);
        tv.setTypeface(Typeface.DEFAULT_BOLD);
        tv.setPadding(0, dp(10), 0, 0);
        tv.setGravity(Gravity.CENTER);
        t.addView(tv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        if (sub != null) {
            TextView s = new TextView(this);
            s.setText(sub);
            s.setTextSize(14);
            s.setTypeface(Typeface.DEFAULT_BOLD);
            s.setDuplicateParentStateEnabled(true);
            s.setTextColor(getColorStateList(R.color.tile_sub));
            s.setPadding(0, dp(6), 0, 0);
            t.addView(s, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
    }

    private static boolean hasEmptyGroup(Profile p, List<Channel> all) {
        for (String[] b : p.bouquets) {
            boolean any = false;
            for (Channel c : all) if (c.groups.contains(b[0])) { any = true; break; }
            if (!any) return true;
        }
        return false;
    }

    private void openProfile(Profile p) {
        profile = p;
        client = Source.of(p);
        adapter.setClient(client);
        channels.clear();
        allChannels.clear();
        groups.clear();
        tabsFocus = false;
        h.removeCallbacks(searchRun);
        searchQuery = "";
        search.setText("");
        search.setVisibility(p.isIptv() ? View.VISIBLE : View.GONE);
        sortBtn.setVisibility(p.isIptv() ? View.VISIBLE : View.GONE);
        updateSortBtn();
        buildTabs();
        adapter.notifyDataSetChanged();
        current = -1;
        focused = 0;
        listTitle.setText("Telewizja " + p.name);
        listCount.setText("");
        listEmpty.setText("Ładowanie kanałów…");
        listEmpty.setVisibility(View.VISIBLE);
        showList(false);
        final Source cl = client;
        io.execute(() -> {
            List<Channel> all = new ArrayList<>();
            String err = null;
            long t0 = SystemClock.elapsedRealtime();
            try {
                all.addAll(cl.channels());
                KamLog.i("list", "profile \"" + p.name + "\" (" + p.typeName() + "): " + all.size() + " channels in "
                        + (SystemClock.elapsedRealtime() - t0) + " ms");
                // A saved bouquet/tag without channels: the box probably got a new list (new file names).
                // Find the groups again by name, save the profile and load once more – no trip to Settings.
                if (!p.isIptv() && hasEmptyGroup(p, all)) {
                    int[] st = new int[3];
                    List<String[]> fixed = Source.remap(p.bouquets, cl.groups(), st);
                    KamLog.i("list", "empty group(s): kept " + st[0] + ", found by name " + st[1] + ", missing " + st[2]);
                    if (fixed != null) {
                        p.bouquets.clear();
                        p.bouquets.addAll(fixed);
                        ProfileStore.put(this, p);
                        all.clear();
                        all.addAll(cl.channels());
                        if (st[1] > 0) h.post(() -> showMsg("Lista na " + (p.isTvh() ? "serwerze" : "dekoderze")
                                + " się zmieniła – " + (p.isTvh() ? "tagi" : "bukiety") + " dopasowane po nazwie", 5000));
                    }
                    if (st[2] > 0) h.post(() -> showMsg("Część " + (p.isTvh() ? "tagów" : "bukietów") + " nie istnieje już na "
                            + (p.isTvh() ? "serwerze" : "dekoderze") + " – wybierz je w Ustawieniach profilu", 8000));
                }
            } catch (Throwable e) {   // OutOfMemoryError included: a message, never a closed app
                err = e instanceof OutOfMemoryError ? "lista jest za duża dla pamięci tego urządzenia" : e.getMessage();
                KamLog.e("list", "profile \"" + p.name + "\": channel list failed", e);
            }
            final String er = err;
            h.post(() -> {
                if (profile != p) return;
                allChannels.clear();
                allChannels.addAll(all);
                groups.clear();
                for (String[] b : p.bouquets) {
                    for (Channel c : all) if (c.groups.contains(b[0])) { groups.add(b); break; }
                }
                if (groups.size() > 1) groups.add(new String[]{"*", "Wszystkie"});
                else groups.clear();
                if (cl instanceof E2Source) {
                    // The box's recordings and timers go first in the side panel; with one bouquet it gets its own entry.
                    if (groups.isEmpty()) groups.add(new String[]{"*", p.bouquets.size() == 1 ? p.bouquets.get(0)[1] : "Wszystkie"});
                    groups.add(new String[]{REC, "Nagrania"});
                    groups.add(new String[]{TIM, "Zaplanowane nagrania"});
                }
                group = 0;
                for (int i = 0; i < groups.size(); i++) if (!groups.get(i)[0].startsWith("#")) { group = i; break; }
                String last = ProfileStore.lastGroup(this, p.id);
                for (int i = 0; i < groups.size(); i++) if (groups.get(i)[0].equals(last)) group = i;
                buildTabs();
                filterChannels();
                adapter.notifyDataSetChanged();
                if (channels.isEmpty()) {
                    listEmpty.setText(er != null ? "Brak połączenia z serwerem:\n" + er : "Brak kanałów w wybranych " + p.groupWord());
                    return;
                }
                listEmpty.setVisibility(View.GONE);
                focusRow(0);
                updateCount();
                refreshEpg();
                if (cl instanceof E2Source && Timeshift.enabled(this)) {
                    // leftovers of my timeshift (the app was closed hard): removed from the box's disk
                    final String dev = Timeshift.device(this);
                    final E2Source e2 = (E2Source) cl;
                    tsIo.execute(() -> {
                        e2.cleanupTimeshift(dev);
                        E2Source.TsConfig t = e2.tsConfig();   // the box's own start delay, when it has one
                        h.post(() -> tsDelayMs = t.delay > 0 ? t.delay * 1000L : 4000);
                    });
                }
                if (cl instanceof E2Source) {
                    if (!p.id.equals(recFor)) { recRows.clear(); recLoaded = false; recDeleted.clear(); }
                    recFor = p.id;
                    timRows.clear(); timers.clear();
                    timLoaded = false;
                    reloadTimers();
                    h.removeCallbacks(timerTick);
                    h.postDelayed(timerTick, 30_000);
                }
            });
        });
    }

    /** Fills {@link #channels} from {@link #allChannels} for the chosen group, numbered from 1. */
    private void filterChannels() {
        channels.clear();
        if (special()) {   // recordings or timers of the box; the search looks in titles, channels and descriptions
            for (Channel c : REC.equals(gid()) ? recRows : timRows) {
                if (!searchQuery.isEmpty()) {
                    if (c.searchKey == null) c.searchKey = norm(c.name + " " + c.now.title + " " + c.now.desc);
                    if (!c.searchKey.contains(searchQuery)) continue;
                }
                channels.add(c);
            }
            for (int i = 0; i < channels.size(); i++) channels.get(i).num = i + 1;
            return;
        }
        if (!searchQuery.isEmpty()) {         // searching: every group of the profile, each channel once
            Set<String> seen = new HashSet<>();
            for (Channel c : allChannels) {
                if (c.searchKey == null) c.searchKey = norm(c.name);
                if (c.searchKey.contains(searchQuery) && seen.add(c.sref)) channels.add(c);
            }
            sortChannels();
            return;
        }
        String gid = groups.isEmpty() ? null : groups.get(group)[0];
        Set<String> seen = new HashSet<>();
        for (Channel c : allChannels) {
            if (gid == null || ("*".equals(gid) ? seen.add(c.sref) : c.groups.contains(gid))) channels.add(c);
        }
        sortChannels();
    }

    /** Applies the order chosen for this group (IPTV only) and numbers the channels from 1 in that order. */
    private void sortChannels() {
        int mode = sortMode();
        if (mode != 0) {
            java.util.Comparator<Channel> cmp = (a, b) -> sortKey(a).compareTo(sortKey(b));
            java.util.Collections.sort(channels, mode == 1 ? cmp : cmp.reversed());
        }
        for (int i = 0; i < channels.size(); i++) channels.get(i).num = i + 1;
        updateSortBtn();
    }

    private void buildTabs() {
        listTabs.removeAllViews();
        closeGroupPanel();
        if (sideGroups()) {
            listTabs.setVisibility(View.GONE);
            String gw = groupsWord();
            ((TextView) findViewById(R.id.listHint)).setText(touchUi
                    ? "Dotknij kanału, aby oglądać   przytrzymaj: przewodnik   dotknij tytułu: " + gw + "   WSTECZ menu startowe"
                    : "▲ ▼ kanał   " + (profile.isIptv() ? "▲ na pierwszym: szukaj   " : "")
                      + "◀ ▶ strona   ◀ na pierwszym: " + gw + "   OK oglądaj   przytrzymaj OK: przewodnik   WSTECZ menu startowe");
            updateTabs();
            return;
        }
        listTabs.setVisibility(groups.size() > 1 ? View.VISIBLE : View.GONE);
        ((TextView) findViewById(R.id.listHint)).setText(touchUi
                ? (groups.size() > 1 ? "Dotknij kanału, aby oglądać   przytrzymaj: przewodnik   dotknij zakładki: grupa   WSTECZ menu startowe"
                                     : "Dotknij kanału, aby oglądać   przytrzymaj: przewodnik   WSTECZ menu startowe")
                : groups.size() > 1
                ? "▲ ▼ kanał   ▲ na pierwszym: grupy (◀ ▶ zmiana, ▼ powrót)   ◀ ▶ strona   OK oglądaj   przytrzymaj OK: przewodnik   WSTECZ menu startowe"
                : "▲ ▼ kanał   ◀ ▶ strona   OK oglądaj   przytrzymaj OK: przewodnik   WSTECZ menu startowe");
        for (int i = 0; i < groups.size(); i++) {
            final int gi = i;
            TextView t = new TextView(this);
            t.setText(groups.get(i)[1]);
            t.setTextSize(13);
            t.setTypeface(Typeface.DEFAULT_BOLD);
            t.setSingleLine(true);
            t.setBackgroundResource(R.drawable.bg_grouptab);
            t.setTextColor(getColorStateList(R.color.grouptab_text));
            t.setPadding(dp(11), dp(4), dp(11), dp(4));
            t.setFocusable(true);
            t.setOnClickListener(v -> { if (gi != group) selectGroup(gi); });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.rightMargin = dp(6);
            listTabs.addView(t, lp);
        }
        updateTabs();
    }

    /** List title: with side groups it also names the group shown. */
    private void updateListTitle() {
        if (profile == null) return;
        String g = !searchQuery.isEmpty() ? "  ›  Szukaj"
                : sideGroups() && group < groups.size() ? "  ›  " + groups.get(group)[1] : "";
        listTitle.setText("Telewizja " + profile.name + g);
        updateGroupChip();
    }

    /** Groups hint next to the title; turns yellow on the first row, where ◀ opens the groups. */
    private void updateGroupChip() {
        if (groupChip == null) return;
        if (profile == null || !sideGroups()) { groupChip.setVisibility(View.GONE); return; }
        int n = 0;
        int all = 0;
        for (String[] gr : groups) {
            if (gr[0].startsWith("#")) continue;
            all++;
            if (!"*".equals(gr[0])) n++;
        }
        if (n == 0) n = all;   // Enigma2 with one bouquet: that one
        groupChip.setText((touchUi ? "▤ " : "◀ ") + groupCount(n));
        groupChip.setTextColor(!touchUi && focused == 0 && !tabsFocus ? 0xFFFFC107 : 0xFF8A8A8E);
        groupChip.setVisibility(View.VISIBLE);
    }

    private void openGroupPanel() {
        if (groupPanel == null) {
            groupPanel = new android.widget.ScrollView(this);
            groupPanel.setBackgroundColor(0xF2141416);
            groupPanel.setVerticalScrollBarEnabled(false);
            groupPanelList = new LinearLayout(this);
            groupPanelList.setOrientation(LinearLayout.VERTICAL);
            groupPanelList.setPadding(dp(18), dp(20), dp(18), dp(20));
            groupPanel.addView(groupPanelList);
            root.addView(groupPanel, new FrameLayout.LayoutParams(dp(300), ViewGroup.LayoutParams.MATCH_PARENT, Gravity.START));
        }
        groupPanelList.removeAllViews();
        TextView head = new TextView(this);
        head.setText(groupsWord().toUpperCase(java.util.Locale.ROOT));
        head.setTextSize(12);
        head.setTypeface(Typeface.DEFAULT_BOLD);
        head.setTextColor(0xFFA1A1A8);
        head.setPadding(dp(8), 0, 0, dp(10));
        groupPanelList.addView(head);
        for (int i = 0; i < groups.size(); i++) {
            final int gi = i;
            TextView t = new TextView(this);
            t.setText(groups.get(i)[1]);
            t.setTextSize(15);
            t.setTypeface(Typeface.DEFAULT_BOLD);
            t.setSingleLine(true);
            t.setEllipsize(android.text.TextUtils.TruncateAt.END);
            t.setBackgroundResource(R.drawable.bg_grouptab);
            t.setTextColor(getColorStateList(R.color.grouptab_text));
            t.setPadding(dp(12), dp(8), dp(12), dp(8));
            t.setFocusable(true);
            t.setActivated(i == group);
            t.setOnClickListener(v -> {
                closeGroupPanel();
                if (gi != group) selectGroup(gi);
                else if (!channels.isEmpty()) focusRow(focused);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(4);
            groupPanelList.addView(t, lp);
        }
        groupPanel.setVisibility(View.VISIBLE);
        groupPanelOpen = true;
        View cur = groupPanelList.getChildAt(group + 1);
        if (cur != null) cur.requestFocus();
    }

    private void closeGroupPanel() {
        if (!groupPanelOpen) return;
        groupPanelOpen = false;
        groupPanel.setVisibility(View.GONE);
        if (state == LIST && !channels.isEmpty()) focusRow(focused);
    }

    private void updateTabs() {
        updateListTitle();
        for (int i = 0; i < listTabs.getChildCount(); i++) listTabs.getChildAt(i).setActivated(i == group);
        if (tabsFocus && group < listTabs.getChildCount()) listTabs.getChildAt(group).requestFocus();
    }

    /** Switches the list to another group; the stream keeps playing even if the group lacks its channel. */
    private void selectGroup(int gi) {
        group = gi;
        boolean sp = special();
        if (!sp) ProfileStore.setLastGroup(this, profile.id, groups.get(gi)[0]);
        if (!searchQuery.isEmpty() || search.length() > 0) {   // picking a group ends the search
            h.removeCallbacks(searchRun);
            searchQuery = "";
            search.setText("");
        }
        if (client instanceof E2Source) search.setVisibility(sp ? View.VISIBLE : View.GONE);
        search.setHint(sp ? (REC.equals(gid()) ? "Szukaj nagrania" : "Szukaj w zaplanowanych") : "Szukaj kanału");
        refilter(true);
        if (sp) {
            showBoxEmpty();
            if (REC.equals(gid())) reloadRecordings(); else reloadTimers();
        }
    }

    private String gid() { return group >= 0 && group < groups.size() ? groups.get(group)[0] : null; }

    /** The list shows the box's recordings or timers, not channels. */
    private boolean special() { String g = gid(); return g != null && g.startsWith("#"); }

    private void showBoxEmpty() {
        if (!special() || !channels.isEmpty()) return;
        boolean rec = REC.equals(gid());
        listEmpty.setText(!searchQuery.isEmpty() ? "Nic nie pasuje do „" + search.getText().toString().trim() + "”"
                : !(rec ? recLoaded : timLoaded) ? (rec ? "Ładowanie nagrań z dekodera…" + (recProgress.isEmpty() ? "" : " (" + recProgress + ")") : "Ładowanie zaplanowanych nagrań…")
                : rec ? "Brak nagrań na dysku dekodera" : "Brak zaplanowanych nagrań – zaplanuj je w przewodniku (" + (touchUi ? "dotknij audycji" : "OK na audycji") + " → Nagrywaj)");
        listEmpty.setVisibility(View.VISIBLE);
        showDetailsEmpty();
    }

    private void showDetailsEmpty() {
        dChannel.setText("");
        dTitle.setText(REC.equals(gid()) ? "Nagrania" : "Zaplanowane nagrania");
        dTime.setText("");
        dProg.setVisibility(View.INVISIBLE);
        dDesc.setText("");
        dNext.setText("");
    }

    /** Fills the list again (group or search changed); the playing channel keeps playing. */
    private void refilter(boolean focusList) { refilter(focusList, false); }

    /** keepSame: only the order changed (the list then starts at its first row). */
    private void refilter(boolean focusList, boolean keepSame) {
        Channel cur = current >= 0 && current < channels.size() ? channels.get(current) : detached;
        Channel pen = pending >= 0 && pending < channels.size() ? channels.get(pending) : null;
        filterChannels();
        int nc = indexOf(cur), np = indexOf(pen);
        current = nc;
        detached = cur != null && nc < 0 ? cur : null;
        if (pen != null && np < 0) {   // a zap still waiting: cancel it, the old stream goes on
            h.removeCallbacks(tuneRunnable);
            tuneToken++;
        }
        pending = np;
        adapter.setPlaying(current);
        adapter.notifyDataSetChanged();
        int row = pending >= 0 ? pending : Math.max(current, 0);
        focused = Math.min(row, Math.max(0, channels.size() - 1));
        if (keepSame || !searchQuery.isEmpty()) focused = 0;   // new order or search: start at the top
        if (!channels.isEmpty()) {
            lm.jumpTo(focused, dp(38));
            showDetails(focused);
        }
        if (!searchQuery.isEmpty() && channels.isEmpty()) {
            listEmpty.setText("Brak kanałów pasujących do „" + search.getText().toString().trim() + "”");
            listEmpty.setVisibility(View.VISIBLE);
        } else if (!channels.isEmpty()) {
            listEmpty.setVisibility(View.GONE);
        }
        if (tabsFocus) updateTabs();
        else if (focusList) focusRow(focused);
        updateListTitle();
        updateCount();
    }

    private int indexOf(Channel c) {
        if (c == null) return -1;
        for (int i = 0; i < channels.size(); i++) if (channels.get(i) == c) return i;
        for (int i = 0; i < channels.size(); i++) if (channels.get(i).sref.equals(c.sref)) return i;
        return -1;
    }

    private void updateCount() {
        String more = REC.equals(gid()) && !recProgress.isEmpty() ? "   ·   ładowanie, " + recProgress : "";
        listCount.setText(channels.isEmpty() ? (more.isEmpty() ? "" : more.substring(7)) : (focused + 1) + " / " + channels.size() + more);
        updateGroupChip();
    }

    private void showList(boolean fromWatch) {
        state = LIST;
        epgScreen.setVisibility(View.GONE);
        menuScreen.setVisibility(View.GONE);
        listScreen.setVisibility(View.VISIBLE);
        hideOverlays();
        touchLayer.setVisibility(View.GONE);
        boolean streaming = current >= 0 || pending >= 0 || detached != null;
        previewHint.setVisibility(streaming ? View.GONE : View.VISIBLE);
        if (streaming) placePlayerIn(previewFrame);
        else playerView.setVisibility(View.GONE);
        if (tabsFocus) { tabsFocus = false; updateTabs(); }
        closeGroupPanel();
        if (fromWatch && !channels.isEmpty()) focusRow(pending >= 0 ? pending : current);
    }

    private void placePlayerIn(FrameLayout frame) {
        final int st = state;
        frame.post(() -> {
            if (state != st || (st != LIST && st != EPG)) return;
            int[] a = new int[2], r = new int[2];
            frame.getLocationInWindow(a);
            root.getLocationInWindow(r);
            int inset = dp(1);
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) playerView.getLayoutParams();
            lp.width = frame.getWidth() - 2 * inset;
            lp.height = frame.getHeight() - 2 * inset;
            lp.leftMargin = a[0] - r[0] + inset;
            lp.topMargin = a[1] - r[1] + inset;
            lp.gravity = Gravity.TOP | Gravity.START;
            playerView.setLayoutParams(lp);
            if (playerView.getSubtitleView() != null) playerView.getSubtitleView().setVisibility(View.GONE);
            playerView.setVisibility(View.VISIBLE);
        });
    }

    private void playerFullscreen() {
        FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) playerView.getLayoutParams();
        lp.width = ViewGroup.LayoutParams.MATCH_PARENT;
        lp.height = ViewGroup.LayoutParams.MATCH_PARENT;
        lp.leftMargin = 0;
        lp.topMargin = 0;
        playerView.setLayoutParams(lp);
        if (playerView.getSubtitleView() != null) playerView.getSubtitleView().setVisibility(View.VISIBLE);
        playerView.setVisibility(View.VISIBLE);
    }

    private void showWatch() {
        closeGroupPanel();
        state = WATCH;
        epgScreen.setVisibility(View.GONE);
        listScreen.setVisibility(View.GONE);
        menuScreen.setVisibility(View.GONE);
        playerFullscreen();
        touchLayer.setVisibility(View.VISIBLE);
        infoPanel.setVisibility(View.GONE);
        trackPanel.setVisibility(View.GONE);
    }

    private void focusRow(int pos) {
        if (pos < 0 || pos >= channels.size()) return;
        focused = pos;
        lm.jumpTo(pos, dp(38));
        // Move the focus before the list is drawn at its new place: otherwise for one frame the old row,
        // still on screen (paging up), and the new one are both highlighted.
        rv.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
            @Override public boolean onPreDraw() {
                rv.getViewTreeObserver().removeOnPreDrawListener(this);
                View v = lm.findViewByPosition(pos);
                if (v == null || v.hasFocus()) return true;
                v.requestFocus();
                return false;   // skip this frame; the next one already has the new highlight only
            }
        });
        rv.post(() -> {
            View v = lm.findViewByPosition(pos);
            if (v != null) v.requestFocus();
            else rv.postDelayed(() -> {
                View w = lm.findViewByPosition(pos);
                if (w != null) w.requestFocus();
            }, 50);
        });
        showDetails(pos);
    }

    private void page(int dir) {
        if (channels.isEmpty()) return;
        int visible = Math.max(1, rv.getHeight() / dp(38) - 1);
        int n = Math.max(0, Math.min(channels.size() - 1, focused + dir * visible));
        focusRow(n);
    }

    // ---------------------------------------------------------------- list callbacks

    @Override public void onFocus(int pos) {
        tabsFocus = false;
        focused = pos;
        updateCount();
        showDetails(pos);
    }

    @Override public void onPick(int pos) {
        lastActivity = SystemClock.elapsedRealtime();
        if (pos >= 0 && pos < channels.size() && channels.get(pos).timer != null) { timerDialog(channels.get(pos).timer); return; }
        showWatch();
        if (pos == current && player != null && player.getPlaybackState() != Player.STATE_IDLE) showInfobar(pos);
        else tune(pos, 0);
    }

    @Override public void onLongPick(int pos) {
        if (pos >= 0 && pos < channels.size() && channels.get(pos).file != null) { recMenu(channels.get(pos)); return; }
        if (special()) { onPick(pos); return; }
        showEpg(pos, LIST);
    }

    // ---------------------------------------------------------------- programme guide

    private void showEpg(int row, int returnTo) {
        closeGroupPanel();
        if (special()) {   // the guide is for channels: leave the recordings for the channel group first
            leaveSpecial();
            row = current >= 0 ? current : 0;
        }
        if (channels.isEmpty() || profile == null) return;
        if (row < 0) row = focused;
        epgReturn = returnTo;
        state = EPG;
        h.removeCallbacks(hideInfobar);
        hideOverlays();
        touchLayer.setVisibility(View.GONE);
        listScreen.setVisibility(View.GONE);
        menuScreen.setVisibility(View.GONE);
        epgScreen.setVisibility(View.VISIBLE);
        epgTitle.setText("Przewodnik  ›  Telewizja " + profile.name);
        boolean streaming = current >= 0 || pending >= 0;
        epgPreviewHint.setVisibility(streaming ? View.GONE : View.VISIBLE);
        if (streaming) placePlayerIn(epgPreview);
        else playerView.setVisibility(View.GONE);
        // Guide data older than half an hour is asked for again: the box may have changed its programme
        // (and the numbers of its events, which a recording needs).
        long nowMs = SystemClock.elapsedRealtime();
        for (Channel c : channels) {
            if (!c.eventsLoading && c.eventsAt != 0 && nowMs - c.eventsAt > 30 * 60_000L) {
                c.events.clear();
                c.eventsUntil = 0;
                c.eventsAt = 0;
            }
        }
        epg.show(channels, row, current);
        if (client instanceof E2Source) reloadTimers();
        boolean e2 = client instanceof E2Source;
        ((TextView) findViewById(R.id.epgHint)).setText(touchUi
                ? (e2 ? "Dotknij programu: przełącz / info / nagrywaj   przytrzymaj: opis   WSTECZ powrót"
                      : "Dotknij programu: przełącz na kanał   WSTECZ powrót")
                : e2 ? "▲ ▼ kanał   ◀ ▶ program   OK przełącz / info / nagrywaj   przytrzymaj OK: opis   REC nagraj trwający   WSTECZ powrót"
                : "▲ ▼ kanał   ◀ ▶ program   OK przełącz na kanał   przytrzymaj OK: pełny opis   WSTECZ powrót");
    }

    private void closeEpg() {
        int row = epg.row();
        boolean streaming = current >= 0 || pending >= 0;
        if (epgReturn == WATCH && streaming) {
            showWatch();
        } else {
            showList(false);
            focusRow(row);
        }
    }

    private String dayPrefix(long t) {
        java.util.Calendar a = java.util.Calendar.getInstance(), b = java.util.Calendar.getInstance();
        b.setTimeInMillis(t * 1000);
        if (a.get(java.util.Calendar.DAY_OF_YEAR) == b.get(java.util.Calendar.DAY_OF_YEAR)
                && a.get(java.util.Calendar.YEAR) == b.get(java.util.Calendar.YEAR)) return "";
        a.add(java.util.Calendar.DAY_OF_YEAR, 1);
        if (a.get(java.util.Calendar.DAY_OF_YEAR) == b.get(java.util.Calendar.DAY_OF_YEAR)) return "jutro ";
        return new SimpleDateFormat("EEE d.MM ", pl).format(new Date(t * 1000));
    }

    private final EpgView.Host epgHost = new EpgView.Host() {
        @Override public void needEvents(int row) {
            if (profile == null || row < 0 || row >= channels.size()) return;
            final Channel c = channels.get(row);
            final Profile p = profile;
            final Source cl = client;
            final long from = c.eventsUntil == 0 ? System.currentTimeMillis() / 1000 / 1800 * 1800 : c.eventsUntil;
            final int minutes = 6 * 60;
            c.eventsLoading = true;
            if (c.eventsAt == 0) c.eventsAt = SystemClock.elapsedRealtime();
            epgIo.execute(() -> {
                List<Channel.Epg> got;
                try { got = cl.events(c, from, minutes); } catch (Throwable e) { got = null; }
                final List<Channel.Epg> res = got;
                h.post(() -> {
                    if (profile != p) return;
                    c.eventsLoading = false;
                    if (res != null) {
                        long last = c.events.isEmpty() ? 0 : c.events.get(c.events.size() - 1).begin;
                        for (Channel.Epg e : res) if (e.begin > last) { c.events.add(e); last = e.begin; }
                    }
                    c.eventsUntil = Math.max(c.eventsUntil, from + minutes * 60L);
                    // The box had nothing (yet) or did not answer: I do not keep "no data" for long,
                    // a minute later this part of the guide is asked for again.
                    if (res == null || res.isEmpty()) {
                        final long asked = c.eventsUntil;
                        h.postDelayed(() -> {
                            if (profile != p || c.eventsLoading || c.eventsUntil != asked) return;
                            c.eventsUntil = from;
                            if (state == EPG) epg.refresh();
                        }, 60_000);
                    }
                    if (!timers.isEmpty()) for (Channel.Epg e : c.events) markTimer(c, e);
                    if (state == EPG) epg.eventsLoaded(row);
                });
            });
        }

        @Override public void onSelected(int row, Channel.Epg e) {
            Channel c = channels.get(row);
            long now = System.currentTimeMillis() / 1000;
            eChannel.setText(c.num + "  " + c.name);
            if (e == null) {
                eTitle.setText(c.eventsLoading || c.eventsUntil == 0 ? "Ładowanie programu…" : "Brak informacji o programie");
                eTime.setText("");
                eProg.setVisibility(View.INVISIBLE);
                eTimer.setVisibility(View.GONE);
                eDesc.setText("");
                return;
            }
            eTitle.setText(e.title);
            boolean running = e.begin <= now && now < e.end();
            String rel = running ? "jeszcze " + Math.max(0, (e.end() - now) / 60) + " min"
                    : e.begin > now ? "za " + relTime(e.begin - now) : "";
            eTime.setText(dayPrefix(e.begin) + span(e) + "   ·   " + e.duration / 60 + " min" + (rel.isEmpty() ? "" : "   ·   " + rel));
            // Where the grey dot sits, a box timer shows what it does: a red dot for recording, a blue one for watching.
            E2Source.Timer et = e.timer == 1 && running ? timerFor(c, e) : null;
            // "Recording" only when the box really writes a file; until then it is only starting.
            eTimer.setText(e.timer == 1 ? (running ? (et == null || et.recording() ? "● Nagrywanie" : "● Nagrywanie – dekoder uruchamia…")
                    : "● Nagrywanie zaplanowane")
                    : e.timer == 2 ? "◉ Oglądanie zaplanowane" : "");
            eTimer.setTextColor(e.timer == 1 ? 0xFFE53935 : 0xFF64B5F6);
            eTimer.setVisibility(e.timer != 0 ? View.VISIBLE : View.GONE);
            eProg.setProgress(e.progress(now));
            eProg.setVisibility(running && e.timer == 0 ? View.VISIBLE : View.INVISIBLE);
            eDesc.setText(e.desc);
        }

        @Override public void onPick(int row, Channel.Epg e) {
            lastActivity = SystemClock.elapsedRealtime();
            // Enigma2: OK opens the small menu (switch, info, record); other sources switch as before
            if (client instanceof E2Source && e != null) {
                epgMenu(row, channels.get(row), e);
                return;
            }
            onPickChannel(row);
        }

        @Override public void onLongPick(int row, Channel.Epg e) {
            epgInfo(channels.get(row), e);   // long OK: the full description
        }

        @Override public String piconUrl(Channel c) { return client == null ? null : client.piconUrl(c); }

        @Override public Net.Auth auth() { return client == null ? null : client.auth(); }
    };

    // ---------------------------------------------------------------- recordings and timers (Enigma2, all on the box)

    /** From the recordings or timers back to a channel group (the guide and zapping need channels). */
    private void leaveSpecial() {
        if (!special()) return;
        for (int i = 0; i < groups.size(); i++) {
            if (groups.get(i)[0].startsWith("#")) continue;
            String last = ProfileStore.lastGroup(this, profile.id);
            int pick = i;
            for (int j = 0; j < groups.size(); j++) if (groups.get(j)[0].equals(last)) pick = j;
            group = pick;
            if (!searchQuery.isEmpty() || search.length() > 0) { h.removeCallbacks(searchRun); searchQuery = ""; search.setText(""); }
            search.setVisibility(View.GONE);
            refilter(false);
            return;
        }
    }

    private static String srefKey(String s) {
        if (s == null) return "";
        s = s.trim().toUpperCase(java.util.Locale.ROOT);
        while (s.endsWith(":")) s = s.substring(0, s.length() - 1);
        return s;
    }

    private Channel liveBySref(String sref) {
        String k = srefKey(sref);
        for (Channel c : allChannels) if (srefKey(c.sref).equals(k)) return c;
        return null;
    }

    private Channel liveByName(String name) {
        if (name == null || name.isEmpty()) return null;
        String n = norm(name);
        for (Channel c : allChannels) if (norm(c.name).equals(n)) return c;
        return null;
    }

    private String dayPrefixAlways(long t) {
        String p = dayPrefix(t);
        return p.isEmpty() ? "dziś " : p;
    }

    private void reloadRecordings() {
        if (!(client instanceof E2Source)) return;
        final E2Source cl = (E2Source) client;
        final Profile p = profile;
        final int gen = ++recGen;
        io.execute(() -> {
            List<E2Source.Rec> got = null;
            String err = null;
            try {
                got = cl.recordings((soFar, done, known) -> h.post(() -> {
                    if (profile != p || gen != recGen) return;
                    recProgress = "folder " + done + " z " + known;
                    // A first look while the rest is read: only grows the list, never empties what is shown.
                    if (soFar.size() >= recRows.size() || !recLoaded) showRecordings(soFar, false, null);
                }));
            } catch (Throwable e) { err = e.getMessage(); KamLog.e("rec", "recordings list failed", e); }
            final List<E2Source.Rec> res = got;
            final String er = err;
            h.post(() -> {
                if (profile != p || gen != recGen) return;
                recProgress = "";
                showRecordings(res, true, er);
            });
        });
    }

    /** Puts recordings on the list; the highlighted recording stays highlighted while the list fills up. */
    private void showRecordings(List<E2Source.Rec> res, boolean last, String er) {
        if (last) recLoaded = true;
        Channel was = REC.equals(gid()) && focused >= 0 && focused < channels.size() ? channels.get(focused) : null;
        if (res != null) {
            recRows.clear();
            for (E2Source.Rec r : res) {
                if (recDeleted.contains(r.path)) continue;
                Channel c = new Channel();
                c.sref = "rec:" + r.path;
                c.file = r.path;
                c.name = r.channel.isEmpty() ? "Nagranie" : r.channel;
                Channel live = liveByName(r.channel);
                if (live != null) c.picon = live.picon;
                Channel.Epg e = new Channel.Epg();
                e.title = r.title;
                e.begin = r.begin;
                e.duration = r.seconds;
                e.desc = r.desc;
                c.now = e;
                c.info = dayPrefixAlways(r.begin) + hm.format(new Date(r.begin * 1000))
                        + (r.seconds > 0 ? "  ·  " + Math.max(1, r.seconds / 60) + " min" : "") + "   " + r.title;
                recRows.add(c);
            }
            if (last) KamLog.i("rec", res.size() + " recordings on the box");
        }
        if (REC.equals(gid())) {
            boolean onList = state == LIST && !search.hasFocus();
            refilter(onList && was == null);
            int i = indexOf(was);
            if (i >= 0) {
                focused = i;
                lm.jumpTo(i, dp(38));
                showDetails(i);
                if (onList) focusRow(i);
                updateCount();
            }
            if (er != null && recRows.isEmpty()) {
                listEmpty.setText("Nie udało się pobrać nagrań z dekodera:\n" + er);
                listEmpty.setVisibility(View.VISIBLE);
            } else showBoxEmpty();
        }
    }

    private void reloadTimers() {
        if (!(client instanceof E2Source)) return;
        final E2Source cl = (E2Source) client;
        final Profile p = profile;
        io.execute(() -> {
            List<E2Source.Timer> got = null;
            try { got = cl.timers(); } catch (Throwable e) { KamLog.e("rec", "timer list failed", e); }
            final List<E2Source.Timer> res = got;
            h.post(() -> {
                if (profile != p) return;
                timLoaded = true;
                if (res != null) {
                    timers.clear();
                    timers.addAll(res);
                    timRows.clear();
                    for (E2Source.Timer t : res) {
                        Channel c = new Channel();
                        c.sref = "tim:" + t.sref + t.begin;
                        c.timer = t;
                        c.name = t.channel;
                        Channel live = liveBySref(t.sref);
                        if (live != null) c.picon = live.picon;
                        Channel.Epg e = new Channel.Epg();
                        e.title = t.title;
                        e.begin = t.begin;
                        e.duration = (int) (t.end - t.begin);
                        e.desc = t.desc;
                        c.now = e;
                        c.info = (t.zap ? "◉ " : "● ") + t.title + "   ·   " + dayPrefixAlways(t.begin) + hm.format(new Date(t.begin * 1000))
                                + " – " + hm.format(new Date(t.end * 1000)) + (t.zap ? "   ·   oglądanie" : t.running() ? "   ·   nagrywa teraz" : "");
                        timRows.add(c);
                    }
                }
                markTimers();
                if (TIM.equals(gid())) {
                    refilter(state == LIST && !search.hasFocus());
                    showBoxEmpty();
                }
            });
        });
    }

    /** Marks guide events that have a timer on the box (red dot: recording, other: watching). */
    private void markTimers() {
        for (Channel c : allChannels) {
            markTimer(c, c.now);
            markTimer(c, c.next);
            for (Channel.Epg e : c.events) markTimer(c, e);
        }
        if (state == EPG) {
            epg.invalidate();
            // The panel above the grid shows the timer line too, so I refresh it for the selected programme.
            if (epg.selected() != null && epg.row() >= 0 && epg.row() < channels.size()) epgHost.onSelected(epg.row(), epg.selected());
        }
    }

    private void markTimer(Channel c, Channel.Epg e) {
        if (e == null) return;
        E2Source.Timer t = timerFor(c, e);
        e.timer = t == null ? 0 : t.zap ? 2 : 1;
    }

    private E2Source.Timer timerFor(Channel c, Channel.Epg e) {
        if (c == null || e == null) return null;
        String k = srefKey(c.sref);
        for (E2Source.Timer t : timers) {
            if (!srefKey(t.sref).equals(k)) continue;
            if ((e.id != 0 && t.eit == e.id) || t.eventBegin == e.begin) return t;
        }
        return null;
    }

    /** Timers refresh every 5 min (I look every 30 s). */
    private final Runnable timerTick = new Runnable() {
        @Override public void run() {
            if (!(client instanceof E2Source)) return;
            if (++timerTicks % 10 == 0) reloadTimers();
            h.postDelayed(this, 30_000);
        }
    };

    /** A long OK on a programme: switch, info, and record (or undo what the box has planned). */
    private void epgMenu(int row, Channel c, Channel.Epg e) {
        final E2Source.Timer t = timerFor(c, e);
        long now = System.currentTimeMillis() / 1000;
        boolean running = e.begin <= now && now < e.end();
        boolean future = e.begin > now;
        List<String> items = new ArrayList<>();
        items.add("Przełącz");
        items.add("Info");
        String rec = t != null ? (t.zap ? "Usuń zaplanowane oglądanie" : t.running() ? "Zatrzymaj nagrywanie" : "Usuń zaplanowane nagranie")
                : running || future ? "Nagrywaj" : null;   // a past programme can't be recorded
        if (rec != null) items.add(rec);
        items.add("Anuluj");
        String head = e.title + "\n" + c.name + "  ·  " + dayPrefixAlways(e.begin) + span(e);
        new android.app.AlertDialog.Builder(this).setTitle(head)
                .setItems(items.toArray(new String[0]), (d, w) -> {
                    String it = items.get(w);
                    if (it.equals("Przełącz")) { if (row >= 0) onPickChannel(row); }
                    else if (it.equals("Info")) epgInfo(c, e);
                    else if (it.equals("Nagrywaj")) recordMenu(c, e, running);
                    else if (t != null && it.equals(rec)) deleteTimer(t);
                })
                .show();
    }

    /** The full description window from the guide. */
    private void epgInfo(Channel c, Channel.Epg e) {
        Channel.Epg nx = null;
        if (e != null) {
            int i = c.events.indexOf(e);
            if (i >= 0 && i + 1 < c.events.size()) nx = c.events.get(i + 1);
        }
        showInfo(c, e, nx, false, EPG);
    }

    /** Second step of "Nagrywaj": what exactly the box records (now one programme, with the box's own margins). */
    private void recordMenu(Channel c, Channel.Epg e, boolean running) {
        String head = e.title + "\n" + c.name + "  ·  " + dayPrefixAlways(e.begin) + span(e);
        new android.app.AlertDialog.Builder(this).setTitle(head)
                .setItems(new String[]{running ? "Nagraj do końca audycji" : "Nagraj tę audycję", "Anuluj"},
                        (d, w) -> { if (w == 0) addTimer(c, e, false); })
                .show();
    }

    /** ⏺ or a long OK on the programme on now: record it (or offer to stop a recording already running). */
    private void recordEvent(Channel c, Channel.Epg e) {
        if (timerFor(c, e) != null) { epgMenu(channels.indexOf(c), c, e); return; }
        addTimer(c, e, false);
    }

    private void timerDialog(E2Source.Timer t) {
        String head = t.title + "\n" + t.channel + "  ·  " + dayPrefixAlways(t.begin) + hm.format(new Date(t.begin * 1000))
                + " – " + hm.format(new Date(t.end * 1000));
        String undo = t.zap ? "Usuń zaplanowane oglądanie" : t.running() ? "Zatrzymaj nagrywanie" : "Usuń zaplanowane nagranie";
        new android.app.AlertDialog.Builder(this).setTitle(head)
                .setItems(new String[]{undo, "Anuluj"}, (d, w) -> { if (w == 0) deleteTimer(t); })
                .show();
    }

    /** Held OK on a recording: play it or delete it from the box's disk (asked twice; the box may keep it in its trash). */
    private void recMenu(Channel c) {
        Channel.Epg e = c.now;
        String head = e.title + "\n" + c.name + "  ·  " + dayPrefixAlways(e.begin) + hm.format(new Date(e.begin * 1000));
        new android.app.AlertDialog.Builder(this).setTitle(head)
                .setItems(new String[]{"Odtwórz", "Usuń nagranie", "Anuluj"}, (d, w) -> {
                    if (w == 0) { int i = channels.indexOf(c); if (i >= 0) onPick(i); }
                    else if (w == 1) {
                        android.app.AlertDialog q = new android.app.AlertDialog.Builder(this)
                                .setTitle("Usunąć nagranie?")
                                .setMessage("„" + e.title + "” zostanie usunięte z dysku dekodera (gdy dekoder ma włączony kosz, trafi najpierw do kosza).")
                                .setPositiveButton("Usuń", (d2, w2) -> deleteRecording(c))
                                .setNegativeButton("Anuluj", null)
                                .show();
                        android.widget.Button no = q.getButton(android.app.AlertDialog.BUTTON_NEGATIVE);
                        if (no != null) no.requestFocus();   // a stray OK must not delete
                    }
                })
                .show();
    }

    private void deleteRecording(Channel c) {
        if (!(client instanceof E2Source)) return;
        final E2Source cl = (E2Source) client;
        if (recPlaying != null && c.file.equals(recPlaying.file)) stopStream();
        io.execute(() -> {
            String err = null;
            try { cl.deleteRecording(c.file); } catch (Throwable x) { err = x.getMessage(); KamLog.e("rec", "recording delete failed", x); }
            final String er = err;
            h.post(() -> {
                if (er != null) { showMsg("Dekoder nie usunął nagrania: " + er, 8000); return; }
                int at = channels.indexOf(c);
                recRows.remove(c);
                recDeleted.add(c.file);
                if (REC.equals(gid())) {
                    refilter(false);
                    if (!channels.isEmpty() && state == LIST) focusRow(Math.max(0, Math.min(at, channels.size() - 1)));
                    showBoxEmpty();
                }
                showMsg("Usunięto nagranie: " + c.now.title, 4000);
            });
        });
    }

    private void addTimer(Channel c, Channel.Epg e, boolean zap) {
        if (!(client instanceof E2Source)) return;
        final E2Source cl = (E2Source) client;
        if (zap) { addTimerNow(cl, c, e, true); return; }
        // A recording needs a disk on the box: Enigma would take the timer anyway and fail only at the start.
        io.execute(() -> {
            E2Source.Storage s = cl.storage();
            h.post(() -> {
                if (client != cl) return;
                if (s.error != null) { showMsg(s.error, 10000); return; }
                if (s.low != null) {
                    new android.app.AlertDialog.Builder(this).setTitle("Mało miejsca na dysku dekodera")
                            .setMessage("Zostało " + s.low + ". Nagranie może się nie zmieścić.")
                            .setPositiveButton("Nagraj mimo to", (d, w) -> addTimerNow(cl, c, e, false))
                            .setNegativeButton("Anuluj", null)
                            .show();
                    return;
                }
                addTimerNow(cl, c, e, false);
            });
        });
    }

    private void addTimerNow(E2Source cl, Channel c, Channel.Epg e, boolean zap) {
        long now = System.currentTimeMillis() / 1000;
        io.execute(() -> {
            String err = null;
            try { cl.addTimer(c, e, zap); } catch (Throwable x) { err = x.getMessage(); KamLog.e("rec", "timer add failed", x); }
            final String er = err;
            h.post(() -> {
                if (er != null) { showMsg("Dekoder nie przyjął: " + er, 8000); return; }
                // I note the timer right away, so the menu opened again a second later already knows it
                // (the box's list comes back a moment later and replaces this one).
                E2Source.Timer t = new E2Source.Timer();
                t.sref = c.sref; t.channel = c.name; t.title = e.title; t.desc = e.desc;
                t.begin = e.begin; t.end = e.end(); t.eventBegin = e.begin; t.eit = e.id;
                t.zap = zap; t.state = e.begin <= now ? 1 : 0;
                timers.add(t);
                markTimers();
                showMsg(zap ? "Zaplanowane oglądanie: " + e.title + " – dekoder przełączy się o " + hm.format(new Date(e.begin * 1000))
                        : e.begin <= now ? "Dekoder zaczyna nagrywać: " + e.title
                        : "Nagranie zaplanowane na dekoderze: " + e.title + ", " + dayPrefixAlways(e.begin) + span(e), 5000);
                reloadTimers();
                if (!zap && e.begin <= now) checkRecordingStarted(cl, c, e, now, 0);
            });
        });
    }

    /**
     * A recording of what is on now: did the box really start writing? Without a disk it says "running" for
     * a few seconds and gives up. I look after 10 s and then every 10 s, at most a minute.
     */
    private void checkRecordingStarted(E2Source cl, Channel c, Channel.Epg e, long addedAt, int tries) {
        h.postDelayed(() -> {
            if (client != cl) return;
            io.execute(() -> {
                int r = cl.recordingStarted(c, e.begin, addedAt);
                h.post(() -> {
                    if (client != cl) return;
                    if (r == 0 && tries < 5) { checkRecordingStarted(cl, c, e, addedAt, tries + 1); return; }
                    if (r == -1) showMsg("Dekoder nie nagrywa „" + e.title + "” – sprawdź dysk.", 10000);
                    reloadTimers();
                });
            });
        }, 10_000);
    }

    private void deleteTimer(E2Source.Timer t) {
        if (!(client instanceof E2Source)) return;
        final E2Source cl = (E2Source) client;
        io.execute(() -> {
            String err = null;
            try { cl.deleteTimer(t); } catch (Throwable x) { err = x.getMessage(); KamLog.e("rec", "timer delete failed", x); }
            final String er = err;
            h.post(() -> {
                if (er != null) { showMsg("Dekoder nie przyjął: " + er, 8000); return; }
                timers.remove(t);
                markTimers();
                showMsg(t.zap ? "Usunięto zaplanowane oglądanie" : t.running() ? "Nagrywanie zatrzymane (nagrana część zostaje na dysku)"
                        : "Usunięto zaplanowane nagranie", 4000);
                reloadTimers();
                if (t.running()) recLoaded = false;
            });
        });
    }

    // ---------------------------------------------------------------- timeshift (Enigma2)

    /** Timeshift is on and this channel can have it: an ordinary channel of the box (no link, no recording). */
    private boolean tsAllowed(int idx) {
        return Timeshift.enabled(this) && client instanceof E2Source && profile != null && !profile.transcode
                && idx >= 0 && idx < channels.size() && channels.get(idx).file == null
                && channels.get(idx).url == null && channels.get(idx).timer == null;
    }

    /** A few seconds on a channel: the box starts recording it to its timeshift folder. */
    private final Runnable tsKeep = this::keepTs;

    private final Runnable tsStart = () -> {
        final int idx = current;
        if (!tsAllowed(idx) || tsRec != null || tsStarting || state == MENU) return;
        final E2Source e2 = (E2Source) client;
        final Channel c = channels.get(idx);
        final int want = ++tsWant;
        final String dev = Timeshift.device(this);
        tsStarting = true;
        tsIo.execute(() -> {
            E2Source.TsRec r = null;
            String why = null;
            try {
                E2Source.TsConfig s = e2.tsConfig();
                if (s.error != null) why = "Timeshift niedostępny: " + s.error;
                else {
                    r = e2.startTimeshift(c, dev, () -> want == tsWant);
                    if (r == null) why = "Timeshift niedostępny – dekoder nie nagrywa tego kanału";
                }
            } catch (Exception e) {
                why = "Timeshift niedostępny: " + e.getMessage();
                KamLog.e("ts", "timeshift start failed", e);
            }
            final E2Source.TsRec got = r;
            final String w = why;
            h.post(() -> {
                if (want == tsWant) tsStarting = false;
                if (got == null) {
                    if (want == tsWant) { tsFail = w; KamLog.i("ts", "no timeshift: " + w); }
                    return;
                }
                if (want != tsWant || current != idx) { stopTsQuiet(e2, got); return; }
                tsRec = got;
                tsIdx = idx;
                KamLog.i("ts", "the box records \"" + c.name + "\" for timeshift");
                h.removeCallbacks(tsKeep);
                h.postDelayed(tsKeep, TS_KEEP_MS);
            });
        });
    };

    /** Every 10 minutes the box gets 15 more: a timer nobody extends (app gone) ends by itself. */
    private static final long TS_KEEP_MS = 10 * 60_000L;

    private void keepTs() {
        final E2Source.TsRec r = tsRec;
        if (r == null || !(client instanceof E2Source)) return;
        final E2Source e2 = (E2Source) client;
        tsIo.execute(() -> {
            boolean ok = e2.extendTimeshift(r);
            if (ok) KamLog.i("ts", "timeshift extended");
            // a failed try comes again in a minute: the timer still has 5 minutes left by then
            h.post(() -> { if (tsRec == r) h.postDelayed(tsKeep, ok ? TS_KEEP_MS : 60_000L); });
        });
    }

    /** Ends timeshift of the channel on screen: the box stops recording and removes the file. */
    private void stopTs() {
        tsWant++;
        tsStarting = false;
        h.removeCallbacks(tsStart);
        h.removeCallbacks(tsKeep);
        h.removeCallbacks(tsSeekRun);
        tsPendingMs = -1;
        tsPausePending = false;
        tsPlay = false;
        if (recUi != null && recUi.timeshift()) recUi.stop();
        E2Source.TsRec r = tsRec;
        tsRec = null;
        tsIdx = -1;
        if (r != null && client instanceof E2Source) stopTsQuiet((E2Source) client, r);
    }

    private void stopTsQuiet(E2Source e2, E2Source.TsRec r) {
        KamLog.i("ts", "timeshift recording stopped");
        tsStopping = tsIo.submit(() -> e2.stopTimeshift(r));
        // the file goes a while later, when the box has closed it and the next channel plays
        h.postDelayed(() -> tsIo.execute(() -> { e2.removeTimeshiftFile(r); KamLog.i("ts", "timeshift file removed"); }), 8000);
    }

    private final RecUi.Ts tsHost = new RecUi.Ts() {
        @Override public long total() {
            E2Source.TsRec r = tsRec;
            return r == null ? 0 : SystemClock.elapsedRealtime() - r.startedMs;
        }

        @Override public long pos() {
            if (tsPendingMs >= 0) return tsPendingMs;
            if (!tsPlay || player == null) return total();
            return Math.min(total(), tsBaseMs + Math.max(0, player.getCurrentPosition()));
        }

        @Override public void seek(long ms) {
            if (tsRec == null) return;
            tsPendingMs = Math.max(0, Math.min(total(), ms));
            h.removeCallbacks(tsSeekRun);
            h.postDelayed(tsSeekRun, 700);   // several presses of ◀ make one jump
        }

        @Override public boolean paused() {
            return tsPlay ? player != null && !player.getPlayWhenReady() : tsPausePending;
        }

        @Override public void pause(boolean on) {
            if (tsPlay) {
                if (player != null) player.setPlayWhenReady(!on);
                return;
            }
            if (!on || tsRec == null) return;
            // Live: the picture stops here; from now on it comes from the box's recording.
            tsPausePending = true;
            tsPlayFile(Math.max(0, total() - 1500), false);
        }
    };

    private final Runnable tsSeekRun = () -> {
        if (tsRec == null || tsPendingMs < 0) return;
        long target = tsPendingMs;
        boolean play = !(tsPlay && player != null && !player.getPlayWhenReady());   // paused stays paused
        if (target >= tsHost.total() - 6000) {
            if (play) {
                if (tsPlay) goLive();
                tsPendingMs = -1;
                return;
            }
            target = Math.max(0, tsHost.total() - 3000);
        }
        tsPlayFile(target, play);
    };

    /** Plays the box's recording from this point (ms from its start); the file keeps growing while I watch. */
    private void tsPlayFile(long target, boolean play) {
        final E2Source.TsRec r = tsRec;
        if (r == null || !(client instanceof E2Source) || player == null) return;
        final E2Source e2 = (E2Source) client;
        final int token = ++tuneToken;
        h.removeCallbacks(tuneRunnable);
        tsPendingMs = target;
        io.execute(() -> {
            long size = e2.fileSize(r.file);
            String url = null;
            try { url = e2.fileUrl(r.file); } catch (IOException ignored) { }
            final String u = url;
            h.post(() -> {
                if (token != tuneToken || r != tsRec || player == null) return;
                long total = tsHost.total();
                if (u == null || size <= 0 || total <= 0) {
                    tsPendingMs = -1;
                    tsPausePending = false;
                    showMsg("Timeshift: dekoder nie odpowiada", 3000);
                    return;
                }
                // The box writes at a steady rate: the time I want is about this far into the file.
                double rate = size / (double) total;   // bytes per ms
                long off = (long) (target * rate);
                long maxOff = Math.max(0, size - (long) (3000 * rate));
                off = Math.max(0, Math.min(off, maxOff));
                off -= off % 188;                         // whole MPEG-TS packets
                tsBaseMs = (long) (off / rate);
                tsPendingMs = -1;
                tsPausePending = false;
                tsPlay = true;
                streamUrl = u;
                bytesIn = 0;
                DefaultHttpDataSource.Factory ds = new DefaultHttpDataSource.Factory()
                        .setUserAgent("KamTV/" + BuildConfig.VERSION_NAME)
                        .setConnectTimeoutMs(6000)
                        .setReadTimeoutMs(10000)
                        .setTransferListener(byteCounter);
                Map<String, String> hd = e2.fileHeaders();
                if (!hd.isEmpty()) ds.setDefaultRequestProperties(hd);
                int tsFlags = DefaultTsPayloadReaderFactory.FLAG_ALLOW_NON_IDR_KEYFRAMES | DefaultTsPayloadReaderFactory.FLAG_DETECT_ACCESS_UNITS;
                MediaSource src = new ProgressiveMediaSource.Factory(TsData.factory(ds, off, () -> tsRec == r), Teletext.extractors(tsFlags))
                        .createMediaSource(MediaItem.fromUri(u));
                KamLog.i("ts", "timeshift from " + RecUi.time(tsBaseMs) + " of " + RecUi.time(total) + (play ? "" : " (paused)"));
                player.stop();
                if (play) coverVideo(true);
                applyTrackPrefs();
                player.setMediaSource(src);
                player.prepare();
                player.setPlayWhenReady(play);
            });
        });
    }

    /** From the recording back to the live picture (the box keeps recording). */
    private void goLive() {
        h.removeCallbacks(tsSeekRun);
        tsPendingMs = -1;
        tsPausePending = false;
        if (!tsPlay) return;
        tsPlay = false;
        KamLog.i("ts", "back to live");
        if (current >= 0) doTune(current, ++tuneToken);
    }

    /** The timeshift bar for the channel on screen; false when the box does not record it (yet). */
    private boolean showTsBar(boolean onBar) {
        int i = current;
        if (tsRec == null || tsIdx != i || i < 0) return false;
        Channel c = channels.get(i);
        h.removeCallbacks(hideInfobar);
        hideInfobar.run();
        recUi.startTs(c.now != null ? c.now.title : c.name, c.num + "  " + c.name + "   ·   timeshift", tsHost, onBar);
        return true;
    }

    private String tsStatus() {
        if (tsFail != null) return tsFail;
        return "Timeshift: dekoder zaczyna nagrywać ten kanał – za chwilę";
    }

    /** Remote keys of timeshift while a channel plays. False: the usual meaning of the key. */
    private boolean tsKeys(KeyEvent e) {
        if (!tsAllowed(current)) return false;   // timeshift off (or not here): ◀ ▶ change channels as always
        int k = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        boolean first = down && e.getRepeatCount() == 0;
        boolean lr = k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT;
        boolean media = k == KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE || k == KeyEvent.KEYCODE_MEDIA_PLAY || k == KeyEvent.KEYCODE_MEDIA_PAUSE
                || k == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD || k == KeyEvent.KEYCODE_MEDIA_REWIND;
        if (recUi.timeshift() && recUi.visible()) {
            // the controls are on screen: they take the keys (OK = the button in focus, Back hides them)
            if (lr || media || isOk(k) || k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN)
                return recUi.key(e);
            return false;
        }
        if (k == KeyEvent.KEYCODE_BACK && tsPlay) {
            if (first) { goLive(); showMsg("Na żywo", 1500); }
            return true;
        }
        if (!lr && !media) return false;
        if (tsRec == null || tsIdx != current) {
            if (first) showMsg(tsStatus(), 3000);
            return true;
        }
        if (!down) return true;
        if (!tsPlay && (k == KeyEvent.KEYCODE_DPAD_RIGHT || k == KeyEvent.KEYCODE_MEDIA_FAST_FORWARD)) {
            if (first) { showTsBar(true); }   // already live: only the bar
            return true;
        }
        showTsBar(!media);
        return recUi.key(e);
    }

    /** Back from a recording to the list of recordings. */
    private void recExit() {
        if (recPlaying == null) return;
        Channel was = recPlaying;
        stopStream();
        showList(false);
        int i = channels.indexOf(was);
        if (i >= 0) focusRow(i);
    }

    private static final int[] ZOOMS = {androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FIT,
            androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_ZOOM, androidx.media3.ui.AspectRatioFrameLayout.RESIZE_MODE_FILL};
    private static final String[] ZOOM_NAMES = {"Obraz: cały", "Obraz: powiększony", "Obraz: rozciągnięty"};

    private void nextZoom() {
        setZoom((recZoom + 1) % ZOOMS.length);
        showMsg(ZOOM_NAMES[recZoom], 2000);
    }

    private void setZoom(int z) {
        recZoom = z;
        playerView.setResizeMode(ZOOMS[z]);
    }

    private static String relTime(long s) {
        long m = s / 60;
        if (m < 60) return m + " min";
        return m / 60 + " h " + (m % 60 > 0 ? m % 60 + " min" : "");
    }

    private void onPickChannel(int pos) {
        showWatch();
        if (pos == current && player != null && player.getPlaybackState() != Player.STATE_IDLE) showInfobar(pos);
        else tune(pos, 0);
    }

    // ---------------------------------------------------------------- EPG texts

    private final Runnable epgTick = new Runnable() {
        @Override public void run() {
            refreshEpg();
        }
    };

    private void refreshEpg() {
        h.removeCallbacks(epgTick);
        if (profile == null) return;
        final Profile p = profile;
        final Source cl = client;
        io.execute(() -> {
            Map<String, Channel.Epg> now = new java.util.HashMap<>(), next = new java.util.HashMap<>();
            final List<Channel> every = new ArrayList<>(allChannels);
            try { cl.nowNext(every, now, next); } catch (Throwable ignored) { }
            h.post(() -> {
                if (profile != p) return;
                for (Channel c : every) {
                    c.now = now.get(c.sref);
                    c.next = next.get(c.sref);
                    if (!timers.isEmpty()) { markTimer(c, c.now); markTimer(c, c.next); }
                }
                adapter.notifyItemRangeChanged(0, channels.size(), ChannelAdapter.EPG);
                if (state == LIST) showDetails(focused);
                if (infobar.getVisibility() == View.VISIBLE) fillInfobar(pending >= 0 ? pending : current);
                h.postDelayed(epgTick, 60_000);
            });
        });
    }

    private String span(Channel.Epg e) {
        return hm.format(new Date(e.begin * 1000)) + " – " + hm.format(new Date(e.end() * 1000));
    }

    private void showDetails(int pos) {
        if (pos < 0 || pos >= channels.size()) return;
        Channel c = channels.get(pos);
        long now = System.currentTimeMillis() / 1000;
        if (c.file != null || c.timer != null) {   // a recording or a timer of the box
            Channel.Epg e = c.now;
            dChannel.setText(c.name);
            dTitle.setText(e.title);
            if (c.file != null) {
                dTime.setText(dayPrefixAlways(e.begin) + hm.format(new Date(e.begin * 1000))
                        + (e.duration > 0 ? "   ·   " + Math.max(1, e.duration / 60) + " min" : ""));
                dProg.setVisibility(View.INVISIBLE);
                dNext.setText(touchUi ? "Dotknij: odtwórz   ·   przytrzymaj: usuń" : "OK odtwórz   ·   przytrzymaj OK: usuń");
            } else {
                E2Source.Timer t = c.timer;
                dTime.setText(dayPrefixAlways(t.begin) + hm.format(new Date(t.begin * 1000)) + " – " + hm.format(new Date(t.end * 1000))
                        + "   ·   " + (t.zap ? "oglądanie" : t.running() ? "● nagrywa teraz" : "nagranie"));
                dProg.setProgress(e.progress(now));
                dProg.setVisibility(t.running() ? View.VISIBLE : View.INVISIBLE);
                dNext.setText(touchUi ? "Dotknij: anuluj" : "OK anuluj");
            }
            dDesc.setText(e.desc);
            return;
        }
        dChannel.setText(c.num + "  " + c.name);
        if (c.now != null) {
            dTitle.setText(c.now.title);
            dTime.setText(span(c.now) + "   ·   jeszcze " + Math.max(0, (c.now.end() - now) / 60) + " min");
            dProg.setProgress(c.now.progress(now));
            dProg.setVisibility(View.VISIBLE);
            dDesc.setText(c.now.desc);
        } else {
            dTitle.setText(c.name);
            dTime.setText("Brak informacji o programie");
            dProg.setVisibility(View.INVISIBLE);
            dDesc.setText("");
        }
        dNext.setText(c.next != null ? "Następnie  " + hm.format(new Date(c.next.begin * 1000)) + "  " + c.next.title : "");
    }

    // ---------------------------------------------------------------- infobar, info, tracks

    private final Runnable hideInfobar = () -> {
        infobar.setVisibility(View.GONE);
        clockChip.setVisibility(View.GONE);
    };

    private void showInfobar(int index) {
        if (index < 0 || index >= channels.size()) return;
        if (channels.get(index).file != null) {   // a recording has its own controls instead of the infobar
            if (state == WATCH) recUi.show();
            return;
        }
        fillInfobar(index);
        updateTags();
        if (state == WATCH) {
            infobar.setVisibility(View.VISIBLE);
            clockChip.setVisibility(View.VISIBLE);
            h.removeCallbacks(hideInfobar);
            h.postDelayed(hideInfobar, 5000);
        }
    }

    private void fillInfobar(int index) {
        if (index < 0 || index >= channels.size()) return;
        Channel c = channels.get(index);
        long now = System.currentTimeMillis() / 1000;
        // With a picon the logo says which channel it is: only the small number stays (for number zapping).
        picons.load(ibPicon, client.piconUrl(c), client.auth(), dp(68), has -> {
            ibName.setText(has ? String.valueOf(c.num) : c.num + "  " + c.name);
            ibName.setTextSize(has ? 16 : 29);
        });
        if (c.now != null) {
            ibTitle.setText(c.now.title);
            ibTime.setText(span(c.now) + "   +" + Math.max(0, (c.now.end() - now) / 60) + " min");
            ibProg.setProgress(c.now.progress(now));
            ibProg.setVisibility(View.VISIBLE);
        } else {
            ibTitle.setText("Brak informacji o programie");
            ibTime.setText("");
            ibProg.setVisibility(View.INVISIBLE);
        }
        if (c.next != null) {
            ibNext.setText(c.next.title);
            ibNextTime.setText(span(c.next) + "   " + c.next.duration / 60 + " min");
        } else {
            ibNext.setText("");
            ibNextTime.setText("");
        }
    }

    private void updateTags() {
        if (player == null) return;
        VideoSize vs = player.getVideoSize();
        if (vs.width > 0) {
            tagRes.setText((vs.height >= 2000 ? "UHD  " : vs.height >= 720 ? "HD  " : "SD  ") + vs.width + "×" + vs.height);
            tagRes.setVisibility(View.VISIBLE);
        } else tagRes.setVisibility(View.GONE);
        Format a = selectedFormat(C.TRACK_TYPE_AUDIO), t = selectedFormat(C.TRACK_TYPE_TEXT);
        if (a != null) {
            tagAudio.setText("AUDIO: " + langName(a.language).toUpperCase(pl) + " " + codecName(a));
            tagAudio.setVisibility(View.VISIBLE);
        } else tagAudio.setVisibility(View.GONE);
        tagSubs.setText(t != null ? "NAPISY: " + langName(t.language).toUpperCase(pl) : "NAPISY: WYŁ.");
        tagSubs.setVisibility(View.VISIBLE);
    }

    private Format selectedFormat(int type) {
        if (player == null) return null;
        for (Tracks.Group g : player.getCurrentTracks().getGroups()) {
            if (g.getType() != type) continue;
            for (int i = 0; i < g.length; i++) if (g.isTrackSelected(i)) return g.getTrackFormat(i);
        }
        return null;
    }

    private void showInfo() {
        int idx = pending >= 0 ? pending : current;
        if (idx < 0) return;
        Channel c = channels.get(idx);
        showInfo(c, c.now, c.next, true, WATCH);
    }

    private void showInfo(Channel c, Channel.Epg ev, Channel.Epg nx, boolean withTech, int returnTo) {
        infoReturn = returnTo;
        long now = System.currentTimeMillis() / 1000;
        h.removeCallbacks(hideInfobar);
        infobar.setVisibility(View.GONE);
        picons.load(inPicon, client.piconUrl(c), client.auth(), dp(41));
        if (ev != null) {
            inChannel.setText(c.num + "  " + c.name + "  ·  " + dayPrefix(ev.begin) + span(ev));
            inTitle.setText(ev.title);
            inProg.setProgress(ev.progress(now));
            inProg.setVisibility(ev.begin <= now && now < ev.end() ? View.VISIBLE : View.GONE);
            inDesc.setText(ev.desc.isEmpty() ? "Brak opisu." : ev.desc);
        } else {
            inChannel.setText(c.num + "  " + c.name);
            inTitle.setText("Brak informacji o programie");
            inProg.setVisibility(View.GONE);
            inDesc.setText("");
        }
        inNext.setText(nx != null ? "Następnie:  " + span(nx) + "  " + nx.title : "");
        // Audio and subtitles belong to what is playing, so the hint only offers them while watching.
        if (!touchUi) ((TextView) findViewById(R.id.infoHint)).setText(withTech
                ? "OK / WSTECZ zamknij   ·   przytrzymaj OK: audio i napisy" : "OK / WSTECZ zamknij   ·   ▲ ▼ przewiń opis");
        if (!withTech) {
            inTech.setText("");
            infoTop(false);
            infoPanel.scrollTo(0, 0);
            infoPanel.setVisibility(View.VISIBLE);
            clockChip.setVisibility(View.GONE);
            state = INFO;
            return;
        }
        String tech = videoTech() + "   ·   " + profile.typeName() + "   ·   " + profile.modeName();
        inTech.setText(tech);
        infoTop(true);
        infoPanel.scrollTo(0, 0);
        infoPanel.setVisibility(View.VISIBLE);
        clockChip.setVisibility(View.VISIBLE);
        state = INFO;
    }

    /** Codec, size and the decoder that draws the picture: handy when someone reports a problem with a channel. */
    private String videoTech() {
        Format v = selectedFormat(C.TRACK_TYPE_VIDEO);
        if (v == null) return "";
        return codecName(v.sampleMimeType) + "  " + v.width + "×" + v.height
                + (videoDecoder == null ? "" : "   ·   dekoder " + (FfVideo.isSoftware(videoDecoder) ? "programowy" : "sprzętowy"));
    }

    // The clock sits over the top of the info panel; with the clock on I start the text below it, so a long title isn't covered.
    private void infoTop(boolean clock) {
        View in = infoPanel.getChildAt(0);
        int top = clock ? dp(72) : dp(22);
        if (in.getPaddingTop() != top) in.setPadding(in.getPaddingLeft(), top, in.getPaddingRight(), in.getPaddingBottom());
    }

    private void hideInfo() {
        infoPanel.setVisibility(View.GONE);
        clockChip.setVisibility(View.GONE);
        state = infoReturn == EPG || infoReturn == LIST ? infoReturn : WATCH;
    }

    private void showTracks() {
        if (current < 0 && pending < 0) return;
        h.removeCallbacks(hideInfobar);
        infobar.setVisibility(View.GONE);
        clockChip.setVisibility(View.GONE);
        infoPanel.setVisibility(View.GONE);
        state = TRACKS;
        trackPanel.setVisibility(View.VISIBLE);
        buildTrackMenu(-1);
    }

    private void hideTracks() {
        trackPanel.setVisibility(View.GONE);
        state = WATCH;
    }

    private int trackFocusIndex() {
        View f = trackList.findFocus();
        return f == null ? -1 : trackList.indexOfChild(f);
    }

    private void buildTrackMenu(int focusIndex) {
        trackList.removeAllViews();
        View firstSelected = null;
        addTrackHeader("ŚCIEŻKA AUDIO");
        boolean any = false;
        for (Tracks.Group g : player.getCurrentTracks().getGroups()) {
            if (g.getType() != C.TRACK_TYPE_AUDIO) continue;
            for (int i = 0; i < g.length; i++) {
                any = true;
                Format f = g.getTrackFormat(i);
                boolean sel = g.isTrackSelected(i);
                String ch = f.channelCount == 6 ? "  ·  5.1" : f.channelCount == 2 ? "  ·  stereo" : "";
                String label = (sel ? "●  " : "○  ") + langName(f.language) + "  ·  " + codecName(f) + ch + ((f.roleFlags & C.ROLE_FLAG_DESCRIBES_VIDEO) != 0 ? "  ·  audiodeskrypcja" : "")
                        + (g.isTrackSupported(i) ? "" : "  (brak dekodera)");
                final int idx = i;
                View item = addTrackItem(label, v -> {
                    player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                            .setOverrideForType(new TrackSelectionOverride(g.getMediaTrackGroup(), idx)).build());
                });
                if (sel && firstSelected == null) firstSelected = item;
            }
        }
        if (!any) addTrackNote("Brak ścieżek audio (jeszcze się ładuje?)");

        addTrackHeader("NAPISY");
        boolean textSel = selectedFormat(C.TRACK_TYPE_TEXT) != null;
        View off = addTrackItem((textSel ? "○  " : "●  ") + "Wyłączone", v ->
                player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true).build()));
        if (firstSelected == null) firstSelected = off;
        boolean anyText = false;
        for (Tracks.Group g : player.getCurrentTracks().getGroups()) {
            if (g.getType() != C.TRACK_TYPE_TEXT) continue;
            for (int i = 0; i < g.length; i++) {
                anyText = true;
                Format f = g.getTrackFormat(i);
                boolean sel = g.isTrackSelected(i);
                final int idx = i;
                String kind = Teletext.MIME.equals(f.codecs) && f.label != null ? f.label : codecName(f);
                if ((f.roleFlags & C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND) != 0) kind += "  ·  dla niesłyszących";
                addTrackItem((sel ? "●  " : "○  ") + langName(f.language) + "  ·  " + kind, v ->
                        player.setTrackSelectionParameters(player.getTrackSelectionParameters().buildUpon()
                                .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false)
                                .setOverrideForType(new TrackSelectionOverride(g.getMediaTrackGroup(), idx)).build()));
            }
        }
        if (!anyText) addTrackNote("Ten kanał nie nadaje napisów");

        addTrackHeader("DOMYŚLNE DLA „" + profile.name.toUpperCase(pl) + "”");
        addTrackNote("Audio: " + (profile.prefAudio.isEmpty() ? "jak w streamie" : langName(profile.prefAudio))
                + "   ·   napisy: " + (profile.prefText.isEmpty() ? "wyłączone" : langName(profile.prefText)
                + ((profile.prefTextRole & C.ROLE_FLAG_DESCRIBES_MUSIC_AND_SOUND) != 0 ? " (dla niesłyszących, np. 199)" : "")));
        addTrackItem("Zapamiętaj obecny wybór jako domyślny", v -> savePrefsFromCurrent());

        View target = focusIndex >= 0 && focusIndex < trackList.getChildCount() ? trackList.getChildAt(focusIndex) : null;
        if (target == null || !target.isFocusable()) target = firstSelected;
        if (target != null) target.requestFocus();
    }

    private void savePrefsFromCurrent() {
        Format a = selectedFormat(C.TRACK_TYPE_AUDIO), t = selectedFormat(C.TRACK_TYPE_TEXT);
        profile.prefAudio = a != null && a.language != null ? a.language : "";
        profile.prefText = t != null && t.language != null ? t.language : "";
        profile.prefTextRole = t != null ? t.roleFlags : 0;
        ProfileStore.put(this, profile);
        showMsg("Zapamiętano dla „" + profile.name + "”", 2500);
        buildTrackMenu(trackFocusIndex());
    }

    private void addTrackHeader(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(11);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setLetterSpacing(0.08f);
        t.setTextColor(0xFFA1A1A8);
        t.setPadding(dp(4), trackList.getChildCount() == 0 ? 0 : dp(16), 0, dp(6));
        trackList.addView(t);
    }

    private void addTrackNote(String s) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(12);
        t.setTextColor(0xFF8A8A92);
        t.setPadding(dp(10), dp(4), dp(4), dp(4));
        trackList.addView(t);
    }

    private View addTrackItem(String s, View.OnClickListener click) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(14);
        t.setTextColor(getColorStateList(R.color.row_text));
        t.setBackgroundResource(R.drawable.bg_row);
        t.setFocusable(true);
        t.setClickable(true);
        t.setMinHeight(dp(36));
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setPadding(dp(10), 0, dp(10), 0);
        t.setOnClickListener(click);
        trackList.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return t;
    }

    static String langName(String code) {
        if (code == null || code.isEmpty() || code.equals("und")) return "Nieznany";
        String c = code.toLowerCase(Locale.ROOT);
        switch (c) {
            case "pl": case "pol": return "Polski";
            case "sv": case "swe": return "Szwedzki";
            case "en": case "eng": return "Angielski";
            case "de": case "deu": case "ger": return "Niemiecki";
            case "no": case "nor": case "nb": return "Norweski";
            case "da": case "dan": return "Duński";
            case "fi": case "fin": return "Fiński";
            case "ory": case "org": case "qaa": case "mul": return "Oryginalny";
            case "qad": case "aud": case "nar": return "Audiodeskrypcja";
            default: return code.toUpperCase(Locale.ROOT);
        }
    }

    static String codecName(Format f) {
        String m = f.sampleMimeType;
        if (MimeTypes.APPLICATION_MEDIA3_CUES.equals(m) && f.codecs != null) m = f.codecs;
        return codecName(m);
    }

    static String codecName(String mime) {
        if (mime == null) return "";
        switch (mime) {
            case "audio/mpeg-L2": return "MP2";
            case "audio/mpeg": return "MP3";
            case "audio/ac3": return "AC3";
            case "audio/eac3": return "E-AC3";
            case "audio/mp4a-latm": return "AAC";
            case "application/dvbsubs": return "DVB";
            case Teletext.MIME: return "Telegazeta";
            case "application/x-subrip": return "SRT";
            case "application/vnd.dvb.teletext": return "Telegazeta";
            case "video/avc": return "H.264";
            case "video/hevc": return "HEVC";
            case "video/mpeg2": return "MPEG-2";
            default: return mime.substring(mime.indexOf('/') + 1).toUpperCase(Locale.ROOT);
        }
    }

    // ---------------------------------------------------------------- brake (12 h)

    private final Runnable brakeCheck = new Runnable() {
        @Override public void run() {
            boolean streaming = current >= 0 && player != null && player.getPlaybackState() != Player.STATE_IDLE;
            if (streaming && state != BRAKE && SystemClock.elapsedRealtime() - lastActivity >= BRAKE_AFTER_MS) showBrake();
            h.postDelayed(this, 60_000);
        }
    };

    private final Runnable brakeTick = new Runnable() {
        @Override public void run() {
            if (state != BRAKE) return;
            brakeLeft--;
            if (brakeLeft <= 0) { stopToMenu(); return; }
            brakeCount.setText(String.format(pl, "%d:%02d", brakeLeft / 60, brakeLeft % 60));
            h.postDelayed(this, 1000);
        }
    };

    private void showBrake() {
        stateBeforeBrake = state == LIST || state == EPG ? state : WATCH;
        infoPanel.setVisibility(View.GONE);
        trackPanel.setVisibility(View.GONE);
        state = BRAKE;
        brakeLeft = BRAKE_SECONDS + 1;
        brake.setVisibility(View.VISIBLE);
        findViewById(R.id.brakeContinue).requestFocus();
        h.post(brakeTick);
    }

    private void brakeContinue() {
        lastActivity = SystemClock.elapsedRealtime();
        brake.setVisibility(View.GONE);
        h.removeCallbacks(brakeTick);
        if (stateBeforeBrake == LIST) showList(true);
        else if (stateBeforeBrake == EPG) state = EPG;
        else showWatch();
    }

    // ---------------------------------------------------------------- keys

    private final Runnable longOk = () -> {
        okLong = true;
        okArmed = false;
        swallowOkUp = true;
        if (state == EPG) epgHost.onLongPick(epg.row(), epg.selected());
        else if (state == WATCH) showTracks();
    };

    private static boolean isOk(int k) {
        return k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER || k == KeyEvent.KEYCODE_NUMPAD_ENTER;
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        boolean first = down && e.getRepeatCount() == 0;
        if (down) lastActivity = SystemClock.elapsedRealtime();
        if (first) KamLog.i("key", KeyEvent.keyCodeToString(k) + " in " + new String[]{"MENU", "LIST", "WATCH", "INFO", "TRACKS", "BRAKE", "EPG"}[state]);

        // The key-up that ends a long OK press must not click whatever got focus.
        if (isOk(k) && !down && swallowOkUp) { swallowOkUp = false; return true; }

        // The order button has the focus: OK changes the order, ◀ back to the search, ▼ / Back to the list.
        if (state == LIST && sortBtn != null && sortBtn.hasFocus()) {
            if (k == KeyEvent.KEYCODE_DPAD_LEFT) { if (first) search.requestFocus(); return true; }
            if (k == KeyEvent.KEYCODE_DPAD_DOWN || k == KeyEvent.KEYCODE_BACK) {
                if (first && !channels.isEmpty()) focusRow(focused);
                else if (first && k == KeyEvent.KEYCODE_BACK) stopToMenu();
                return true;
            }
            if (isOk(k)) return super.dispatchKeyEvent(e);
            return true;
        }

        // The search field has the focus: OK opens the keyboard, ◀ ▶ and digits edit, ▼ goes to the results.
        if (state == LIST && search != null && search.hasFocus()) {
            if (k == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (first && !channels.isEmpty()) focusRow(0);
                return true;
            }
            if (k == KeyEvent.KEYCODE_BACK) {
                if (first) {
                    if (!channels.isEmpty()) focusRow(focused);
                    else if (search.length() > 0) {        // nothing found: Back clears the search, the list returns
                        h.removeCallbacks(searchRun);
                        search.setText("");
                        searchQuery = "";
                        refilter(true);
                    } else stopToMenu();
                }
                return true;
            }
            if (k == KeyEvent.KEYCODE_DPAD_UP) return true;
            if (k == KeyEvent.KEYCODE_DPAD_RIGHT && search.getSelectionEnd() >= search.length()) {
                if (first) sortBtn.requestFocus();
                return true;
            }
            return super.dispatchKeyEvent(e);
        }

        if (k >= KeyEvent.KEYCODE_0 && k <= KeyEvent.KEYCODE_9 && state == INFO && infoReturn == WATCH && first) hideInfo();
        if (k >= KeyEvent.KEYCODE_0 && k <= KeyEvent.KEYCODE_9 && (state == WATCH || state == LIST) && recPlaying == null && !special()) {
            if (first) numberKey(k - KeyEvent.KEYCODE_0);
            return true;
        }

        switch (state) {
            case WATCH:
                if (recPlaying != null) {   // a recording: pause, seek, tracks, size; Back to the recordings
                    if (recUi.key(e)) return true;
                    break;
                }
                if (tsKeys(e)) return true;   // timeshift on: ◀ ▶ and pause move in the box's recording
                if (first && k == KeyEvent.KEYCODE_MEDIA_RECORD && client instanceof E2Source) {
                    int i = pending >= 0 ? pending : current;
                    if (i >= 0 && i < channels.size() && channels.get(i).now != null) recordEvent(channels.get(i), channels.get(i).now);
                    return true;
                }
                if (isOk(k)) {
                    if (first) {
                        okArmed = true;
                        okLong = false;
                        h.postDelayed(longOk, LONG_OK_MS);
                    } else if (down && okArmed && (e.getFlags() & KeyEvent.FLAG_LONG_PRESS) != 0) {
                        h.removeCallbacks(longOk);
                        longOk.run();
                    } else if (!down) {
                        h.removeCallbacks(longOk);
                        // in the recording (timeshift) OK brings its controls, like in a recording from the disk
                        if (okArmed && !okLong && !(tsPlay && showTsBar(false))) showInfo();
                        okArmed = false;
                    }
                    return true;
                }
                if (first) switch (k) {
                    case KeyEvent.KEYCODE_BACK:
                        // Infobar on screen: Back only hides it; with the bare picture Back goes to the list.
                        if (infobar.getVisibility() == View.VISIBLE) {
                            h.removeCallbacks(hideInfobar);
                            hideInfobar.run();
                            return true;
                        }
                        showList(true);
                        return true;
                    case KeyEvent.KEYCODE_DPAD_UP:
                        showList(true);
                        return true;
                    case KeyEvent.KEYCODE_DPAD_DOWN:
                    case KeyEvent.KEYCODE_GUIDE:
                        showEpg(pending >= 0 ? pending : current, WATCH);
                        return true;
                    case KeyEvent.KEYCODE_DPAD_LEFT:
                    case KeyEvent.KEYCODE_CHANNEL_DOWN:
                        zapRelative(-1);
                        return true;
                    case KeyEvent.KEYCODE_DPAD_RIGHT:
                    case KeyEvent.KEYCODE_CHANNEL_UP:
                        zapRelative(1);
                        return true;
                    case KeyEvent.KEYCODE_INFO:
                        showInfo();
                        return true;
                    case KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK:
                    case KeyEvent.KEYCODE_CAPTIONS:
                        showTracks();
                        return true;
                }
                if (down && (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT)) return true;
                if (k == KeyEvent.KEYCODE_HOME || k == KeyEvent.KEYCODE_VOLUME_UP || k == KeyEvent.KEYCODE_VOLUME_DOWN
                        || k == KeyEvent.KEYCODE_VOLUME_MUTE) break;
                return true;

            case LIST:
                if (groupPanelOpen) {
                    if (first && (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_DPAD_RIGHT)) { closeGroupPanel(); return true; }
                    if (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT) return true;
                    // ▲ on the first and ▼ on the last group stay put: the focus used to jump out of the panel onto the list behind it
                    if (k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN) {
                        View f = getCurrentFocus();
                        int i = f != null && f.getParent() == groupPanelList ? groupPanelList.indexOfChild(f) : -1;
                        int last = groupPanelList.getChildCount() - 1;
                        if (i < 0) {   // focus already outside the panel: bring it back to the current group
                            View cur = groupPanelList.getChildAt(Math.min(group + 1, last));
                            if (cur != null) cur.requestFocus();
                            return true;
                        }
                        if ((k == KeyEvent.KEYCODE_DPAD_UP && i <= 1) || (k == KeyEvent.KEYCODE_DPAD_DOWN && i >= last)) return true;
                    }
                    break;   // ▲ ▼ move in the panel, OK picks (click)
                }
                // with groups, bouquets or tags: ◀ pages up like ▶ pages down; only a fresh ◀ on the first row opens the groups
                if (sideGroups() && first && k == KeyEvent.KEYCODE_DPAD_LEFT && (focused == 0 || channels.isEmpty())) { openGroupPanel(); return true; }
                if (sideGroups() && down && k == KeyEvent.KEYCODE_DPAD_LEFT && !first && focused == 0) return true;
                if (tabsFocus) {
                    boolean lr = k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT;
                    if (down && lr) {
                        int n = group + (k == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1);
                        if (n >= 0 && n < groups.size()) selectGroup(n);
                        return true;
                    }
                    if (first && (k == KeyEvent.KEYCODE_DPAD_DOWN || k == KeyEvent.KEYCODE_BACK || isOk(k))) {
                        if (isOk(k)) swallowOkUp = true;
                        tabsFocus = false;
                        updateTabs();
                        if (!channels.isEmpty()) focusRow(focused);
                        return true;
                    }
                    if (k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN || k == KeyEvent.KEYCODE_BACK || isOk(k)) return true;
                }
                if (first && k == KeyEvent.KEYCODE_DPAD_UP && focused == 0 && search.getVisibility() == View.VISIBLE) {
                    search.requestFocus();
                    return true;
                }
                if (first && k == KeyEvent.KEYCODE_DPAD_UP && focused == 0 && groups.size() > 1 && !sideGroups()) {
                    tabsFocus = true;
                    updateTabs();
                    return true;
                }
                if (first && k == KeyEvent.KEYCODE_BACK) { stopToMenu(); return true; }
                if (down && k == KeyEvent.KEYCODE_BACK) return true;
                if (first && k == KeyEvent.KEYCODE_GUIDE) { showEpg(focused, LIST); return true; }
                if (first && (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                    page(k == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1);
                    return true;
                }
                if (down && (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                    page(k == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1);
                    return true;
                }
                if (first && (k == KeyEvent.KEYCODE_CHANNEL_UP || k == KeyEvent.KEYCODE_CHANNEL_DOWN)) {
                    page(k == KeyEvent.KEYCODE_CHANNEL_DOWN ? 1 : -1);
                    return true;
                }
                break;

            case EPG:
                if (isOk(k)) {
                    if (first) {
                        okArmed = true;
                        okLong = false;
                        h.postDelayed(longOk, LONG_OK_MS);
                    } else if (down && okArmed && (e.getFlags() & KeyEvent.FLAG_LONG_PRESS) != 0) {
                        h.removeCallbacks(longOk);
                        longOk.run();
                    } else if (!down) {
                        h.removeCallbacks(longOk);
                        if (okArmed && !okLong) epgHost.onPick(epg.row(), epg.selected());
                        okArmed = false;
                    }
                    return true;
                }
                if (first && k == KeyEvent.KEYCODE_MEDIA_RECORD && client instanceof E2Source) {
                    if (epg.selected() != null && epg.row() >= 0) recordEvent(channels.get(epg.row()), epg.selected());
                    return true;
                }
                if (first && (k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_GUIDE)) { closeEpg(); return true; }
                if (down && epg.key(k)) return true;
                if (k == KeyEvent.KEYCODE_HOME || k == KeyEvent.KEYCODE_VOLUME_UP || k == KeyEvent.KEYCODE_VOLUME_DOWN
                        || k == KeyEvent.KEYCODE_VOLUME_MUTE) break;
                return true;

            case INFO:
                if (first && (isOk(k) || k == KeyEvent.KEYCODE_BACK || k == KeyEvent.KEYCODE_INFO)) {
                    hideInfo();
                    return true;
                }
                if (first && k == KeyEvent.KEYCODE_DPAD_DOWN) { infoPanel.smoothScrollBy(0, dp(60)); return true; }
                if (first && k == KeyEvent.KEYCODE_DPAD_UP) { infoPanel.smoothScrollBy(0, -dp(60)); return true; }
                if (first && infoReturn == WATCH && (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT)) {
                    hideInfo();
                    zapRelative(k == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1);
                    return true;
                }
                if (k == KeyEvent.KEYCODE_HOME) break;
                return true;

            case TRACKS:
                if (first && k == KeyEvent.KEYCODE_BACK) { hideTracks(); return true; }
                if (down && k == KeyEvent.KEYCODE_BACK) return true;
                if (k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT) return true;
                break;

            case BRAKE:
                if (first && k == KeyEvent.KEYCODE_BACK) { brakeContinue(); return true; }
                break;

            case MENU:
                if (first && k == KeyEvent.KEYCODE_BACK) { finish(); return true; }
                if (down && (k == KeyEvent.KEYCODE_DPAD_UP || k == KeyEvent.KEYCODE_DPAD_DOWN)) return true;
                break;
        }
        return super.dispatchKeyEvent(e);
    }

    private final Runnable numberCommit = () -> {
        int n;
        try { n = Integer.parseInt(numBuf.toString()); } catch (NumberFormatException ex) { n = -1; }
        numBuf.setLength(0);
        hideMsg();
        for (int i = 0; i < channels.size(); i++) {
            if (channels.get(i).num != n) continue;
            if (state == WATCH) tune(i, 0);
            else if (state == LIST) focusRow(i);
            return;
        }
        showMsg("Brak kanału " + n, 1500);
    };

    private void numberKey(int d) {
        if (numBuf.length() >= 4) numBuf.setLength(0);
        numBuf.append(d);
        showMsg("Kanał  " + numBuf, 0);
        h.removeCallbacks(numberCommit);
        h.postDelayed(numberCommit, 1500);
    }

    // ---------------------------------------------------------------- touch (phones)

    private void setupTouch() {
        GestureDetector gd = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }

            @Override public boolean onSingleTapConfirmed(MotionEvent e) {
                lastActivity = SystemClock.elapsedRealtime();
                if (state == INFO) hideInfo();
                else if (state == TRACKS) hideTracks();
                else if (state == WATCH && recPlaying != null) recUi.togglePause();   // phone: a tap pauses a recording
                else if (state == WATCH && tsAllowed(current) && showTsBar(false)) { }   // timeshift: pause, ±, drag the bar
                else if (state == WATCH) {
                    if (infobar.getVisibility() == View.VISIBLE) showList(true);
                    else showInfobar(pending >= 0 ? pending : current);
                }
                return true;
            }

            @Override public boolean onDoubleTap(MotionEvent e) {
                if (state == WATCH && recPlaying != null) recUi.togglePause();
                else if (state == WATCH) showInfo();
                return true;
            }

            @Override public void onLongPress(MotionEvent e) {
                if (state == WATCH) showTracks();
            }

            @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                if (state != WATCH) return false;
                // No channel change by a sideways swipe: it fired when the phone's own buttons were pulled out.
                if (Math.abs(vx) > Math.abs(vy)) return false;
                if (recPlaying != null) { if (vy < 0) recExit(); return true; }
                if (vy < 0) showList(true);
                else showEpg(pending >= 0 ? pending : current, WATCH);
                return true;
            }
        });
        touchLayer.setOnTouchListener((v, ev) -> gd.onTouchEvent(ev));
    }

    /** Phone: hides the date when the list header row does not fit (the clock was cut off), shows it again when it does. */
    private void fitHeader(LinearLayout header) {
        int avail = header.getWidth() - header.getPaddingLeft() - header.getPaddingRight();
        if (avail <= 0 || listDate == null) return;
        int need = 0;
        for (int i = 0; i < header.getChildCount(); i++) {
            View c = header.getChildAt(i);
            if (c.getVisibility() == View.GONE && c != listDate) continue;
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) c.getLayoutParams();
            int w;
            if (lp.weight > 0) {
                // The search box should still show its whole hint; the date gives way before the hint gets cut.
                w = c.getMinimumWidth();
                if (c instanceof TextView && ((TextView) c).getHint() != null) {
                    TextView tv = (TextView) c;
                    w = Math.max(w, (int) Math.ceil(tv.getPaint().measureText(tv.getHint().toString()))
                            + tv.getCompoundPaddingLeft() + tv.getCompoundPaddingRight());
                }
            }
            else if (c instanceof TextView) {
                TextView tv = (TextView) c;
                w = (int) Math.ceil(tv.getPaint().measureText(tv.getText().toString())) + tv.getPaddingLeft() + tv.getPaddingRight();
            } else w = c.getWidth();
            need += w + lp.leftMargin + lp.rightMargin;
        }
        int vis = need > avail ? View.GONE : View.VISIBLE;
        if (listDate.getVisibility() != vis) h.post(() -> listDate.setVisibility(vis));
    }

    // ---------------------------------------------------------------- misc

    private final Runnable clockTick = new Runnable() {
        @Override public void run() {
            Date d = new Date();
            String t = hm.format(d), date = dateFmt.format(d);
            menuClock.setText(t);
            menuDate.setText(date);
            listClock.setText(t);
            listDate.setText(date);
            clockChip.setText(t);
            epgClock.setText(t);
            epgDate.setText(date);
            h.postDelayed(this, 15_000);
        }
    };

    private final Runnable hideMsgRunnable = this::hideMsg;

    private void showMsg(String s, long ms) {
        KamLog.i("ui", "message on screen: " + s);
        msg.setText(s);
        msg.setVisibility(View.VISIBLE);
        h.removeCallbacks(hideMsgRunnable);
        if (ms > 0) h.postDelayed(hideMsgRunnable, ms);
    }

    private void hideMsg() {
        msg.setVisibility(View.GONE);
    }
}
