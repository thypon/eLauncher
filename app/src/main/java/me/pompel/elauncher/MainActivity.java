package me.pompel.elauncher;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.preference.PreferenceManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import android.annotation.SuppressLint;
import android.app.AppOpsManager;
import android.app.AlertDialog;
import android.app.usage.UsageStats;
import android.app.usage.UsageStatsManager;
import android.content.BroadcastReceiver;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.provider.Browser;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.window.BackEvent;
import android.window.OnBackAnimationCallback;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import android.provider.Settings;
import android.text.Editable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextWatcher;
import android.text.style.StyleSpan;
import android.transition.Fade;
import android.transition.Transition;
import android.transition.TransitionManager;
import android.util.Log;
import android.util.TypedValue;
import android.view.GestureDetector;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewConfiguration;
import android.view.inputmethod.InputMethodManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedList;
import java.util.List;
import java.util.Set;
import java.util.SortedMap;
import java.util.TreeMap;

public class MainActivity extends AppCompatActivity {
    private static final String NUMBER_OF_APPS = "number_of_apps_preference";
    private static final String LOCK_PORTRAIT = "lock_portrait_preference";
    private static final float SLOT_TEXT_SIZE_DIP = 32f;
    private static final int SLOT_INTERLINE_PX = 50;

    // Slot drag-to-reorder state (one touch gesture at a time)
    private boolean slotDragPending;
    private boolean slotDragging;
    private float slotDownRawY;
    private int slotOrigIndex;
    private int slotCurrentIndex;
    private int slotDragBaseTop;
    private TextView slotDragView;
    private Runnable slotLongPressRunnable;
    private final java.util.List<String> slotLabels = new ArrayList<>();
    private final java.util.List<String> slotPackages = new ArrayList<>();

    private ArrayList<App> appList;
    private EditText search;
    private SharedPreferences prefs;

    private static final String ELAUNCHER_PACKAGE = "me.pompel.elauncher";
    private recyclerAdapter adapter;
    private boolean isBackGesture = false;
    private float startX = 0f;
    private float startY = 0f;
    private boolean isLeftEdge = false;
    private boolean isRightEdge = false;
    /** Pending launch direction for swipe/edge gestures: -1 = enter from left,
     * 1 = enter from right, 0 = system default (consumed on next safeStartActivity). */
    private int swipeEnterDirection = 0;

    private void loadApps() {
        appList.clear();

        Set<String> activeProcessPackages = listActiveProcessPackages();

        PackageManager packageManager = getApplicationContext().getPackageManager();
        Intent intent = new Intent(Intent.ACTION_MAIN, null);
        intent.addCategory(Intent.CATEGORY_LAUNCHER);
        for (ResolveInfo info : packageManager.queryIntentActivities(intent, 0)) {
            // hide the launcher's own entries (the eLauncher home, the eBoard
            // dashboard): both are reachable through gestures and settings,
            // not the drawer
            if (info.activityInfo.packageName.equals(getPackageName())) continue;
            appList.add(new App(info.loadLabel(packageManager).toString(), info.activityInfo.packageName));
        }
        appList.sort((app1, app2) -> app1.appName.toString().compareToIgnoreCase(app2.appName.toString()));
        for (App app : appList) {
            if (activeProcessPackages.contains(app.packageId)) {
                app.appName.setSpan(new StyleSpan(Typeface.BOLD), 0, app.appName.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
    }

    long keyboardActionTime = 0;

    private void keyboardAction(boolean hide) {
        // if this method has been called in the last 100 milliseconds, return
        long currentTime = System.currentTimeMillis();
        if (currentTime - 100 < keyboardActionTime) return;
        keyboardActionTime = currentTime;
        
        InputMethodManager inputManager = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        if (hide) {
            search.clearFocus();
            inputManager.hideSoftInputFromWindow(search.getWindowToken(), InputMethodManager.HIDE_NOT_ALWAYS);
        } else {
            search.requestFocus();
            inputManager.toggleSoftInput(InputMethodManager.SHOW_IMPLICIT, InputMethodManager.HIDE_NOT_ALWAYS);
        }
    }

    private void changeLayout(boolean home, boolean animated) {
        if (!home) {
            loadApps();
            if (adapter != null) adapter.notifyDataSetChanged();
        }
        keyboardAction(home);
        if (animated && animationsEnabled()) {
            Transition transition = new Fade();
            transition.setDuration(300);
            transition.addTarget(R.id.HomeScreen);
            TransitionManager.beginDelayedTransition(findViewById(R.id.MainLayout), transition);
        }
        findViewById(R.id.HomeScreen).setVisibility(home ? View.VISIBLE : View.GONE);
        findViewById(R.id.AppDrawer).setVisibility(home ? View.GONE : View.VISIBLE);

        Set<String> activeProcessPackages = listActiveProcessPackages();

        if (home) {
            LinearLayout homescreen = findViewById(R.id.HomeScreen);

            int length = hasUsageStatsPermission() ?
                    homescreen.getChildCount() :
                    homescreen.getChildCount()-1;

            for (int i = 0; i < length; i++) {
                View view = homescreen.getChildAt(i);
                if (view instanceof TextView) {
                    TextView textView = (TextView) view;
                    String packageName = prefs.getString("p" + textView.getTag(), "");
                    if (activeProcessPackages.contains(packageName) || slotOpenRecently(textView)) {
                        SpannableString spannableAppName = new SpannableString(textView.getText());
                        spannableAppName.setSpan(new StyleSpan(Typeface.BOLD), 0, spannableAppName.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        textView.setText(spannableAppName);
                    }
                }
            }

            if (hasUsageStatsPermission()) {
                View view = homescreen.getChildAt(homescreen.getChildCount()-1);
                if (view instanceof TextView) {
                    TextView textView = (TextView) view;
                    textView.setText(getNameByPackageName(lastActiveProcessPackage()));
                }
            }
        } else {
            adapter.setProcessPackages(activeProcessPackages);
        }
    }

    private void openAppWithIntent(Intent intent, boolean change) {
        keyboardAction(true);
        search.setText("");
        safeStartActivity(intent);
        if (change) changeLayout(true, false);
    }

    /** ACTION_VIEW intent for a stored link. Browser.EXTRA_APPLICATION_ID
     * tells Chrome to reuse the tab the launcher already opened (and navigate
     * it to the link), instead of stacking a new tab on every tap — on
     * e-ink, both a tab switch and a reload are slow. Browsers without
     * support ignore the extra and open a new tab. */
    private Intent linkViewIntent(String uri) {
        Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(uri));
        intent.putExtra(Browser.EXTRA_APPLICATION_ID, getPackageName());
        return intent;
    }

    /** How long a slot stays marked as open after being used: links always
     * (there is no usage-stats entry for them), and every app too when usage
     * access is missing and the database cannot tell what is running. */
    static final long OPEN_WINDOW_MS = 30 * 60 * 1000L;

    private void markSlotOpen(View slot) {
        prefs.edit()
            .putLong("open_until_" + slot.getTag(), android.os.SystemClock.elapsedRealtime() + OPEN_WINDOW_MS)
            .apply();
    }

    private boolean slotOpenRecently(View slot) {
        return prefs.getLong("open_until_" + slot.getTag(), 0L) > android.os.SystemClock.elapsedRealtime();
    }

    private void safeStartActivity(Intent intent) {
        int[] anims = swipeLaunchAnimations(swipeEnterDirection);
        swipeEnterDirection = 0;
        if (intent == null) return;
        try {
            startActivity(intent);
            if (!animationsEnabled()) {
                // animations disabled: cancel even the system's default window
                // animation, so e-ink displays get an instant switch
                overridePendingTransition(0, 0);
            } else if (anims != null) {
                // Directional swipe launch: the launched app slides in from the
                // side the gesture came from, instead of the system's default.
                overridePendingTransition(anims[0], anims[1]);
            }
        } catch (RuntimeException e) {
            // no handler for this intent (e.g. browser picker with no browser
            // installed): swallow instead of crashing the launcher
        }
    }

    /** Enter/exit animation resource ids for a directional swipe launch, as
     * {enterResId, exitResId} for the launched and the calling activity; null
     * keeps the system default animation. */
    public static int[] swipeLaunchAnimations(int direction) {
        switch (direction) {
            case -1: return new int[]{ R.anim.slide_in_left, R.anim.slide_out_right };
            case 1:  return new int[]{ R.anim.slide_in_right, R.anim.slide_out_left };
            default: return null;
        }
    }

    /** Preference key of the global animation toggle. On by default; turn it
     * off on e-ink displays, which ghost on every animated redraw. */
    public static final String ANIMATIONS_PREF = "animations_preference";

    /** Whether window/transition animations are enabled for the given prefs;
     * the setting defaults to on. */
    public static boolean animationsEnabled(SharedPreferences prefs) {
        return prefs.getBoolean(ANIMATIONS_PREF, true);
    }

    private boolean animationsEnabled() {
        return animationsEnabled(prefs);
    }

    // check if you have USAGE_STATS permission
    private boolean hasUsageStatsPermission() {
        AppOpsManager appOps = (AppOpsManager) getSystemService(Context.APP_OPS_SERVICE);
        int mode = appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), getPackageName());
        return mode == AppOpsManager.MODE_ALLOWED;
    }

    @Override
    public void onBackPressed() {
        handleBack();
    }

    /** BDD visibility for the back-ownership regression: whether the
     * predictive-back callback (API 33+) is currently registered. */
    public boolean isBackInvokedRegistered() {
        return backInvokedRegistered;
    }

    /** Whether the predictive-back callback (API 33+) is currently registered,
     * exposed for the BDD regression that pins the back-press ownership. */
    boolean backInvokedRegistered;
    private android.window.OnBackInvokedCallback backInvokedCallback;

    /** The single back-press handler, shared by the legacy onBackPressed
     * dispatch and the system back hand-over (API 33+). Owning the back press
     * matters on modern gesture-nav devices: a launch performed inside the
     * system's own back transition gets the system's back-direction animation
     * instead of the launcher's directional swipe animation. Registering the
     * callback makes the system hand the event over without running its own
     * animation, so the directional slide applies. */
    void handleBack() {
        int edge = systemBackEdge;
        systemBackEdge = NO_EDGE;
        if (isBackGesture) {
            // Block back gestures - do nothing
        } else if (edge == BackEvent.EDGE_RIGHT || (edge == NO_EDGE && isRightEdge)) {
            // A right-edge pull is a forward navigation: same app and same
            // animation as the plain right-to-left swipe.
            launchGesturePackageOrDefault("right_gesture_package",
                getDefaultBrowserIntent());
        } else if (edge == BackEvent.EDGE_LEFT || (edge == NO_EDGE && isLeftEdge)) {
            launchGesturePackageOrDefault("left_gesture_package",
                getDefaultLeftGestureIntent());
        }
        // Reset flags
        isBackGesture = false;
        isLeftEdge = false;
        isRightEdge = false;
    }

    /** Sentinel for "no system back gesture in flight"; BackEvent only
     * exposes EDGE_LEFT/EDGE_RIGHT, so the launcher keeps its own. */
    static final int NO_EDGE = -1;

    /** Edge the in-flight system back gesture started on, or NO_EDGE. The
     * app never sees the stolen touch stream, so this is the only way to
     * know which side the user pulled. */
    int systemBackEdge = NO_EDGE;

    /** System back hand-over, start of the gesture (API 34+): records the
     * pulled edge and pre-arms the launcher's own directional close
     * animation, so the commit transitions with the same slide a plain
     * swipe gets — the system applies these instead of its default
     * back-direction animation (overridePendingTransition is ignored for
     * system-initiated back transitions). */
    public void systemBackStarted(int swipeEdge) {
        systemBackEdge = swipeEdge;
        if (Build.VERSION.SDK_INT < 34) return;
        int[] anims = animationsEnabled()
                ? swipeLaunchAnimations(swipeEdge == BackEvent.EDGE_LEFT ? -1 : 1)
                : new int[]{0, 0};
        if (anims != null) {
            overrideActivityTransition(
                    android.app.Activity.OVERRIDE_TRANSITION_CLOSE, anims[0], anims[1]);
        }
    }

    /** System back hand-over, commit (API 34+). */
    public void systemBackInvoked() {
        handleBack();
    }

    private void registerBackInvokedCallback() {
        if (Build.VERSION.SDK_INT < 33) return;
        android.window.OnBackInvokedCallback callback;
        if (Build.VERSION.SDK_INT >= 34) {
            // Implementing OnBackAnimationCallback keeps the system from
            // running its own predictive back animation during the pull; the
            // launcher stays put (deliberately minimal) and the commit slides
            // the launched app in via the pre-armed transition override.
            callback = new OnBackAnimationCallback() {
                @Override public void onBackStarted(BackEvent event) {
                    systemBackStarted(event.getSwipeEdge());
                }
                @Override public void onBackProgressed(BackEvent event) {
                    systemBackEdge = event.getSwipeEdge();
                }
                @Override public void onBackCancelled() {
                    systemBackEdge = NO_EDGE;
                }
                @Override public void onBackInvoked() {
                    systemBackInvoked();
                }
            };
        } else {
            callback = this::handleBack;
        }
        backInvokedCallback = callback;
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback);
        backInvokedRegistered = true;
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        switch (ev.getAction()) {
            case MotionEvent.ACTION_DOWN:
                startX = ev.getX();
                startY = ev.getY();
                // Check if touch started from left or right edge (within 50dp)
                float edgeThreshold = 50 * getResources().getDisplayMetrics().density;
                int screenWidth = getResources().getDisplayMetrics().widthPixels;
                
                isLeftEdge = startX < edgeThreshold;
                isRightEdge = startX > (screenWidth - edgeThreshold);
                isBackGesture = false;
                break;
                
            case MotionEvent.ACTION_MOVE:
                if (isLeftEdge || isRightEdge) {
                    float currentX = ev.getX();
                    float currentY = ev.getY();
                    float deltaX = currentX - startX;
                    float deltaY = currentY - startY;
                    
                    // Only consider horizontal swipes (more horizontal than vertical)
                    if (Math.abs(deltaX) > Math.abs(deltaY) && Math.abs(deltaX) > 100) {
                        if (isLeftEdge && deltaX > 0) {
                            // Left edge swipe to the right (back gesture)
                            isBackGesture = true;
                        } else if (isRightEdge && deltaX < 0) {
                            // Right edge swipe to the left (back gesture)  
                            isBackGesture = true;
                        }
                    }
                }
                break;
                
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                // Flags intentionally persist after the touch ends so a tap near
                // an edge can be paired with the next back press (onBackPressed).
                break;
        }
        return super.dispatchTouchEvent(ev);
    }

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        BigmeShims.registerUnlockReceiver(this);

        prefs = PreferenceManager.getDefaultSharedPreferences(this);

        applyOrientationLock();

        registerBackInvokedCallback();

        // Get system dark mode as default
        boolean isDarkMode = LauncherTheme.isDarkMode(prefs, getResources());
        LauncherTheme.applyTheme(this, isDarkMode);

        setContentView(R.layout.activity_main);

        // if it does not have USAGE_STATS and it's the first launch, open settings
        if (!hasUsageStatsPermission() && !prefs.getBoolean("firstLaunch", false)) {
            Intent usageAccessIntent = new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS);
            usageAccessIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(usageAccessIntent);
            SharedPreferences.Editor editor = prefs.edit();
            editor.putBoolean("firstLaunch", true);
            editor.apply();
        }

        BigmeShims.queryLauncherProvider(this);
        LauncherTheme.applySystemBars(this);

        appList = new ArrayList<>();
        loadApps();

        RecyclerView recyclerView = findViewById(R.id.recycler_view);
        adapter = new recyclerAdapter(appList, listActiveProcessPackages(), new recyclerAdapter.RecyclerViewClickListener() {
            @Override
            public void onClick(App app) {
                openAppWithIntent(getPackageManager().getLaunchIntentForPackage(app.packageId), true);
            }

            @Override
            public void onLongClick(App app) {
                Intent intent = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                intent.setData(Uri.parse("package:" + app.packageId));
                openAppWithIntent(intent, false);
            }
        });
        RecyclerView.LayoutManager layoutManager = new LinearLayoutManager(getApplicationContext());
        recyclerView.setLayoutManager(layoutManager);
        recyclerView.setAdapter(adapter);

        recyclerView.addOnScrollListener(new RecyclerView.OnScrollListener() {
            private boolean onTop = false;
            private boolean onBottom = false;

            @Override
            public void onScrollStateChanged(@NonNull RecyclerView recyclerView, int newState) {
                super.onScrollStateChanged(recyclerView, newState);
                if (newState == RecyclerView.SCREEN_STATE_ON) {
                    onTop = !recyclerView.canScrollVertically(-1);
                    onBottom = !recyclerView.canScrollVertically(1);
                    if (onTop) keyboardAction(true);
                } else if (newState == RecyclerView.SCREEN_STATE_OFF) {
                    if (!recyclerView.canScrollVertically(1)) {
                        if (onBottom) changeLayout(true, true);
                        else keyboardAction(true);
                    } else if (!recyclerView.canScrollVertically(-1)) {
                        if (onTop) changeLayout(true, true);
                        else keyboardAction(true);
                    }
                }
            }

            @Override
            public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                super.onScrolled(recyclerView, dx, dy);
            }
        });

        search = findViewById(R.id.search);
        search.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence charSequence, int i, int i1, int i2) {
            }

            @Override
            public void afterTextChanged(Editable editable) {
            }

            @Override
            public void onTextChanged(CharSequence charSequence, int i, int i1, int i2) {
                adapter.getFilter().filter(charSequence);
            }
        });

        LinearLayout homescreen = findViewById(R.id.HomeScreen);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);

        int i = 0;
        for (i = 0; i < prefs.getInt(NUMBER_OF_APPS, 8); i++) {
            TextView textView = new TextView(this);
            textView.setTextColor(LauncherTheme.getColorFromAttr(this, androidx.appcompat.R.attr.colorPrimary));
            textView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 32);
            textView.setTypeface(Typeface.create(!hasUsageStatsPermission() ? "sans-serif" : "sans-serif-light", Typeface.NORMAL));
            textView.setPadding(0, 0, 0, 50);
            textView.setText(prefs.getString(Integer.toString(i), "App"));
            textView.setTag(i);
            textView.setLayoutParams(params);
            textView.setOnClickListener(v -> {
                String value = prefs.getString("p" + textView.getTag(), "");
                Intent intent = AppLink.isLink(value)
                    ? linkViewIntent(AppLink.decode(value).uri())
                    : getPackageManager().getLaunchIntentForPackage(value);
                if (intent != null && (AppLink.isLink(value) || !hasUsageStatsPermission())) {
                    // links have no usage-stats entry; without usage access the
                    // database cannot tell what is running, so the slot marks
                    // itself open (bold) for OPEN_WINDOW_MS either way
                    markSlotOpen(textView);
                }
                openAppWithIntent(intent, true);
            });
            makeSlotDraggable(textView);
            homescreen.addView(textView);
        }

        if (hasUsageStatsPermission()) {
            TextView textView = new TextView(this);
            textView.setTextColor(LauncherTheme.getColorFromAttr(this, androidx.appcompat.R.attr.colorPrimary));
            textView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 32);
            textView.setTypeface(Typeface.create("sans-serif", Typeface.ITALIC));
            textView.setPadding(0, 0, 0, 50);
            String lastAppName = getNameByPackageName(lastActiveProcessPackage());
            textView.setText(lastAppName != null ? lastAppName : "Last App");
            textView.setTag(i);
            textView.setLayoutParams(params);
            textView.setOnClickListener(v -> {
                String pkg = lastActiveProcessPackage();
                openAppWithIntent(getPackageManager().getLaunchIntentForPackage(pkg), true);
            });
            homescreen.addView(textView);
        }

        homescreen.post(() -> fitHomeScreenToListings(homescreen));

        new SwipeListener(homescreen);

        // Package changes reach the launcher as system broadcasts; re-query the
        // package manager so the drawer, the home slots and the eBoard react
        // immediately instead of after the next relaunch.
        IntentFilter packageChanges = new IntentFilter();
        packageChanges.addAction(Intent.ACTION_PACKAGE_ADDED);
        packageChanges.addAction(Intent.ACTION_PACKAGE_REMOVED);
        packageChanges.addAction(Intent.ACTION_PACKAGE_REPLACED);
        packageChanges.addDataScheme("package");
        registerReceiver(packageChangeReceiver, packageChanges);

    }

    /** Reacts to install/uninstall/update broadcasts. An update fires REMOVED
     * (with EXTRA_REPLACING) followed by REPLACED; only the final REPLACED
     * refreshes, otherwise the drawer would flicker mid-update. */
    private final BroadcastReceiver packageChangeReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (action == null) return;
            boolean removed = Intent.ACTION_PACKAGE_REMOVED.equals(action);
            boolean replacing = intent.getBooleanExtra(Intent.EXTRA_REPLACING, false);
            if (removed && replacing) return; // transient state of an update
            loadApps();
            adapter.notifyDataSetChanged();
            String pkg = intent.getData() != null ? intent.getData().getSchemeSpecificPart() : null;
            if (removed && pkg != null && !pkg.isEmpty()) {
                DashboardActivity.removeWidgetsOfPackage(context, pkg);
                resetHomescreenLinks(pkg);
            }
        }
    };

    /** Home slots pointing at an uninstalled package fall back to the default
     * "App" placeholder and their assignment is cleared from the prefs. The
     * view text is checked too: the prefs may already be cleared by another
     * registered launcher instance's receiver (single process, stale hosts). */
    private void resetHomescreenLinks(String pkg) {
        LinearLayout homescreen = findViewById(R.id.HomeScreen);
        SharedPreferences.Editor editor = prefs.edit();
        boolean changed = false;
        int count = prefs.getInt(NUMBER_OF_APPS, 8);
        for (int i = 0; i < count; i++) {
            String assigned = prefs.getString("p" + i, null);
            View slot = homescreen != null && i < homescreen.getChildCount()
                    ? homescreen.getChildAt(i) : null;
            boolean prefsMatch = pkg.equals(assigned);
            boolean orphanSlot = slot instanceof TextView && assigned == null
                    && !"App".equals(((TextView) slot).getText().toString());
            if (!prefsMatch && !orphanSlot) continue;
            editor.remove(String.valueOf(i)).remove("p" + i);
            changed = true;
            if (slot instanceof TextView) {
                ((TextView) slot).setText("App");
            }
        }
        if (changed) editor.apply();
    }

    @Override
    protected void onDestroy() {
        unregisterReceiver(packageChangeReceiver);
        if (backInvokedRegistered && Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(backInvokedCallback);
            backInvokedCallback = null;
            backInvokedRegistered = false;
        }
        super.onDestroy();
    }

    /**
     * Long-press a slot to pick it up; keep holding and move to reorder it.
     * While held, the picked row tracks the finger one to one and the other
     * rows slide out of its way visually — nothing settles until the finger
     * lifts. A long-press released without moving opens the app picker (the
     * press survives natural finger drift), and a quick tap still launches
     * the assigned app.
     */
    private void makeSlotDraggable(TextView slot) {
        slot.setOnTouchListener((v, ev) -> {
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    slotDragPending = false;
                    slotDragging = false;
                    slotDragView = null;
                    slotDownRawY = ev.getRawY();
                    slotLongPressRunnable = () -> {
                        slotDragPending = true;
                        v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                    };
                    v.postDelayed(slotLongPressRunnable, ViewConfiguration.getLongPressTimeout());
                    return false;
                case MotionEvent.ACTION_MOVE: {
                    if (slotDragging) {
                        dragSlotTo((TextView) v, ev);
                        return true;
                    }
                    if (slotDragPending) {
                        // A real finger wobbles after the long-press haptic;
                        // only a deliberate drag-sized vertical move (the
                        // paging-slop threshold) may start a reorder. Smaller
                        // drift keeps the long press pending, so releasing
                        // still opens the app picker.
                        float drift = Math.abs(ev.getRawY() - slotDownRawY);
                        if (drift < ViewConfiguration.get(v.getContext()).getScaledPagingTouchSlop()) {
                            return false;
                        }
                        slotDragging = true;
                        slotDragView = (TextView) v;
                        slotOrigIndex = ((ViewGroup) v.getParent()).indexOfChild(v);
                        slotCurrentIndex = slotOrigIndex;
                        slotDragBaseTop = v.getTop();
                        snapshotSlots();
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
                            v.setElevation(getResources().getDisplayMetrics().density * 6);
                        }
                        dragSlotTo((TextView) v, ev);
                        return true;
                    }
                    // No touch-slop cancellation here: a real finger wobbles
                    // past the slop during a long hold, and cancelling the
                    // pending long-press on drift would make the picker
                    // unreachable. The long press fires regardless; the
                    // movement only starts a drag once it has fired.
                    return false;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    v.removeCallbacks(slotLongPressRunnable);
                    if (slotDragging) {
                        endSlotDrag();
                        return true;
                    }
                    if (slotDragPending && ev.getActionMasked() == MotionEvent.ACTION_UP) {
                        slotDragPending = false;
                        openAppPicker((TextView) v);
                        return true;
                    }
                    slotDragPending = false;
                    return false;
                default:
                    v.removeCallbacks(slotLongPressRunnable);
                    slotDragPending = false;
                    return false;
            }
        });
    }

    /** While held: the dragged row tracks the finger one to one, and whenever
     * its center crosses into a neighbouring slot the rows genuinely reorder
     * (the neighbour is re-parented around the held row, which animates into
     * its new place). The held view itself is never removed from its parent —
     * a view detached mid-gesture loses the touch stream, which is what made
     * the drag drop after a single swap. */
    private void dragSlotTo(TextView dragged, MotionEvent ev) {
        int slotHeight = dragged.getHeight() > 0 ? dragged.getHeight() : 1;
        int slotCount = prefs.getInt(NUMBER_OF_APPS, 8);
        float desiredTop = slotDragBaseTop + (ev.getRawY() - slotDownRawY);
        // the slot grid's origin: where slot 0 begins (the stack is gravity
        // centered, so it does not start at y = 0)
        float gridTop = slotDragBaseTop - slotOrigIndex * slotHeight;
        int target = Math.max(0, Math.min(slotCount - 1,
                (int) Math.floor((desiredTop - gridTop + slotHeight / 2f) / slotHeight)));
        LinearLayout home = (LinearLayout) dragged.getParent();
        while (slotCurrentIndex < target) {
            swapSlotWithNeighbour(home, 1);
            slotCurrentIndex++;
        }
        while (slotCurrentIndex > target) {
            swapSlotWithNeighbour(home, -1);
            slotCurrentIndex--;
        }
        float expectedTop = slotDragBaseTop + (slotCurrentIndex - slotOrigIndex) * slotHeight;
        dragged.setTranslationY(desiredTop - expectedTop);
    }

    /** Moves the neighbour across the held row so the stack order genuinely
     * changes mid-drag, animating the neighbour into its new slot. The held
     * row keeps its place in the parent, so the touch stream stays alive. */
    private void swapSlotWithNeighbour(LinearLayout home, int direction) {
        int slotCount = prefs.getInt(NUMBER_OF_APPS, 8);
        int heldIndex = home.indexOfChild(slotDragView);
        int neighbourIndex = heldIndex + direction;
        if (neighbourIndex < 0 || neighbourIndex >= slotCount) {
            return;
        }
        TextView neighbour = (TextView) home.getChildAt(neighbourIndex);
        if (neighbour == null) {
            return;
        }
        long duration = animationsEnabled() ? 150 : 0;
        int slotHeight = slotDragView.getHeight() > 0 ? slotDragView.getHeight() : 1;
        home.removeView(neighbour);
        home.addView(neighbour, heldIndex);
        neighbour.setTranslationY(direction * slotHeight);
        neighbour.animate().translationY(0).setDuration(duration).start();
        slotLabels.add(heldIndex + direction, slotLabels.remove(heldIndex));
        slotPackages.add(heldIndex + direction, slotPackages.remove(heldIndex));
    }

    /** Copies the current slot labels/packages into the drag state. */
    private void snapshotSlots() {
        LinearLayout home = (LinearLayout) slotDragView.getParent();
        int n = prefs.getInt(NUMBER_OF_APPS, 8);
        slotLabels.clear();
        slotPackages.clear();
        for (int i = 0; i < n; i++) {
            TextView child = (TextView) home.getChildAt(i);
            slotLabels.add(child.getText().toString());
            slotPackages.add(prefs.getString("p" + i, ""));
        }
    }

    /** Re-applies the drag-state order to the first slotCount rows of the stack. */
    private void rebindSlots(LinearLayout home) {
        int n = prefs.getInt(NUMBER_OF_APPS, 8);
        for (int i = 0; i < n; i++) {
            TextView child = (TextView) home.getChildAt(i);
            child.setTag(i);
            child.setText(slotLabels.get(i));
        }
    }

    /** Drops the dragged row: the stack already holds the final order (the
     * rows re-parented live during the drag), so the drop only settles the
     * residual translation of the held row and persists the order. */
    private void endSlotDrag() {
        slotDragging = false;
        LinearLayout home = (LinearLayout) slotDragView.getParent();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            slotDragView.setElevation(0);
        }
        slotDragView.animate().translationY(0)
                .setDuration(animationsEnabled() ? 150 : 0).start();
        rebindSlots(home);
        SharedPreferences.Editor editor = prefs.edit();
        for (int i = 0; i < slotLabels.size(); i++) {
            editor.putString(String.valueOf(i), slotLabels.get(i));
            editor.putString("p" + i, slotPackages.get(i));
        }
        editor.apply();
        homeUpdateUsage();
    }

    /** The long-press app picker for a slot: pick an installed app, rename it,
     * or add a link. Cancel sits left of Add link. */
    private void openAppPicker(TextView slot) {
        loadApps();
        List<AppPickerAdapter.AppRow> rows = new ArrayList<>();
        for (App app : appList) rows.add(new AppPickerAdapter.AppRow(app.appName.toString(), app.packageId));
        AlertDialog.Builder builder = new AlertDialog.Builder(MainActivity.this);
        builder.setTitle("Select app");
        builder.setAdapter(new AppPickerAdapter(MainActivity.this, rows), (dialog, which) -> {
            AlertDialog.Builder builder1 = new AlertDialog.Builder(MainActivity.this);
            builder1.setTitle("Set app name");
            final EditText input = new EditText(MainActivity.this);
            input.setText(appList.get(which).appName);
            builder1.setView(input);
            input.setTag(appList.get(which).packageId);
            builder1.setPositiveButton("Add", (dialog1, which1) -> {
                String name = input.getText().toString();
                slot.setText(name);
                SharedPreferences.Editor editor = prefs.edit();
                editor.putString(String.valueOf(slot.getTag()), name);
                editor.putString("p" + slot.getTag(), String.valueOf(input.getTag()));
                editor.apply();
            });
            builder1.create();
            builder1.show();
        });
        builder.setPositiveButton(getString(R.string.gesture_picker_add_link), (dialog, which) ->
            AppLink.showDialog(MainActivity.this, (title, uri) -> {
                slot.setText(title);
                prefs.edit()
                    .putString(String.valueOf(slot.getTag()), title)
                    .putString("p" + slot.getTag(), AppLink.encode(title, uri))
                    .apply();
            }));
        builder.setNegativeButton(R.string.gesture_picker_cancel, null);
        builder.create();
        builder.show();
    }

    /**
     * Shrinks the slot text and interline spacing when the configured apps overflow
     * the screen, until every listing is visible. Content that already fits is left
     * untouched (scale 1). Runs once after the first layout pass gives the HomeScreen
     * its real bounds.
     */
    private void fitHomeScreenToListings(LinearLayout homescreen) {
        if (homescreen.getChildCount() == 0) {
            return;
        }
        int available = homescreen.getHeight() > 0
                ? homescreen.getHeight()
                : homescreen.getResources().getDisplayMetrics().heightPixels;
        int width = homescreen.getWidth() > 0
                ? homescreen.getWidth()
                : homescreen.getResources().getDisplayMetrics().widthPixels;
        float scale = 1f;
        int natural = 0;
        for (int c = 0; c < homescreen.getChildCount(); c++) {
            View child = homescreen.getChildAt(c);
            child.measure(
                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            natural += child.getMeasuredHeight();
        }
        if (natural > available) {
            // Reserve one pixel per child for the per-line ceil() the framework
            // applies when laying out at the smaller size, so the whole stack
            // still fits once the scale is applied.
            scale = Math.max((float) (available - homescreen.getChildCount()), 0) / natural;
            if (scale <= 0f) {
                scale = 0.01f;
            }
            for (int c = 0; c < homescreen.getChildCount(); c++) {
                TextView slot = (TextView) homescreen.getChildAt(c);
                slot.setTextSize(TypedValue.COMPLEX_UNIT_DIP, SLOT_TEXT_SIZE_DIP * scale);
                slot.setPadding(0, 0, 0, (int) (SLOT_INTERLINE_PX * scale));
            }
        }
        homescreen.requestLayout();
    }

    private void homeUpdateUsage() {
        LinearLayout homescreen = findViewById(R.id.HomeScreen);
        Set<String> activeProcessPackages = listActiveProcessPackages();

        int length = hasUsageStatsPermission() ?
                homescreen.getChildCount() :
                homescreen.getChildCount()-1;

        for (int i = 0; i < length; i++) {
            View view = homescreen.getChildAt(i);
            if (view instanceof TextView) {
                TextView textView = (TextView) view;
                String packageName = prefs.getString("p" + textView.getTag(), "");
                if (activeProcessPackages.contains(packageName) || slotOpenRecently(textView)) {
                    SpannableString spannableAppName = new SpannableString(textView.getText());
                    spannableAppName.setSpan(new StyleSpan(Typeface.BOLD), 0, spannableAppName.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    textView.setText(spannableAppName);
                }
            }
        }

        if (hasUsageStatsPermission()) {
            View view = homescreen.getChildAt(homescreen.getChildCount()-1);
            if (view instanceof TextView) {
                TextView textView = (TextView) view;
                textView.setText(getNameByPackageName(lastActiveProcessPackage()));
            }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyOrientationLock();
        BigmeShims.queryLauncherProvider(this);
        homeUpdateUsage();
    }

    /** Applies the orientation lock: portrait unless the user turned the lock off
     * (then the orientation follows the system). */
    private void applyOrientationLock() {
        boolean lockPortrait = prefs.getBoolean(LOCK_PORTRAIT, true);
        setRequestedOrientation(lockPortrait
                ? ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                : ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
    }

    private String getDefaultBrowserPackage() {
        Intent browserIntent = new Intent("android.intent.action.VIEW", Uri.parse("http://"));
        ResolveInfo resolveInfo = getPackageManager().resolveActivity(browserIntent,PackageManager.MATCH_DEFAULT_ONLY);

        if (resolveInfo == null) return null;

        // This is the default browser's packageName
        return resolveInfo.activityInfo.packageName;
    }

    private Intent getDefaultBrowserIntent() {
        String pkg = getDefaultBrowserPackage();

        // if there is no default browser, return default browser selection intent
        if (pkg == null || pkg.equals("android")) {
            Intent selector = new Intent(Intent.ACTION_VIEW);
            selector.setData(Uri.parse("http://"));
            return selector;
        }

        return getPackageManager().getLaunchIntentForPackage(pkg);
    }

    private Intent getDefaultLeftGestureIntent() {
        // always the left-side default: tag the board with a left entry so it
        // disables the leftward exit fling and animates the rightward one
        Intent intent = new Intent(this, DashboardActivity.class);
        intent.putExtra(DashboardActivity.EXTRA_ENTRY_DIRECTION, -1);
        return intent;
    }

    private List<ResolveInfo> getLaunchersResolveInfos() {
        List<ResolveInfo> launchers = new LinkedList<ResolveInfo>();
        PackageManager packageManager = getPackageManager();
        Intent intent = new Intent(Intent.ACTION_MAIN);
        intent.addCategory(Intent.CATEGORY_LAUNCHER);
        intent.addCategory(Intent.CATEGORY_HOME);
        intent.addCategory(Intent.CATEGORY_DEFAULT);

        List<ResolveInfo> resolveInfoList = packageManager.queryIntentActivities(intent, 0);
        String currentPackageName = getPackageName();

        for (ResolveInfo resolveInfo : resolveInfoList) {
            String packageName = resolveInfo.activityInfo.packageName;
            if (!packageName.equals(currentPackageName)) {
                launchers.add(resolveInfo);
            }
        }

        return launchers;
    }

    private String getDefaultPhoneAppPackage() {
        Intent phoneIntent = new Intent(Intent.ACTION_DIAL);
        ResolveInfo resolveInfo = getPackageManager().resolveActivity(phoneIntent, PackageManager.MATCH_DEFAULT_ONLY);

        if (resolveInfo == null) return null;

        return resolveInfo.activityInfo.packageName;
    }

    public Intent getLastLauncherIntent() {
        ResolveInfo[] launcherResolveInfos = getLaunchersResolveInfos().toArray(new ResolveInfo[0]);
        ResolveInfo lastLauncher = launcherResolveInfos[launcherResolveInfos.length-1];

        if (lastLauncher != null) {
            String packageName = lastLauncher.activityInfo.packageName;

            Intent intent = new Intent(Intent.ACTION_MAIN);
            intent.addCategory(Intent.CATEGORY_LAUNCHER);
            intent.addCategory(Intent.CATEGORY_HOME);
            intent.addCategory(Intent.CATEGORY_DEFAULT);
            intent.setPackage(packageName);
            intent.setClassName(packageName, lastLauncher.activityInfo.name);
            intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);

            return intent;
        } else {
            return null;
        }
    }

    private void launchGesturePackageOrDefault(String prefKey, Intent defaultIntent) {
        // Directional launch animation: the app slides in from the screen side
        // its gesture is bound to (left-side app from the left, right from right).
        swipeEnterDirection = "left_gesture_package".equals(prefKey) ? -1 : 1;
        String pkg = prefs.getString(prefKey, "");
        if (pkg.isEmpty()) {
            safeStartActivity(defaultIntent);
            return;
        }
        if (GesturePreference.EBOARD_PACKAGE.equals(pkg)) {
            // swipeEnterDirection was set at the top of this method from the
            // pref key; the intent must be built here (not at a call site) to
            // see the correct side
            Intent intent = new Intent(this, DashboardActivity.class);
            intent.putExtra(DashboardActivity.EXTRA_ENTRY_DIRECTION, swipeEnterDirection);
            safeStartActivity(intent);
            return;
        }
        if (AppLink.isLink(pkg)) {
            // a link target goes through the system's URI handler (browser,
            // store app, ...) with the same directional animation
            safeStartActivity(linkViewIntent(AppLink.decode(pkg).uri()));
            return;
        }
        Intent intent = getPackageManager().getLaunchIntentForPackage(pkg);
        if (intent != null) {
            safeStartActivity(intent);
        } else {
            prefs.edit().remove(prefKey).apply();
            safeStartActivity(defaultIntent);
        }
    }

    private class SwipeListener implements View.OnTouchListener {
        private final GestureDetector gestureDetector;

        SwipeListener(View view) {
            GestureDetector.SimpleOnGestureListener simple = new GestureDetector.SimpleOnGestureListener() {
                @Override public boolean onDown(@NonNull MotionEvent e) { return true; }
                @SuppressWarnings("JavaReflectionMemberAccess") @SuppressLint({"WrongConstant"}) @Override public boolean onFling(MotionEvent e1, MotionEvent e2, float velocityX, float velocityY) {
                    assert e1 != null;
                    float xDiff = e2.getX() - e1.getX();
                    float yDiff = e2.getY() - e1.getY();
                    if (Math.abs(xDiff) > Math.abs(yDiff) && Math.abs(xDiff) > 100 && Math.abs(velocityX) > 100) {
                        if (isLeftEdge || isRightEdge) {
                            boolean inward = (isLeftEdge && xDiff > 0) || (isRightEdge && xDiff < 0);
                            if (inward) {
                                // Fast inward fling from an edge: same app as the
                                // matching edge tap (left edge -> left gesture app).
                                if (isLeftEdge)
                                    launchGesturePackageOrDefault("left_gesture_package",
                                        getDefaultLeftGestureIntent());
                                else
                                    launchGesturePackageOrDefault("right_gesture_package",
                                        getDefaultBrowserIntent());
                            }
                            // Outward fling (finger leaves the screen): no app launch.
                            // Keep isBackGesture set so the next back press swallows too.
                            isBackGesture = true;
                        } else if (xDiff > 0) {
                            // Rightward fling pulls the left side in (same as the left edge)
                            launchGesturePackageOrDefault("left_gesture_package",
                                getDefaultLeftGestureIntent());
                        } else {
                            // Leftward fling pulls the right side in (same as the right edge)
                            launchGesturePackageOrDefault("right_gesture_package",
                                getDefaultBrowserIntent());
                        }
                    }
                    else if (Math.abs(yDiff) > 100 && Math.abs(velocityY) > 100) {
                        if (yDiff > 0)
                            try { Class.forName("android.app.StatusBarManager").getMethod("expandNotificationsPanel").invoke(getSystemService("statusbar")); }
                            catch (Exception e) { Log.d(App.class.toString(), SwipeListener.class+": onFling", e); }
                        else {
                            changeLayout(false, true);
                            keyboardAction(false);
                        }
                    }
                    return true;
                }

                @Override public boolean onDoubleTap(@NonNull MotionEvent e) {
                    openAppWithIntent(getLastLauncherIntent(), true);
                    return true;
                }

                @Override public void onLongPress(@NonNull MotionEvent e) {
                    super.onLongPress(e);

                    // start SettingsActivity
                    Intent intent = new Intent(MainActivity.this, SettingsActivity.class);
                    startActivity(intent);
                }
            };
            gestureDetector = new GestureDetector(getApplicationContext(), simple);
            view.setOnTouchListener(this);
        }
        @Override public boolean onTouch (View view, MotionEvent motionEvent) { view.performClick(); return gestureDetector.onTouchEvent(motionEvent); }
    }

    private Set<String> listActiveProcessPackages() {
        Set<String> activePackages = new HashSet<>();
        UsageStatsManager mUsageStatsManager = (UsageStatsManager)getSystemService(Context.USAGE_STATS_SERVICE);
        long endTime = System.currentTimeMillis();
        long beginTime = endTime - 1000*60*60; // last 60 minutes

        // We get usage stats for the last day
        List<UsageStats> stats = mUsageStatsManager.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, beginTime, endTime);

        // Sort the stats by the last time used
        if(stats != null)
        {
            SortedMap<Long,UsageStats> mySortedMap = new TreeMap<Long,UsageStats>();
            for (UsageStats usageStats : stats)
            {
                if (usageStats.getLastTimeUsed() < beginTime) continue;
                mySortedMap.put(usageStats.getLastTimeUsed(), usageStats);
            }
            if(!mySortedMap.isEmpty())
            {
                // topActivity =  mySortedMap.get(mySortedMap.lastKey()).getPackageName();
                // iterate over mySortedMap
                for (UsageStats usageStats : mySortedMap.values())
                {
                    activePackages.add(usageStats.getPackageName());
                }
            }
        }

        return activePackages;
    }

    private List<String> getHomescreenPackages() {
        int len = prefs.getInt(NUMBER_OF_APPS, 8);
        List<String> homescreenPackages = new LinkedList<>();

        for (int i = 0; i < len; i++) {
            String pkg = prefs.getString("p" + i, "");
            if (!pkg.isEmpty()) {
                homescreenPackages.add(pkg);
            }
        }

        return homescreenPackages;
    }

    private String getNameByPackageName(String pkg) {
        for (App app : appList) {
            if (app.packageId.equals(pkg))
                return app.appName.toString();
        }

        return null;
    }

    private String lastActiveProcessPackage() {
        Set<String> excludePackages = new HashSet<>();

        excludePackages.add(getDefaultBrowserPackage());
        getLaunchersResolveInfos().forEach(resolveInfo -> excludePackages.add(resolveInfo.activityInfo.packageName));
        excludePackages.add(getDefaultPhoneAppPackage());
        excludePackages.add(ELAUNCHER_PACKAGE);
        excludePackages.addAll(getHomescreenPackages());
        excludePackages.add("com.android.settings");
        // BigMe specific middlewares
        excludePackages.addAll(
                Arrays.asList(
                        "com.xrz.appmanager",
                        "com.xrz.standby",
                        "com.xrz.voice.note",
                        "com.xrz.ai",
                        "com.xrz.bookmall",
                        "com.tencent.weread.eink",
                        "com.iflytek.speechcloud",
                        "com.xrz.ebook",
                        "com.xrz.ebook.launcher",
                        "com.xrz.hoverballdemo",
                        "com.xrz.res.service",
                        "com.xrz.settings"));

        UsageStatsManager mUsageStatsManager = (UsageStatsManager)getSystemService(Context.USAGE_STATS_SERVICE);
        long endTime = System.currentTimeMillis();
        long beginTime = endTime - 1000*60*120; // last 2 hours

        // We get usage stats for the last day
        List<UsageStats> stats = mUsageStatsManager.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, beginTime, endTime);

        // Sort the stats by the last time used
        if(stats != null)
        {
            SortedMap<Long,UsageStats> mySortedMap = new TreeMap<Long,UsageStats>();
            for (UsageStats usageStats : stats)
            {
                if (usageStats.getLastTimeUsed() < beginTime) continue;
                if (excludePackages.contains(usageStats.getPackageName())) continue;
                if (getPackageManager().getLaunchIntentForPackage(usageStats.getPackageName()) == null) continue;
                mySortedMap.put(usageStats.getLastTimeUsed(),usageStats);
            }
            if(!mySortedMap.isEmpty())
            {
                UsageStats last = mySortedMap.get(mySortedMap.lastKey());
                return last != null ? last.getPackageName() : "";
            }
        }

        return "";
    }
}
