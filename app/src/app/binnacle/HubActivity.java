package app.binnacle;

import android.app.Activity;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.provider.Settings;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * Apps and dash settings for the 1920x720 panel: section tabs down one side (the right by default,
 * for a right-hand-drive car; Display tab swaps it), big tiles on the other (an app grid, or setting cards with tap-sized segmented choices and switches) instead of
 * full-width Android list rows. Everything is focusable, so the steering wheel's scroll / OK can
 * reach it, and focus shows as an accent outline.
 *
 * Settings are this app's own SharedPreferences (same keys as before); nothing here is sent to
 * the car. The CarPlay layout is shown read-only (see StockScreens).
 */
public class HubActivity extends Activity {

    /** Tag on every settings card (scroller() scrolls a focused card fully into view). */
    private static final Object CARD_TAG = new Object();
    private static final String[] TABS = {"Applis", "Affichage", "Caméra", "Voiture", "Appareil", "Avancé"};
    private static final int[] TAB_ICONS = {R.drawable.ic_tab_apps, R.drawable.ic_tab_display,
            R.drawable.ic_tab_camera, R.drawable.ic_tab_car, R.drawable.ic_tab_unit, R.drawable.ic_tab_advanced};
    /** The Unit tab: the unit changes setup makes, their state, and this unit's versions. */
    private static final int UNIT_TAB = 4;

    private SharedPreferences prefs;
    private FrameLayout content;
    private LinearLayout rail;
    private boolean menuRightBuilt;
    private final List<TextView> tabViews = new ArrayList<>();
    private int tab;
    private float textScaleBuilt;
    private boolean lightBuilt;
    private List<Entry> apps;                 // loaded once per screen (icons are slow on the unit)

    private static final class Entry {
        final String label;
        final Drawable icon;
        final Intent intent;
        final String pkg;
        Entry(String label, Drawable icon, Intent intent, String pkg) { this.label = label; this.icon = icon; this.intent = intent; this.pkg = pkg; }
    }

    /**
     * Pinned first, in this order, then a divider and every other app A-Z (the owner, 31 Oct):
     * Binnacle itself (back to the dash), Android settings, the drive logger, the stock dash.
     */
    private static final String[] PINNED = {"", "com.android.settings", "app.binnacle.logger", "com.lotech.tesladash", "com.xbs.launcher1"};
    private int pinnedCount;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = DashApp.get(this).prefs();
        textScaleBuilt = Style.textScale;
        lightBuilt = Style.light;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setBackgroundColor(Style.BG);

        rail = new LinearLayout(this);
        rail.setOrientation(LinearLayout.VERTICAL);
        rail.setPadding(dp(14), dp(12), dp(12), dp(8));
        rail.setBackgroundColor(Style.PANEL);
        TextView back = tabButton("‹  Retour");
        back.setTextColor(Style.MUTED);
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { finish(); }
        });
        rail.addView(back, tabParams());
        for (int i = 0; i < TABS.length; i++) {
            final int index = i;
            TextView t = tabButton(TABS[i]);
            t.setCompoundDrawablesRelativeWithIntrinsicBounds(TAB_ICONS[i], 0, 0, 0);
            t.setCompoundDrawablePadding(dp(12));
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { showTab(index); }
            });
            tabViews.add(t);
            rail.addView(t, tabParams());
        }
        ScrollView railScroll = new ScrollView(this);     // seven 47 dp rows fit 360 dp; scrolls on a shorter screen or larger text
        railScroll.setBackgroundColor(Style.PANEL);
        railScroll.addView(rail);
        content = new FrameLayout(this);
        content.setPadding(dp(18), dp(18), dp(18), dp(12));
        // menu on the driver's side: right by default (right-hand drive), left as an option
        boolean menuRight = !"left".equals(prefs.getString("menu_side", "right"));
        menuRightBuilt = menuRight;
        LinearLayout.LayoutParams railLp = new LinearLayout.LayoutParams(dp(190), ViewGroup.LayoutParams.MATCH_PARENT);
        LinearLayout.LayoutParams contentLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1);
        if (menuRight) {
            root.addView(content, contentLp);
            root.addView(railScroll, railLp);
        } else {
            root.addView(railScroll, railLp);
            root.addView(content, contentLp);
        }
        setContentView(root);

        showTab(state != null ? state.getInt("tab", 0) : 0);
        tabViews.get(tab).requestFocus();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("tab", tab);
    }

    @Override public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION);
        }
    }

    /**
     * Steering wheel: scroll down/up walks focus through tabs and tiles in reading order (handled
     * here, before a ScrollView would turn it into a one-column jump), wrapping round at either end,
     * OK clicks. The first press
     * after touching lands on the current tab instead of being lost.
     */
    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int code = event.getKeyCode();
        if ((code == KeyEvent.KEYCODE_DPAD_DOWN || code == KeyEvent.KEYCODE_DPAD_UP) && event.getAction() == KeyEvent.ACTION_DOWN) {
            View f = getCurrentFocus();
            if (f == null || !f.isFocused()) {
                tabViews.get(tab).requestFocus();
                return true;
            }
            // tabs first, then the content, whichever side the menu is on
            ArrayList<View> order = new ArrayList<>(rail.getFocusables(View.FOCUS_FORWARD));
            order.addAll(content.getFocusables(View.FOCUS_FORWARD));
            int i = order.indexOf(f);
            int n = order.size();
            if (n == 0) return true;
            int j = i < 0 ? 0 : i + (code == KeyEvent.KEYCODE_DPAD_DOWN ? 1 : -1);
            // wrap round: past the last button back to the top of the menu, and up from the top to the end
            if (j >= n) {
                j = 0;
                ScrollView page = pageScroll();
                if (page != null) page.smoothScrollTo(0, 0);
            } else if (j < 0) {
                j = n - 1;
            }
            order.get(j).requestFocus();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    /** Auto can switch the theme while this screen is open: rebuild in the new palette. */
    private final DashApp.Listener themeListener = new DashApp.Listener() {
        @Override public void onCarChanged(int code) {
            // the car started to drive (left Park, moved, or raised the camera flag): back to the
            // cluster, and its camera (audit D2). Not with demo data, which drives on its own.
            DashApp app = DashApp.get(HubActivity.this);
            if (drive.startedDriving(app.car) && !app.isDemo()) { finish(); return; }
            if (code == DashApp.THEME_CHANGED && lightBuilt != Style.light) recreate();
            if (code == DashApp.PACKS_CHANGED && tab == CAR_TAB) showTab(CAR_TAB);   // whichever car images line is showing now
            // the car reports its colour (code 9) after the card was built: rebuild it for that colour
            if (tab == CAR_TAB && packCardColour != DashApp.get(HubActivity.this).carColour()) showTab(CAR_TAB);
            // a door, boot or frunk opened: back to the dash. The stock CAN app only holds back its
            // full-screen door picture while the dash's own activity is in front, and the dash shows
            // the open door on its car instead.
            if (code == 15) {
                int doors = DashApp.get(HubActivity.this).car.doors;
                if (doorsSeen >= 0 && doors > 0 && (doors & ~doorsSeen) != 0) finish();
                doorsSeen = doors;
            }
        }
    };
    private final DriveWatch drive = new DriveWatch();
    /** Door bits when settings opened or last changed (-1: not known yet). */
    private int doorsSeen = -1;

    private final android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());

    /** Car model or driving side changed: rebuild the Car tab so Car images shows (and fetches) that set. */
    private final SharedPreferences.OnSharedPreferenceChangeListener sideListener =
            new SharedPreferences.OnSharedPreferenceChangeListener() {
                @Override public void onSharedPreferenceChanged(SharedPreferences sp, String key) {
                    if (!"drive_side".equals(key) && !"car_model".equals(key) && !"car_colour".equals(key)) return;
                    // posted: listeners run in no set order, and the card reads DashApp's cached
                    // settings, which DashApp refreshes in its own listener for this same change
                    main.post(new Runnable() {
                        @Override public void run() { if (tab == CAR_TAB) showTab(CAR_TAB); }
                    });
                }
            };

    @Override protected void onStart() {
        super.onStart();
        DashApp.get(this).addListener(themeListener);
        doorsSeen = DashApp.get(this).car.doors;
        drive.seed(DashApp.get(this).car);
        prefs.registerOnSharedPreferenceChangeListener(sideListener);
    }

    @Override protected void onStop() {
        DashApp.get(this).removeListener(themeListener);
        prefs.unregisterOnSharedPreferenceChangeListener(sideListener);
        super.onStop();
    }

    @Override protected void onDestroy() {
        if (stageRedraw != null && Updater.onStage == stageRedraw) Updater.onStage = null;
        super.onDestroy();
    }

    @Override protected void onResume() {
        super.onResume();
        DashApp.get(this).stockCameraFallback();   // back from Android's Home or overlay screens
        if (textScaleBuilt != Style.textScale) { recreate(); return; }   // text size changed: rebuild at the new size
        if (lightBuilt != Style.light) { recreate(); return; }           // theme changed meanwhile (Auto)
        if (tab == 1 || tab == 2 || tab == CAR_TAB) showTab(tab);   // 2: back from the over-apps switch; 1: CarPlay layout may have changed
        else if (resumePendingUpdate()) {
            // back from the install switch: keep the page, the download shows on its button; but the
            // Home app card (Advanced) may have changed on Android's Home picker meanwhile
            if (tab > UNIT_TAB && homeCardDefault != isDefaultHome()) showTab(tab);
        }
        // back from the uninstaller: logger state (a rebuilt Updates card redraws from Updater.stage)
        else if (tab >= 4) showTab(tab);
    }

    /** The Car tab: car model, driving side, car images, tyres, range. */
    private static final int CAR_TAB = 3;

    private void showTab(int i) {
        // rebuilding the same tab (a download finished, the side changed): keep the scroll position
        ScrollView old = i == tab ? pageScroll() : null;
        final int keepScroll = old != null ? old.getScrollY() : 0;
        tab = i;
        for (int t = 0; t < tabViews.size(); t++) {
            TextView v = tabViews.get(t);
            v.setSelected(t == i);
            int colour = t == i ? 0xffffffff : Style.MUTED;     // white on the blue selected fill
            v.setTextColor(colour);
            if (android.os.Build.VERSION.SDK_INT >= 23)        // icon in the same colour as its label
                v.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(colour));
        }
        content.removeAllViews();
        switch (i) {
            case 0: content.addView(appsGrid()); break;
            // two independent columns (owner, 8 Nov: a short card left a gap beside a tall one)
            // Home app moved to Advanced, start-up volume under the look, CarPlay together on the right (owner, 1 Dec)
            case 1: content.addView(cards(stack(
                    choiceCard("Thème", null, "theme", "auto",
                            new String[]{"auto", "light", "dark"}, new String[]{"Auto", "Clair", "Sombre"}),
                    choiceCard("Taille du texte", null, "text_size", "100",
                            new String[]{"100", "115", "130"}, new String[]{"100%", "115%", "130%"}),
                    choiceCard("Décor de saison", "Neige, feuilles, Noël, Halloween… Animé à l'arrêt, figé en roulant. Discret : le bord des panneaux seulement",
                            SeasonDecor.KEY, SeasonDecor.DEFAULT,
                            new String[]{SeasonDecor.OFF, SeasonDecor.EDGES, SeasonDecor.FULL}, new String[]{"Non", "Discret", "Complet"}),
                    choiceCard("Côté du menu", null, "menu_side", "right",
                            new String[]{"left", "right"}, new String[]{"Gauche", "Droite"}),
                    // the stock CarPlay layout only matters for ZLink: Binnacle's CarPlay draws in the
                    // dash's own window (owner, 8 Nov: the card was out of date with it installed)
                    choiceCard("Volume au démarrage", "Volume du son quand l'écran démarre. La voiture règle le niveau réel",
                            StartupVolume.KEY, StartupVolume.DEFAULT,
                            new String[]{"100", "75", "50", "off"}, new String[]{"100%", "75%", "50%", "Inchangé"}),
                    UnitSetup.installed(this, UnitSetup.XCERTPLAY) ? null : infoCard("Disposition de CarPlay", carplayLayoutText())), stack(
                    choiceCard("Connexion automatique de CarPlay", "Connecte l'iPhone dès que l'écran s'allume, et à chaque coupure",
                            CarPlayAuto.KEY, CarPlayAuto.DEFAULT,
                            new String[]{CarPlayAuto.OFF, CarPlayAuto.BACKGROUND, CarPlayAuto.SHOW},
                            new String[]{"Non", "Masqué", "Afficher"}),
                    UnitSetup.installed(this, UnitSetup.XCERTPLAY)
                            ? switchCard("Carte seule", "Le bouton CarPlay passe aussi par la carte sans icônes (Plans, Waze). CarPlay se reconnecte une fois",
                            DashActivity.MAP_KEY, false) : null,
                    // the stock Bluetooth module's own auto-connect: Binnacle's CarPlay uses Android
                    // Bluetooth and has its own auto-connect above, so only shown without it (owner, 1 Dec)
                    btAutoConnectCard(UnitSetup.installed(this, UnitSetup.XCERTPLAY)),
                    switchCard("Pas de recherche Wi-Fi pendant CarPlay", "Évite les coupures de musique et d'appel loin de la maison", WifiScans.KEY, WifiScans.DEFAULT),
                    // fork guillaume-rbe: no Phone notifications switch, the feature is off for good
                    // Apple Maps' next turn over the centre while CarPlay is hidden (owner, 3 Dec)
                    UnitSetup.installed(this, UnitSetup.XCERTPLAY)
                            ? switchCard("Prochain virage", "Indications de Plans quand CarPlay est masqué", Route.NEXT_TURN_KEY, true) : null,
                    actionCard("Arrêter CarPlay", null,
                            "Arrêter CarPlay", LocalShell.Command.END_CARPLAY)))); break;
            case 2: {
                View camera = frontCameraCard();
                // without the overlay app-op Android blocks the Drive camera while another app is in front
                content.addView(Launch.canOpenOverApps(this) ? cards(camera) : cards(camera, overlayCard()));
            } break;
            // two independent columns: the taller colour card left a gap in a grid row (owner, 1 Dec)
            case CAR_TAB: content.addView(cards(stack(
                    choiceCard("Modèle", null, "car_model", "3",
                            new String[]{"3", "y"}, new String[]{"Model 3", "Model Y"}),
                    carColourCard(),
                    stepperCard("Autonomie estimée à 100 %", "Sert à estimer l'autonomie quand la voiture ne l'envoie pas", "full_range_km", 410, 150, 700, 5, "km")), stack(
                    choiceCard("Côté du volant", null, "drive_side", "lhd",
                            new String[]{"lhd", "rhd"}, new String[]{"Gauche", "Droite"}),
                    choiceCard("Unités", null, "units", "auto",
                            new String[]{"auto", "metric", "imperial"}, new String[]{"Auto", "Kilomètres", "Miles"}),
                    choiceCard("Pression des pneus", null, "tyre_unit", "bar",
                            new String[]{"psi", "bar"}, new String[]{"psi", "bar"}),
                    pairCard("Affichage de l'Autopilot", "autopilot_rainbow", "Normal", "Arc-en-ciel")))); break;
            // its own page (owner, 8 Nov: Advanced was getting crowded), so a support screenshot of
            // this one tab shows everything setup changed and which unit and software it is
            case UNIT_TAB: content.addView(cards(
                    stack(unitSetupCard()),
                    // Repair Bluetooth to car (was Pair with car) top right, not under the long Unit setup list (owner, 3 Dec)
                    // under it, with the other car Bluetooth card (BluetoothKeepOn, owner OK 9 Dec)
                    // also while it is on without Binnacle's CarPlay, so it can always be turned off here
                    stack(UnitSetup.installed(this, UnitSetup.XCERTPLAY) ? pairCarCard() : null,
                            UnitSetup.installed(this, UnitSetup.XCERTPLAY) || prefs.getBoolean(BluetoothKeepOn.KEY, BluetoothKeepOn.DEFAULT)
                                    ? switchCard("Garder le Bluetooth allumé en veille", "Reconnexion plus rapide, pour que la voiture prenne CarPlay en premier", BluetoothKeepOn.KEY, BluetoothKeepOn.DEFAULT) : null,
                            thisUnitCard(), networkAdbCard()))); break;
            // two independent columns: in a two-column grid each row is as tall as its taller cell,
            // which left a gap under the short cards (owner, 8 Nov); developer switches at the bottom
            default: content.addView(cards(
                    // About top left, Updates top right (owner, 8 Nov)
                    // the developer switches under Reset, so both columns fill (owner, 1 Dec)
                    stack(aboutCard(), setupCard(), resetCard(),
                            switchCard("Afficher les données brutes", "Dernières valeurs reçues de la voiture, pour vérifier", "raw_overlay", false),
                            switchCard("Démonstration", "Trajet simulé à la place des données de la voiture", "demo", false)),
                    // where the screenshots go is in the README (owner, 1 Dec: title only)
                    // Home app here: set once, not needed a tap from the dash (owner, 1 Dec)
                    stack(updateCard(), homeCard(), switchCard("Capture d'écran en touchant l'angle en haut à gauche", null, Screenshot.KEY, false),
                            loggerCards()))); break;
        }
        final ScrollView sv = pageScroll();
        if (keepScroll > 0 && sv != null) {
            sv.post(new Runnable() { @Override public void run() { sv.scrollTo(0, keepScroll); } });
        }
    }

    // ---- apps ----

    private View appsGrid() {
        if (apps == null) apps = loadApps();
        GridLayout grid = new GridLayout(this);
        grid.setColumnCount(6);
        for (int i = 0; i < apps.size(); i++) {
            if (i == pinnedCount && pinnedCount > 0 && pinnedCount < apps.size()) grid.addView(divider(), dividerParams());
            Entry e = apps.get(i);
            final Intent intent = e.intent;
            LinearLayout tile = new LinearLayout(this);
            tile.setOrientation(LinearLayout.VERTICAL);
            tile.setGravity(Gravity.CENTER);
            tile.setPadding(dp(6), dp(12), dp(6), dp(10));
            tile.setBackground(bareBackground());   // just icon + name; a shape only when focused / pressed
            tile.setFocusable(true);
            tile.setClickable(true);
            ImageView icon = new ImageView(this);
            icon.setImageDrawable(e.icon);
            tile.addView(icon, new LinearLayout.LayoutParams(dp(54), dp(54)));
            TextView label = text(e.label, 15, Style.FG);
            label.setGravity(Gravity.CENTER);
            label.setSingleLine(true);
            label.setEllipsize(TextUtils.TruncateAt.END);
            label.setPadding(0, dp(8), 0, 0);
            tile.addView(label, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            tile.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (Launch.start(HubActivity.this, new Intent(intent), true)) finish();
                }
            });
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f));
            lp.width = 0;
            lp.height = dp(118);
            lp.setMargins(dp(4), dp(4), dp(4), dp(4));
            grid.addView(tile, lp);
        }
        return scroller(grid);
    }

    private List<Entry> loadApps() {
        PackageManager pm = getPackageManager();
        List<Entry> found = new ArrayList<>();
        boolean stockListed = false;
        boolean hideZlink = Launch.hasXcertplay(this);   // xcertplay replaces it (the owner, 1 Nov); ZLink stays installed
        for (ResolveInfo ri : pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)) {
            String pkg = ri.activityInfo.packageName;
            if (hideZlink && pkg.equals(Launch.ZLINK_PKG)) continue;
            boolean self = getPackageName().equals(pkg);
            String label = self ? "Binnacle" : pkg.startsWith("app.binnacle.logger") || pkg.equals("com.lotech.tesladash") ? "Enregistreur"
                    : String.valueOf(ri.loadLabel(pm));
            if (pkg.equals(Launch.STOCK_DASH.getPackageName())) stockListed = true;
            found.add(new Entry(label, ri.loadIcon(pm),
                    new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                            .setComponent(new ComponentName(pkg, ri.activityInfo.name)), self ? "" : pkg));
        }
        if (!stockListed) {
            try {
                pm.getActivityInfo(Launch.STOCK_DASH, 0);
                found.add(new Entry("Écran d'origine", getDrawable(R.drawable.ic_stock_dash),
                        new Intent(Intent.ACTION_MAIN).setComponent(Launch.STOCK_DASH), Launch.STOCK_DASH.getPackageName()));
            } catch (PackageManager.NameNotFoundException ignored) {}
        } else {
            for (int i = 0; i < found.size(); i++) {      // our own name and icon for it (its own is a generic one)
                Entry e = found.get(i);
                if (e.pkg.equals(Launch.STOCK_DASH.getPackageName()))
                    found.set(i, new Entry("Écran d'origine", getDrawable(R.drawable.ic_stock_dash), e.intent, e.pkg));
            }
        }
        List<Entry> list = new ArrayList<>();
        for (String pin : PINNED) {
            for (int i = 0; i < found.size(); i++) {
                if (found.get(i).pkg.equals(pin)) { list.add(found.remove(i)); break; }
            }
        }
        pinnedCount = list.size();
        Collections.sort(found, new Comparator<Entry>() {
            @Override public int compare(Entry a, Entry b) { return a.label.compareToIgnoreCase(b.label); }
        });
        list.addAll(found);
        return list;
    }

    /** A thin line across the whole grid between the pinned apps and the rest. */
    private View divider() {
        View v = new View(this);
        v.setBackgroundColor(Style.LINE);
        return v;
    }

    private GridLayout.LayoutParams dividerParams() {
        GridLayout.LayoutParams lp = new GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(0, 6, 1f));
        lp.width = 0;
        lp.height = Math.max(1, dp(1));
        lp.setMargins(dp(12), dp(6), dp(12), dp(6));
        return lp;
    }

    /** Grey out a card whose setting has no effect right now (it stays readable). */
    private View enabledIf(boolean enabled, View card) {
        card.setAlpha(enabled ? 1f : 0.4f);
        setEnabledDeep(card, enabled);
        return card;
    }

    private static void setEnabledDeep(View v, boolean enabled) {
        v.setEnabled(enabled);
        v.setFocusable(enabled && v.isClickable());
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) setEnabledDeep(g.getChildAt(i), enabled);
        }
    }

    // ---- setting cards ----

    /** Two columns of cards, scrolling if they don't fit. */
    /** Button height in settings cards (was 52: about half again bigger than needed). */
    private static final int BUTTON_DP = 38;

    private View cards(View... cards) {
        GridLayout grid = new GridLayout(this);
        grid.setColumnCount(2);
        for (View c : cards) {
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f));
            lp.width = 0;
            lp.setMargins(dp(6), dp(6), dp(6), dp(6));
            grid.addView(c, lp);
        }
        if (cards.length % 2 == 1) {              // keep a lone last card half width
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams(GridLayout.spec(GridLayout.UNDEFINED), GridLayout.spec(GridLayout.UNDEFINED, 1f));
            lp.width = 0;
            lp.height = 1;
            grid.addView(new View(this), lp);
        }
        return scroller(grid);
    }

    /** The scrolling page on screen (inside its scroller() frame), or null. */
    private ScrollView pageScroll() {
        View v = content.getChildCount() > 0 ? content.getChildAt(0) : null;
        if (v instanceof FrameLayout && ((FrameLayout) v).getChildCount() > 0) v = ((FrameLayout) v).getChildAt(0);
        return v instanceof ScrollView ? (ScrollView) v : null;
    }

    /**
     * A settings page that shows when there's more below: a scrollbar that never fades, and a
     * "More below" pill at the bottom while the page can still scroll down.
     */
    private View scroller(View page) {
        final ScrollView sv = new ScrollView(this);
        sv.setVerticalScrollBarEnabled(true);
        sv.setScrollbarFadingEnabled(false);
        sv.setScrollBarSize(dp(6));
        // the bar sits in its own gutter at the right edge, clear of the right-hand cards
        sv.setScrollBarStyle(View.SCROLLBARS_OUTSIDE_OVERLAY);
        sv.setPadding(0, 0, dp(16), 0);
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            GradientDrawable thumb = new GradientDrawable();
            thumb.setColor(Style.MUTED);
            thumb.setCornerRadius(dp(3));
            sv.setVerticalScrollbarThumbDrawable(thumb);
        }
        sv.addView(page);
        FrameLayout frame = new FrameLayout(this);
        frame.addView(sv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        final TextView more = text("Suite plus bas  ▾", 15, Style.FG);
        more.setPadding(dp(18), dp(6), dp(18), dp(6));
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(Style.PANEL2);
        pill.setStroke(dp(1), Style.LINE);
        pill.setCornerRadius(dp(16));
        more.setBackground(pill);
        frame.addView(more, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL));
        // only before the first scroll: once you've scrolled you know there's more
        final boolean[] scrolled = {false};
        final Runnable update = new Runnable() {
            @Override public void run() {
                if (sv.getScrollY() > dp(8)) scrolled[0] = true;
                // only when a real amount is hidden, not just the bottom edge of a card
                View page = sv.getChildCount() > 0 ? sv.getChildAt(0) : null;
                int hidden = page == null ? 0 : page.getBottom() - sv.getScrollY() - (sv.getHeight() - sv.getPaddingBottom());
                more.setVisibility(!scrolled[0] && hidden > dp(48) ? View.VISIBLE : View.GONE);
            }
        };
        if (android.os.Build.VERSION.SDK_INT >= 23) {
            sv.setOnScrollChangeListener(new View.OnScrollChangeListener() {
                @Override public void onScrollChange(View v, int x, int y, int ox, int oy) { update.run(); }
            });
        } else {
            sv.getViewTreeObserver().addOnScrollChangedListener(new android.view.ViewTreeObserver.OnScrollChangedListener() {
                @Override public void onScrollChanged() { update.run(); }
            });
        }
        // the wheel moves focus button by button, and ScrollView only scrolls far enough to show the
        // button; show the whole card instead, so its title (which says what the button is) is in view
        final android.view.ViewTreeObserver.OnGlobalFocusChangeListener showCard = new android.view.ViewTreeObserver.OnGlobalFocusChangeListener() {
            @Override public void onGlobalFocusChanged(View oldFocus, View newFocus) {
                // only focus inside this page (an old page's listener may still be registered)
                View card = null, v = newFocus;
                while (v != null && v != sv) {
                    if (v.getTag() == CARD_TAG) card = v;
                    v = v.getParent() instanceof View ? (View) v.getParent() : null;
                }
                if (v != sv || card == null || !sv.isAttachedToWindow()) return;
                final View c = card;
                sv.post(new Runnable() {
                    @Override public void run() {
                        android.graphics.Rect r = new android.graphics.Rect(0, 0, c.getWidth(), c.getHeight());
                        sv.offsetDescendantRectToMyCoords(c, r);
                        int top = r.top - dp(8), bottom = r.bottom + dp(8) - sv.getHeight();
                        if (top < sv.getScrollY()) sv.smoothScrollTo(0, Math.max(0, top));
                        else if (bottom > sv.getScrollY()) sv.smoothScrollTo(0, bottom);
                    }
                });
            }
        };
        sv.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) { v.getViewTreeObserver().addOnGlobalFocusChangeListener(showCard); }
            @Override public void onViewDetachedFromWindow(View v) { v.getViewTreeObserver().removeOnGlobalFocusChangeListener(showCard); }
        });
        sv.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b, int ol, int ot, int or, int ob) { sv.post(update); }
        });
        return frame;
    }

    private LinearLayout card(String title, String summary) {
        LinearLayout card = new LinearLayout(this);
        card.setTag(CARD_TAG);                             // scroller(): bring the whole card into view on focus
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(14), dp(8), dp(14), dp(10));   // compact: most settings above the fold (the owner)
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Style.PANEL);
        bg.setCornerRadius(dp(14));
        bg.setStroke(dp(1), Style.LINE);
        card.setBackground(bg);
        TextView t = text(title, 16, Style.FG);
        if (summary == null) t.setPadding(0, 0, 0, dp(4));
        card.addView(t);
        if (summary != null) {
            TextView s = text(summary, 12, Style.MUTED);
            s.setPadding(0, 0, 0, dp(2));
            card.addView(s);
        }
        return card;
    }

    /** A row of segmented choices (each a big tap target). */
    private View choiceCard(String title, String summary, final String key, String def, final String[] values, String[] labels) {
        LinearLayout card = card(title, summary);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        final List<TextView> buttons = new ArrayList<>();
        String current = prefs.getString(key, def);
        for (int i = 0; i < values.length; i++) {
            final String value = values[i];
            TextView b = chip(labels[i]);
            // one line with a little side room: a long label wrapped and was cut off (owner, 8 Nov)
            b.setSingleLine(true);
            b.setEllipsize(TextUtils.TruncateAt.END);
            b.setPadding(dp(6), 0, dp(6), 0);
            b.setSelected(value.equals(current));
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    prefs.edit().putString(key, value).apply();
                    for (TextView o : buttons) o.setSelected(o == v);
                    // text size: rebuild the whole hub (rail included) at the new size once DashApp has applied it
                    if ("text_size".equals(key)) v.post(new Runnable() {
                        @Override public void run() { if (textScaleBuilt != Style.textScale) recreate(); }
                    });
                    if ("theme".equals(key)) v.post(new Runnable() {     // DashApp applied it: redraw this screen too
                        @Override public void run() { if (lightBuilt != Style.light) recreate(); }
                    });
                    if ("menu_side".equals(key) && ("right".equals(value) != menuRightBuilt)) v.post(new Runnable() {
                        @Override public void run() { recreate(); }
                    });
                }
            });
            buttons.add(b);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(BUTTON_DP), 1);
            lp.setMargins(i == 0 ? 0 : dp(8), 0, 0, 0);
            row.addView(b, lp);
        }
        card.addView(row);
        return card;
    }

    /**
     * Front camera (owner, 1 Dec: the two switches read as unrelated): one choice for the two
     * prefs it always was. In the dash = dash_camera (centre window, on Drive and from the Camera
     * button). Full screen = the stock camera app, opened on Drive (auto_camera) and by the button.
     * Off = nothing on Drive; the button still opens the stock camera app.
     */
    private View frontCameraCard() {
        LinearLayout card = card("Caméra avant", "S'ouvre au passage en D");
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        final List<TextView> buttons = new ArrayList<>();
        final String[] labels = {"Au centre", "Plein écran", "Non"};
        int current = prefs.getBoolean("dash_camera", false) ? 0 : prefs.getBoolean("auto_camera", false) ? 1 : 2;
        for (int i = 0; i < labels.length; i++) {
            final int choice = i;
            TextView b = chip(labels[i]);
            b.setSingleLine(true);
            b.setEllipsize(TextUtils.TruncateAt.END);
            b.setPadding(dp(6), 0, dp(6), 0);
            b.setSelected(i == current);
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    prefs.edit().putBoolean("dash_camera", choice == 0).putBoolean("auto_camera", choice == 1).apply();
                    for (TextView o : buttons) o.setSelected(o == v);
                    // unit setup may have turned the stock camera screen off: it has to come back when
                    // the dash stops showing the camera (Codex; audit #2)
                    if (choice != 0 && stockCameraDisabled()) restoreStockCamera();
                }
            });
            buttons.add(b);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(BUTTON_DP), 1);
            lp.setMargins(i == 0 ? 0 : dp(8), 0, 0, 0);
            row.addView(b, lp);
        }
        card.addView(row);
        return card;
    }

    /** On / off as one big chip. */
    static final String LOGGER_PKG = "app.binnacle.logger", OLD_LOGGER_PKG = "com.lotech.tesladash";

    /**
     * The optional drive logger, a separate developer app installed by hand (never by Binnacle):
     * whether it is installed, an opt-in "start with the dash" switch (off by default), and
     * Uninstall, which opens Android's own uninstall dialog and so wipes its logs. An old
     * location-recording logger, if present, is offered for removal.
     */
    private View loggerCards() {
        List<View> box = new ArrayList<>();
        if (installed(OLD_LOGGER_PKG)) {
            box.add(uninstallCard("Ancien enregistreur trouvé",
                    "Il enregistrait aussi la position. Désinstallez-le pour effacer ses données.", OLD_LOGGER_PKG));
        }
        if (installed(LOGGER_PKG)) {
            box.add(switchCard("Démarrage automatique de l'enregistreur",
                    "S'il est installé : données de la voiture, jamais la position, gardées 7 jours", UnitSetup.LOGGER_AUTOSTART_KEY, false));
            box.add(uninstallCard("Retirer l'enregistreur", "Le désinstaller efface aussi ses données", LOGGER_PKG));
        } else {
            box.add(infoCard("Enregistreur de trajets (facultatif)", "Un outil de mise au point : données de la voiture, jamais la position. "
                    + "Pour l'ajouter : adb install BinnacleLogger.apk "
                    + "depuis github.com/guillaume-rbe/binnacle/releases"));
        }
        return stack(box.toArray(new View[0]));
    }

    private boolean installed(String pkg) {
        try {
            getPackageManager().getPackageInfo(pkg, 0);
            return true;
        } catch (android.content.pm.PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    private View uninstallCard(String title, String summary, final String pkg) {
        LinearLayout card = card(title, summary);
        TextView b = chip("Désinstaller");
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                try {
                    startActivity(new Intent(Intent.ACTION_DELETE, android.net.Uri.parse("package:" + pkg)));
                } catch (RuntimeException e) {
                    Toast.makeText(HubActivity.this, "Impossible d'ouvrir la désinstallation", Toast.LENGTH_SHORT).show();
                }
            }
        });
        card.addView(b, new LinearLayout.LayoutParams(dp(150), dp(BUTTON_DP)));
        return card;
    }

    /**
     * Whether Binnacle is the Home app, and a Set as Default button that opens Android's own Home
     * app picker (an app can't make itself the default). The Advanced tab is rebuilt on return
     * (onResume), so the card shows the new state.
     */
    /** Whether the Home app card last built showed Binnacle as the default Home. */
    private boolean homeCardDefault;

    private View homeCard() {
        final boolean isDefault = isDefaultHome();
        homeCardDefault = isDefault;
        LinearLayout card = card("Écran d'accueil", isDefault ? null : "L'écran d'origine reste installé");
        TextView b = chip(isDefault ? "Par défaut" : "Choisir Binnacle");
        b.setSelected(isDefault);
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { openHomePicker(); }
        });
        card.addView(b, new LinearLayout.LayoutParams(dp(200), dp(BUTTON_DP)));
        return card;
    }

    private boolean isDefaultHome() {
        Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        ResolveInfo ri = getPackageManager().resolveActivity(home, PackageManager.MATCH_DEFAULT_ONLY);
        return ri != null && ri.activityInfo != null && getPackageName().equals(ri.activityInfo.packageName);
    }

    /** Android's Home app setting, else the default-apps screen, else Settings itself. */
    private void openHomePicker() {
        String[] actions = {Settings.ACTION_HOME_SETTINGS, Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS, Settings.ACTION_SETTINGS};
        for (String a : actions) {
            try {
                startActivity(new Intent(a).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                return;
            } catch (RuntimeException ignored) {
                // not on this ROM: try the next
            }
        }
        Toast.makeText(this, "Impossible d'ouvrir le réglage de l'écran d'accueil", Toast.LENGTH_LONG).show();
    }

    /**
     * Reset settings: clears Binnacle's own settings (theme, car model, driving side, ...) and
     * restarts the dash, so the first-start questions come back. Downloaded car images stay.
     * Remove Binnacle: Android's uninstaller for this app; with Binnacle gone the unit falls
     * back to the stock dash, which was never removed. Both ask first.
     */
    /** The setup wizard again (first-start steps; none of them is forced). */
    private View setupCard() {
        LinearLayout card = card("Configuration", null);
        TextView b = chip("Lancer");
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { SetupActivity.start(HubActivity.this); }
        });
        card.addView(b, new LinearLayout.LayoutParams(dp(220), dp(BUTTON_DP)));
        return card;
    }

    private void uninstall() {
        try {
            startActivity(new Intent(Intent.ACTION_DELETE, android.net.Uri.parse("package:" + getPackageName())));
        } catch (RuntimeException e) {
            Toast.makeText(this, "Impossible d'ouvrir la désinstallation", Toast.LENGTH_SHORT).show();
        }
    }

    private View resetCard() {
        LinearLayout card = card("Réinitialiser ou retirer", null);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        TextView reset = chip("Réinitialiser");
        reset.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                BinnacleDialog.show(HubActivity.this, "Réinitialiser les réglages ?",
                        "Les réglages de Binnacle reviennent à ceux du départ et l'affichage redémarre.\nLes images de voiture téléchargées sont gardées.",
                        new String[]{"Annuler", "Réinitialiser"}, true, new BinnacleDialog.Choice() {
                            @Override public void chosen(int index) { if (index == 1) resetSettings(); }
                        });
            }
        });
        TextView remove = chip("Retirer Binnacle");
        remove.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                BinnacleDialog.show(HubActivity.this, "Retirer Binnacle ?",
                        "L'appareil revient à l'écran d'origine, avec sa caméra et ses messages.\n"
                                + "L'appareil se verrouille de nouveau après un redémarrage.",
                        new String[]{"Annuler", "Retirer"}, true, new BinnacleDialog.Choice() {
                            @Override public void chosen(int index) {
                                if (index != 1) return;
                                // undo what only Binnacle replaces (camera, pop-ups), then Android's uninstaller
                                final boolean camera = stockCameraDisabled();
                                new Thread(new Runnable() {
                                    @Override public void run() {
                                        boolean failed = false, adbOn = false, btOff = false;
                                        try { if (camera) UnitSetup.set(UnitSetup.Change.STOCK_CAMERA, false); } catch (Exception e) { failed = true; }
                                        try { UnitSetup.set(UnitSetup.Change.STOCK_TOASTS, false); } catch (Exception ignored) { }
                                        try { UnitSetup.set(UnitSetup.Change.BT_NAME, false); } catch (Exception ignored) { }
                                        // nothing without Binnacle starts them in the background (no-op if not listed or no root)
                                        try { UnitSetup.set(UnitSetup.Change.LOGGER_BACKGROUND, false); } catch (Exception ignored) { }
                                        try { UnitSetup.set(UnitSetup.Change.CARPLAY_BACKGROUND, false); } catch (Exception ignored) { }
                                        // the stock Bluetooth back for ZLink (after the next restart)
                                        try { UnitSetup.restoreStockBt(); } catch (Exception e) { btOff = true; }
                                        // without Binnacle nothing keeps ADB off the Wi-Fi: lock it at the next restart (audit #1).
                                        // No answer at all means ADB isn't on, so nothing is kept on either.
                                        try { UnitSetup.set(UnitSetup.Change.ADB_KEEP, false); }
                                        catch (java.net.ConnectException e) { /* ADB off already */ }
                                        catch (Exception e) { adbOn = UnitSetup.adbKept(); }   // no root: usually never kept
                                        final boolean cameraOff = failed, adbStaysOn = adbOn, stockBtOff = btOff;
                                        runOnUiThread(new Runnable() {
                                            @Override public void run() {
                                                if (stockBtOff && !cameraOff && !adbStaysOn) {
                                                    // ZLink can't connect without it, and nothing in the stock dash turns it back on
                                                    BinnacleDialog.show(HubActivity.this, "Bluetooth d'origine encore coupé",
                                                            "ZLink ne peut pas se connecter sans lui. Solution : docs/UNIT-CHANGES.md.",
                                                            new String[]{"Annuler", "Retirer quand même"}, true, new BinnacleDialog.Choice() {
                                                                @Override public void chosen(int i) { if (i == 1) uninstall(); }
                                                            });
                                                    return;
                                                }
                                                if (!cameraOff && !adbStaysOn) { uninstall(); return; }
                                                // without Binnacle the camera wouldn't open on Drive at all (Codex), and
                                                // ADB kept on would be open to the Wi-Fi after every restart (Codex)
                                                String what = cameraOff && adbStaysOn ? "Caméra d'origine encore coupée, ADB encore actif"
                                                        : cameraOff ? "Caméra d'origine encore coupée" : "ADB encore actif après un redémarrage";
                                                String why = cameraOff && adbStaysOn ? "La caméra ne s'ouvrira pas en D, et l'appareil reste ouvert au Wi-Fi."
                                                        : cameraOff ? "Elle ne s'ouvrira pas en D sans Binnacle." : "L'appareil reste ouvert au Wi-Fi sans Binnacle.";
                                                BinnacleDialog.show(HubActivity.this, what,
                                                        why + " Solution : docs/UNIT-CHANGES.md.",
                                                        new String[]{"Annuler", "Retirer quand même"}, true, new BinnacleDialog.Choice() {
                                                            @Override public void chosen(int i) { if (i == 1) uninstall(); }
                                                        });
                                            }
                                        });
                                    }
                                }, "unit-undo").start();
                            }
                        });
            }
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(BUTTON_DP), 1);
        lp.setMargins(0, 0, dp(12), 0);
        row.addView(reset, lp);
        row.addView(remove, new LinearLayout.LayoutParams(0, dp(BUTTON_DP), 1));
        card.addView(row);
        return card;
    }

    /**
     * True if the stock camera screen was switched off on this unit (docs/UNIT-CHANGES.md): removing
     * Binnacle doesn't switch it back on. Only reads the component's state.
     */
    private boolean stockCameraDisabled() {
        return UnitSetup.stockCameraOff(this);
    }

    /**
     * Clears every setting, then restarts the app at the dash so nothing keeps the old values. The
     * in-dash camera goes off with the rest, so the stock camera screen comes back first, or nothing
     * would open a camera on Drive (audit #2).
     */
    private void resetSettings() {
        if (!stockCameraDisabled()) { clearAndRestart(); return; }
        new Thread(new Runnable() {
            @Override public void run() {
                final boolean ok = UnitSetup.restoreStockCamera(HubActivity.this);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (ok) { clearAndRestart(); return; }
                        BinnacleDialog.show(HubActivity.this, "Caméra d'origine encore coupée",
                                "Elle ne s'ouvrira pas en D après la réinitialisation. Solution : docs/UNIT-CHANGES.md.",
                                new String[]{"Annuler", "Réinitialiser quand même"}, true, new BinnacleDialog.Choice() {
                                    @Override public void chosen(int i) { if (i == 1) clearAndRestart(); }
                                });
                    }
                });
            }
        }, "stock-camera").start();
    }

    private void clearAndRestart() {
        prefs.edit().clear().commit();
        BluetoothKeepOn.clearTrace(this);
        Intent dash = getPackageManager().getLaunchIntentForPackage(getPackageName());
        if (dash != null) startActivity(dash.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK));
        System.exit(0);   // the activity start brings the process back with fresh settings
    }

    /** Two named choices for an on/off setting (off = first label), shown like the other choice cards. */
    private View pairCard(String title, final String key, String offLabel, String onLabel) {
        LinearLayout card = card(title, null);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        boolean on = prefs.getBoolean(key, false);
        final TextView off = chip(offLabel), yes = chip(onLabel);
        off.setSelected(!on);
        yes.setSelected(on);
        View.OnClickListener pick = new View.OnClickListener() {
            @Override public void onClick(View v) {
                prefs.edit().putBoolean(key, v == yes).apply();
                off.setSelected(v == off);
                yes.setSelected(v == yes);
            }
        };
        off.setOnClickListener(pick);
        yes.setOnClickListener(pick);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(BUTTON_DP), 1);
        lp.setMargins(0, 0, dp(12), 0);
        row.addView(off, lp);
        row.addView(yes, new LinearLayout.LayoutParams(0, dp(BUTTON_DP), 1));
        card.addView(row);
        return card;
    }

    private View switchCard(String title, String summary, final String key, boolean def) {
        LinearLayout card = card(title, summary);
        final TextView b = chip(prefs.getBoolean(key, def) ? "Oui" : "Non");
        b.setSelected(prefs.getBoolean(key, def));
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean now = !b.isSelected();
                prefs.edit().putBoolean(key, now).apply();
                b.setSelected(now);
                b.setText(now ? "Oui" : "Non");
                // unit setup may have turned the stock camera screen off: it has to come back when the
                // stock camera is chosen (Codex) or the dash stops showing the camera (audit #2)
                boolean cameraGone = now ? "auto_camera".equals(key) : "dash_camera".equals(key);
                if (cameraGone && stockCameraDisabled()) restoreStockCamera();
                if (UnitSetup.LOGGER_AUTOSTART_KEY.equals(key)) followLoggerAutostart(now);
            }
        });
        card.addView(b, new LinearLayout.LayoutParams(dp(150), dp(BUTTON_DP)));
        return card;
    }

    /**
     * The logger can only start by itself once the unit's power manager allows it (owner, 7 Dec):
     * the switch sets that too, then asks for the restart it needs.
     */
    private void followLoggerAutostart(final boolean on) {
        new Thread(new Runnable() {
            @Override public void run() {
                String err = null;
                boolean changed = false;
                try {
                    changed = UnitSetup.followLoggerAutostart(HubActivity.this);
                } catch (Exception e) {
                    err = e.getMessage();
                }
                final String problem = err;
                final boolean restart = changed;
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || isDestroyed()) return;   // the Hub was closed meanwhile
                        if (problem != null) {
                            if (on) Toast.makeText(HubActivity.this, "Il pourrait ne pas démarrer tout seul : " + problem, Toast.LENGTH_LONG).show();
                        } else if (restart) {
                            confirmRestart();
                        }
                    }
                });
            }
        }, "logger-background").start();
    }

    private void restoreStockCamera() {
        new Thread(new Runnable() {
            @Override public void run() {
                final boolean ok = UnitSetup.restoreStockCamera(HubActivity.this);
                runOnUiThread(new Runnable() {
                    @Override public void run() {
                        if (!ok) Toast.makeText(HubActivity.this,
                                "Caméra d'origine coupée : à remettre dans Applis → Appareil", Toast.LENGTH_LONG).show();
                    }
                });
            }
        }, "stock-camera").start();
    }

    /** − value + for a number kept as a string preference (as the old EditText setting stored it). */
    private View stepperCard(String title, String summary, final String key, int def, final int min, final int max, final int step, final String unit) {
        LinearLayout card = card(title, summary);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        int start;
        try {
            start = Integer.parseInt(prefs.getString(key, String.valueOf(def)).trim());
        } catch (RuntimeException e) {
            start = def;
        }
        final int[] value = {Math.max(min, Math.min(max, start))};
        if (value[0] != start) prefs.edit().putString(key, String.valueOf(value[0])).apply();   // what's shown is what's used
        final TextView shown = text(value[0] + " " + unit, 22, Style.FG);
        shown.setGravity(Gravity.CENTER);
        TextView minus = chip("−"), plus = chip("+");
        View.OnClickListener change = new View.OnClickListener() {
            @Override public void onClick(View v) {
                value[0] = Math.max(min, Math.min(max, value[0] + (v.getTag() == null ? -step : step)));
                prefs.edit().putString(key, String.valueOf(value[0])).apply();
                shown.setText(value[0] + " " + unit);
            }
        };
        plus.setTag("+");
        minus.setOnClickListener(change);
        plus.setOnClickListener(change);
        row.addView(minus, new LinearLayout.LayoutParams(dp(72), dp(BUTTON_DP)));
        row.addView(shown, new LinearLayout.LayoutParams(0, dp(BUTTON_DP), 1));
        row.addView(plus, new LinearLayout.LayoutParams(dp(72), dp(BUTTON_DP)));
        card.addView(row);
        return card;
    }

    /**
     * The unit's own Bluetooth auto-connect switch (same setting as the stock Car settings >
     * Bluetooth switch; local to the unit, never sent to the car). Read and written through
     * LocalShell, since a normal app may not write Settings.System.
     */
    /**
     * Car images for the car's colour (from the car) and the driving side: built in, downloaded,
     * or a Download button that fetches the pack from the project's GitHub release (CarPacks).
     */
    /** The colour as shown: the stock name "silver" is the dark grey paint. */
    private static String colourName(String colour) { 
        switch (colour) {
            case "white": return "blanc";
            case "red": return "rouge";
            case "blue": return "bleu";
            case "black": return "noir";
            default: return "gris foncé";
        }
    }

    /**
     * Car colour for the images: Auto uses what the car reports (shown in the summary), or pick one
     * by hand. A colour that isn't built in shows a Download button under the swatches.
     */
    private View carColourCard() {
        int reported = DashApp.get(this).car.carColour;
        String summary = reported >= 0 && reported < CarPacks.COLOURS.length
                ? "Auto : " + colourName(CarPacks.COLOURS[reported]) + ", d'après la voiture" : "Auto : d'après la voiture (pas encore reçue)";
        LinearLayout card = card("Couleur de la voiture", summary);
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        final String current = prefs.getString("car_colour", "auto");
        final List<View> buttons = new ArrayList<>();
        // Auto first and wider (what most people want), then a swatch per paint, in carcolor order
        String[] values = {"auto", "0", "1", "2", "3", "4"};
        for (int i = 0; i < values.length; i++) {
            final String value = values[i];
            final View b;
            if (i == 0) {
                b = chip("Auto");
            } else {
                b = new View(this);
                b.setFocusable(true);
                b.setClickable(true);
                b.setContentDescription(colourName(CarPacks.COLOURS[i - 1]));
                b.setBackground(swatch(PAINT[i - 1]));
            }
            b.setSelected(value.equals(current));
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    prefs.edit().putString("car_colour", value).apply();
                    for (View o : buttons) o.setSelected(o == v);
                }
            });
            buttons.add(b);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(i == 0 ? 0 : dp(BUTTON_DP), dp(BUTTON_DP), i == 0 ? 1 : 0);
            lp.setMargins(i == 0 ? 0 : dp(10), 0, 0, 0);
            row.addView(b, lp);
        }
        card.addView(row);
        carImages(card);      // the images for that colour, in the same card (owner, 1 Dec)
        return card;
    }

    /** Paint swatches in carcolor order: white, red, blue, black, dark grey (silver). */
    private static final int[] PAINT = {0xfff2f2f0, 0xffb3202a, 0xff1f4f9f, 0xff121314, 0xff4b4f55};

    /** A round-cornered paint swatch: a thin outline at rest, a thick accent ring when chosen or focused. */
    private Drawable swatch(int paint) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_selected}, shape(paint, Style.ACCENT, 12, 4));
        s.addState(new int[]{android.R.attr.state_focused}, shape(paint, Style.ACCENT, 12, 3));
        s.addState(new int[]{}, shape(paint, Style.LINE, 12, 1));
        return s;
    }

    /** The car colour the Car images card was built for (-1: not reported yet). */
    private int packCardColour = Integer.MIN_VALUE;

    /** The car images line (and Download / Remove when they aren't built in), under the colour swatches. */
    private void carImages(final LinearLayout card) {
        final DashApp app = DashApp.get(this);
        int c = app.carColour();
        packCardColour = c;
        if (c < 0) {                                   // not reported yet: don't guess a colour to fetch
            card.addView(imagesLine("Images : en attente de la couleur envoyée par la voiture", 0));
            return;
        }
        final String colour = c >= 0 && c < CarPacks.COLOURS.length ? CarPacks.COLOURS[c] : "silver";
        final String hand = app.artSet();   // the tab rebuilds when the model or side changes
        String what = (app.modelY() ? "Model Y, " : "Model 3, ") + colourName(colour)
                + (hand.endsWith("lhd") ? ", volant à gauche" : ", volant à droite");
        // built in: nothing to do, so a status line and no button (owner, 1 Dec: a "Built in" button did nothing)
        if (CarPacks.bundled(this, hand, colour) && !CarPacks.downloaded(this, hand, colour)) {
            card.addView(imagesLine("Images : " + what, BUILT_IN));
            return;
        }
        card.addView(imagesLine("Images : " + what, 0));
        final TextView b = chip("…");
        final Runnable refresh = new Runnable() {
            @Override public void run() {
                boolean bundled = CarPacks.bundled(HubActivity.this, hand, colour);
                boolean got = CarPacks.downloaded(HubActivity.this, hand, colour);
                boolean busy = CarPacks.downloading(hand, colour);
                b.setEnabled(!busy && (!bundled || got));
                b.setSelected(bundled || got);
                b.setText(busy ? "Téléchargement…" : got ? "Retirer" : bundled ? "Intégrées" : "Télécharger");
            }
        };
        refresh.run();
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (CarPacks.downloaded(HubActivity.this, hand, colour)) {
                    CarPacks.remove(HubActivity.this, hand, colour);
                    DashApp.get(HubActivity.this).reloadArt();
                    refresh.run();
                    return;
                }
                b.setEnabled(false);
                b.setText("Téléchargement…");
                new Thread(new Runnable() {
                    @Override public void run() {
                        String err = null;
                        try {
                            CarPacks.download(HubActivity.this, hand, colour, new CarPacks.Progress() {
                                @Override public void onProgress(final long bytes) {
                                    main.post(new Runnable() {
                                        @Override public void run() { b.setText(Math.max(1, bytes >> 20) + " Mo…"); }
                                    });
                                }
                            });
                        } catch (Exception e) {
                            err = e.getMessage();
                        }
                        final String problem = err;
                        // through the main looper, not the button: the card may be gone by now
                        // (tab changed, settings closed), but the dash must still pick the pack up
                        main.post(new Runnable() {
                            @Override public void run() {
                                if (problem == null) app.reloadArt();
                                else Toast.makeText(app, "Téléchargement impossible : " + problem, Toast.LENGTH_LONG).show();
                                app.notifyChanged(DashApp.PACKS_CHANGED);   // refreshes the card on screen, even a newer one
                            }
                        });
                    }
                }, "car-pack").start();
            }
        });
        card.addView(b, new LinearLayout.LayoutParams(dp(150), dp(BUTTON_DP)));
    }

    private TextView imagesLine(String s, int mark) {
        TextView t = infoLine(s, mark);
        t.setPadding(0, dp(8), 0, dp(4));
        return t;
    }

    /**
     * The stock Bluetooth module's own auto-connect. With Binnacle's CarPlay (Android Bluetooth, its
     * own auto-connect) it is hidden (owner, 1 Dec), except while it is off, so a user who turned it
     * off here can still turn it back on (the dash-local-writes undo rule).
     */
    private View btAutoConnectCard(boolean hideWhileOn) {
        final LinearLayout card = card("Connexion Bluetooth automatique", "Reconnecte le téléphone au réveil de la voiture");
        final TextView b = chip("…");
        b.setEnabled(false);
        if (hideWhileOn) {
            card.setVisibility(View.GONE);
            // shown once the reply says it is off (runShell sets the text "Off")
            b.addTextChangedListener(new android.text.TextWatcher() {
                @Override public void beforeTextChanged(CharSequence t, int st, int c, int a) { }
                @Override public void onTextChanged(CharSequence t, int st, int bf, int c) { }
                @Override public void afterTextChanged(android.text.Editable t) {
                    if (card.getVisibility() == View.GONE && "Non".contentEquals(t)) card.setVisibility(View.VISIBLE);
                }
            });
        }
        runShell(LocalShell.Command.BT_AUTOCONNECT_GET, b, null);
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean now = !b.isSelected();
                runShell(now ? LocalShell.Command.BT_AUTOCONNECT_ON : LocalShell.Command.BT_AUTOCONNECT_OFF, b, now);
            }
        });
        card.addView(b, new LinearLayout.LayoutParams(dp(150), dp(BUTTON_DP)));
        return card;
    }

    /** Runs cmd off the main thread; shows On / Off on b from the reply (a GET) or from `set`. */
    /**
     * LocalShell reaches the unit's own ADB daemon, which is off on a fresh unit (it's turned on
     * once through EngineerMode, see docs/ADB-GUIDE.md): the connection is refused then.
     */
    private static final String NO_ADB = "no network adb";

    private void runShell(final LocalShell.Command cmd, final TextView b, final Boolean set) {
        b.setEnabled(false);
        new Thread(new Runnable() {
            @Override public void run() {
                Boolean on = set;
                String err = null;
                try {
                    String out = LocalShell.run(cmd);
                    if (on == null) on = out.startsWith("true");
                } catch (java.net.ConnectException e) {
                    err = NO_ADB;
                } catch (Exception e) {
                    err = e.getMessage();
                }
                final Boolean shown = on;
                final String problem = err;
                b.post(new Runnable() {
                    @Override public void run() {
                        b.setEnabled(true);
                        if (NO_ADB.equals(problem)) { b.setText("Nécessite l'ADB réseau"); return; }
                        if (problem != null) { b.setText(set == null ? "Lecture impossible" : "Changement impossible"); return; }
                        b.setSelected(shown);
                        b.setText(shown ? "Oui" : "Non");
                    }
                });
            }
        }, "local-shell").start();
    }

    /** After Name the dash Batmobile: an iPhone set up with the old CarPlay names needs to connect again. */
    private void namesChanged() {
        BinnacleDialog.show(this, "Écran renommé",
                "Si CarPlay ne se connecte pas, oubliez la voiture dans les réglages CarPlay de l'iPhone, puis reconnectez-le.",
                new String[]{"OK"}, true, new BinnacleDialog.Choice() {
                    @Override public void chosen(int index) { }
                });
    }

    /** After a Unit setup change that needs a restart: asks, then restarts the unit (owner, 3 Dec). */
    private void confirmRestart() {
        BinnacleDialog.show(this, "Redémarrer l'appareil ?", "Nécessaire pour terminer ce changement.",
                new String[]{"Plus tard", "Redémarrer"}, true, new BinnacleDialog.Choice() {
                    @Override public void chosen(int index) {
                        if (index != 1) {
                            Toast.makeText(HubActivity.this, "Redémarrez l'appareil pour terminer", Toast.LENGTH_LONG).show();
                            return;
                        }
                        // Park only, as for updates: the dash is dark for the whole restart
                        if (DashApp.get(HubActivity.this).car.gear != CarState.GEAR_P) {
                            Toast.makeText(HubActivity.this, "Redémarrez une fois en P", Toast.LENGTH_LONG).show();
                            return;
                        }
                        new Thread(new Runnable() {
                            @Override public void run() {
                                try {
                                    UnitSetup.restart();
                                } catch (final Exception e) {
                                    runOnUiThread(new Runnable() {
                                        @Override public void run() {
                                            Toast.makeText(HubActivity.this, "Redémarrage impossible : " + e.getMessage(), Toast.LENGTH_LONG).show();
                                        }
                                    });
                                }
                            }
                        }, "restart").start();
                    }
                });
    }

    /**
     * Pair with car (owner, 3 Dec: pairing shouldn't need Android's settings): Android's own prompt
     * makes the dash visible to the car for two minutes (BluetoothName.pairIntent), then the user
     * adds it from the car's Bluetooth list. Only with Binnacle's CarPlay, whose Bluetooth (the
     * dash's Android Bluetooth) is the one the car should pair with.
     */
    private View pairCarCard() {
        LinearLayout card = card("Associer le Bluetooth à la voiture", "« Repair Bluetooth to car » dans Ruban LED 1.3");
        TextView b = chip("Associer");
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                android.content.Intent i = BluetoothName.pairIntent();
                if (i == null) Toast.makeText(HubActivity.this, "Activez d'abord le Bluetooth Android dans « Réglages de l'appareil »", Toast.LENGTH_LONG).show();
                else Launch.start(HubActivity.this, i, true);
            }
        });
        card.addView(b, new LinearLayout.LayoutParams(dp(150), dp(BUTTON_DP)));
        return card;
    }

    /**
     * Unit setup (owner, 8 Nov): what setup's "Set up the unit" step changes, each with its state
     * and an On / Off chip (Off is its undo), so a user's unit can be compared with the owner's
     * from a screenshot of this card. UnitSetup holds the pinned commands; this only shows them.
     */
    private View unitSetupCard() {
        final LinearLayout card = card("Réglages de l'appareil", null);
        final TextView state = text("Vérification…", 13, Style.MUTED);
        card.addView(state);
        final LinearLayout rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        card.addView(rows);
        refreshUnitSetup(state, rows);
        return card;
    }

    private void refreshUnitSetup(final TextView state, final LinearLayout rows) {
        new Thread(new Runnable() {
            @Override public void run() {
                final UnitSetup.Status st = UnitSetup.read(HubActivity.this);
                state.post(new Runnable() {
                    @Override public void run() { showUnitSetup(st, state, rows); }
                });
            }
        }, "unit-status").start();
    }

    private void showUnitSetup(UnitSetup.Status st, final TextView state, final LinearLayout rows) {
        rows.removeAllViews();
        if (!st.reachable) {
            state.setText(st.problem != null ? "Lecture impossible : " + st.problem : "Verrouillé. Lancez la configuration pour déverrouiller");
            state.setTextColor(Style.WARN);
        } else if (st.openToWifi && !st.root) {
            // the firewall needs root; without it the unlock ends at the next restart unless it is kept (issue #90)
            state.setText(st.isOn(UnitSetup.Change.ADB_KEEP)
                    ? "Ouvert au Wi-Fi, même après un redémarrage : appareil sans accès root"
                    : "Déverrouillé, mais ouvert au Wi-Fi jusqu'au redémarrage : appareil sans accès root");
            state.setTextColor(Style.WARN);
        } else if (st.openToWifi) {
            // the unit answers, but the rule keeping ADB off the Wi-Fi didn't go in
            state.setText("Déverrouillé, mais ouvert au Wi-Fi. Mettez « Garder l'appareil déverrouillé » sur Non et redémarrez");
            state.setTextColor(Style.WARN);
        } else if (st.isOn(UnitSetup.Change.ADB_KEEP) && !Launch.isDefaultHome(this)) {
            // the rule goes in when the dash starts; without Binnacle as Home it may not start at boot
            state.setText("Déverrouillé, mais ouvert au Wi-Fi après un redémarrage : mettez Binnacle en écran d'accueil");
            state.setTextColor(Style.WARN);
        } else {
            state.setText("✓  Déverrouillé");
            state.setTextColor(Style.GOOD);
        }
        for (final UnitSetup.Change ch : UnitSetup.Change.values()) {
            if (!ch.applies(this)) continue;
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(8), 0, 0);
            boolean on = st.isOn(ch);
            LinearLayout label = new LinearLayout(this);
            label.setOrientation(LinearLayout.VERTICAL);
            // the switch says whether it's on; no tick as well (owner, 1 Dec: a tick and an On read as two things)
            label.addView(text(ch.title, 14, Style.FG));
            if (ch.blocked(st)) label.addView(text("Nécessite l'accès root, absent sur cet appareil", 12, Style.MUTED));
            else if (ch.untested()) label.addView(text("Pas encore testé sur le logiciel de cet appareil", 12, Style.MUTED));
            row.addView(label, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            final TextView b = chip(on ? "Oui" : "Non");
            b.setSelected(on);
            // BT_NAME needs no shell (on == null), so it works without the unit's ADB too
            b.setEnabled((st.reachable || ch.on == null) && !ch.blocked(st));
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    final boolean want = !b.isSelected();
                    if (want && ch == UnitSetup.Change.STOCK_CAMERA && !UnitSetup.dashTakesOverCamera(HubActivity.this)) {
                        // nothing would open a camera on Drive
                        Toast.makeText(HubActivity.this, "Il faut la caméra dans Binnacle, Binnacle en écran d'accueil et l'affichage par-dessus les autres applis", Toast.LENGTH_LONG).show();
                        return;
                    }
                    b.setEnabled(false);
                    b.setText("En cours…");
                    new Thread(new Runnable() {
                        @Override public void run() {
                            String err = null;
                            try {
                                UnitSetup.set(ch, want);
                            } catch (Exception e) {
                                err = e.getMessage();
                            }
                            final String problem = err;
                            b.post(new Runnable() {
                                @Override public void run() {
                                    if (problem != null) Toast.makeText(HubActivity.this, "Changement impossible : " + problem, Toast.LENGTH_LONG).show();
                                    else if (ch.needsRestart) confirmRestart();
                                    else if (ch == UnitSetup.Change.BT_NAME) namesChanged();
                                    refreshUnitSetup(state, rows);
                                }
                            });
                        }
                    }, "unit-setup").start();
                }
            });
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(80), dp(34));
            blp.leftMargin = dp(12);
            row.addView(b, blp);
            rows.addView(row);
        }
    }

    /**
     * This unit (owner, 8 Nov; one card with the CAN app, storage and memory, 1 Dec): the versions a
     * user is asked for in docs/COMPATIBILITY.md, read from Android only (no serial numbers).
     * Software = the stock CarSetUp screen's System version. The CAN app build (17 Nov audit #8):
     * one Binnacle wasn't tested with gets car data only after Allow, remembered for that version
     * (CanAppCheck).
     */
    private View thisUnitCard() {
        final LinearLayout card = card("Cet appareil", null);
        card.addView(infoLine("Logiciel " + UnitSetup.software(), UnitSetup.testedSoftware() ? TESTED : NOT_TESTED));
        card.addView(infoLine(androidVersion(), 0));
        String carplay = UnitSetup.installed(this, UnitSetup.XCERTPLAY) ? versionOf(UnitSetup.XCERTPLAY) : "non installé";
        card.addView(infoLine("Binnacle " + versionName() + " · CarPlay " + carplay, 0));
        final String version = CanAppCheck.version(this);
        if (version != null) {
            boolean allowed = CanAppCheck.allowed(this, prefs);
            final TextView can = infoLine("Appli CAN " + version,
                    CanAppCheck.known(version) ? TESTED : allowed ? ALLOWED : NOT_TESTED);
            card.addView(can);
            if (!allowed) {
                final TextView note = text("Les données de la voiture arrivent après l'autorisation", 12, Style.MUTED);
                card.addView(note);
                final TextView b = chip("Autoriser");
                b.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        prefs.edit().putString(CanAppCheck.ALLOWED_KEY, version).apply();   // DashApp subscribes
                        b.setEnabled(false);
                        b.setText("Autorisé");
                        can.setText(infoText("Appli CAN " + version, ALLOWED));
                        note.setVisibility(View.GONE);
                    }
                });
                card.addView(b, new LinearLayout.LayoutParams(dp(150), dp(BUTTON_DP)));
            }
        }
        card.addView(infoLine("Stockage " + storage(), 0));
        card.addView(infoLine("Mémoire " + memory(), 0));
        return card;
    }

    /** A This unit line's mark: none, tested with Binnacle, allowed by the user, or not tested. */
    private static final int TESTED = 1, ALLOWED = 2, NOT_TESTED = 3, BUILT_IN = 4;

    private TextView infoLine(String s, int mark) {
        TextView t = text("", 13, Style.MUTED);
        t.setText(infoText(s, mark));
        return t;
    }

    /** The line, then its mark in colour: "✓ Tested" (green), "✓ Allowed by you", "Not tested yet" (amber). */
    private CharSequence infoText(String s, int mark) {
        if (mark == 0) return s;
        String tag = mark == TESTED ? "✓ Testé" : mark == ALLOWED ? "✓ Autorisé par vous" : mark == BUILT_IN ? "✓ Intégrées" : "Pas encore testé";
        int colour = mark == TESTED || mark == BUILT_IN ? Style.GOOD : mark == ALLOWED ? Style.FG : Style.WARN;
        android.text.SpannableString sp = new android.text.SpannableString(s + "  " + tag);
        sp.setSpan(new android.text.style.ForegroundColorSpan(colour), s.length() + 2, sp.length(), 0);
        return sp;
    }

    private String versionOf(String pkg) {
        try {
            return getPackageManager().getPackageInfo(pkg, 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "";
        }
    }

    /**
     * Network ADB (owner, 8 Nov): off by default, so the unit's ADB is reachable only from the unit
     * itself (AdbFirewall); on lets a computer on the same Wi-Fi connect, for working on the unit.
     */
    private View networkAdbCard() {
        LinearLayout card = card("ADB réseau", "Permet à un ordinateur du Wi-Fi de piloter l'appareil");
        final TextView b = chip(prefs.getBoolean(AdbFirewall.KEY, AdbFirewall.DEFAULT) ? "Oui" : "Non");
        b.setSelected(prefs.getBoolean(AdbFirewall.KEY, AdbFirewall.DEFAULT));
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean now = !b.isSelected();
                prefs.edit().putBoolean(AdbFirewall.KEY, now).apply();
                final java.util.concurrent.Future<?> done = AdbFirewall.apply(prefs);
                // once it has run, show the Unit page again so a failed rule is warned about (Codex)
                new Thread(new Runnable() {
                    @Override public void run() {
                        try { done.get(15, java.util.concurrent.TimeUnit.SECONDS); } catch (Exception ignored) { }
                        runOnUiThread(new Runnable() {
                            @Override public void run() { if (tab == UNIT_TAB && !isFinishing()) showTab(UNIT_TAB); }
                        });
                    }
                }, "adb-firewall-wait").start();
                b.setSelected(now);
                b.setText(now ? "Oui" : "Non");
            }
        });
        card.addView(b, new LinearLayout.LayoutParams(dp(150), dp(BUTTON_DP)));
        return card;
    }

    /** A card with one button that runs a fixed LocalShell command off the main thread. */
    private View actionCard(String title, String summary, String label, final LocalShell.Command cmd) {
        LinearLayout card = card(title, summary);
        final TextView b = chip(label);
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                b.setEnabled(false);
                b.setText("En cours…");
                // xcertplay stops first: Wi-Fi off and on alone looks like a dropped link, and it
                // reconnected at once (owner, 13 Nov)
                if (cmd == LocalShell.Command.END_CARPLAY) DashApp.get(HubActivity.this).endCarPlaySession();
                new Thread(new Runnable() {
                    @Override public void run() {
                        String result;
                        try {
                            LocalShell.run(cmd);
                            result = "Terminé";
                        } catch (java.net.ConnectException e) {
                            // a fresh unit has no network ADB: for End CarPlay, Android's Wi-Fi screen does
                            // the same job by hand (Wi-Fi off and on)
                            result = cmd == LocalShell.Command.END_CARPLAY ? "Coupez puis remettez le Wi-Fi" : "Nécessite l'ADB réseau";
                            if (cmd == LocalShell.Command.END_CARPLAY) b.post(new Runnable() {
                                @Override public void run() {
                                    try {
                                        startActivity(new Intent(Settings.ACTION_WIFI_SETTINGS));
                                    } catch (RuntimeException ignored) {
                                        // no Wi-Fi screen: the label says what to do
                                    }
                                }
                            });
                        } catch (Exception e) {
                            result = "Impossible : " + e.getMessage();
                        }
                        final String shown = result;
                        b.post(new Runnable() {
                            @Override public void run() {
                                b.setText(shown);
                                b.setEnabled(true);
                            }
                        });
                    }
                }, "local-shell").start();
            }
        });
        card.addView(b, new LinearLayout.LayoutParams(-1, dp(BUTTON_DP)));
        return card;
    }

    /**
     * Android's "Display over other apps" for Binnacle is off: the camera can't open on Drive over
     * CarPlay or another app, and the dash can't reopen itself after an update. The button opens
     * Android's own switch for Binnacle (owner, 8 Nov: the card only showed an adb command); the
     * Camera tab rebuilds on return, so the card goes once it is on.
     */
    private View overlayCard() {
        LinearLayout card = card("Autoriser par-dessus les autres applis", "Pour que la caméra s'ouvre par-dessus CarPlay");
        TextView b = chip("Autoriser");
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Launch.overAppsSetting(HubActivity.this);
            }
        });
        card.addView(b, new LinearLayout.LayoutParams(dp(150), dp(BUTTON_DP)));
        return card;
    }

    /**
     * Text-only card. Focusable, with an accent outline when focused, so the steering wheel can
     * reach it (and the page scrolls to it) even though it has no buttons.
     */
    private View infoCard(String title, String body) {
        LinearLayout card = card(title, body);
        card.setFocusable(true);
        StateListDrawable bg = new StateListDrawable();
        bg.addState(new int[]{android.R.attr.state_focused}, shape(Style.PANEL, Style.ACCENT, 14, 3));
        bg.addState(new int[]{}, card.getBackground());
        card.setBackground(bg);
        return card;
    }

    /**
     * Updates: checks this project's latest GitHub release on a tap (never by itself) and, if it is
     * newer, downloads it into Android's installer, which asks before it installs (Updater). One
     * button and one question for the whole release (owner, 8 Nov): Binnacle's CarPlay app goes
     * first when it is installed and older, then the dash, which restarts. The button shows each
     * step, including while Android's own screens are up (owner, 17 Nov). Only in Park.
     */
    private View updateCard() {
        // Play Protect: Google's scan prompt on apps from outside the Play Store (owner, 8 Nov)
        LinearLayout card = card("Mises à jour", "Binnacle " + versionName() + " · vérifiées sur GitHub en Wi-Fi\n"
                + "Si Google Play Protect demande, touchez Installer quand même");
        final TextView b = chip("Vérifier");
        b.setOnClickListener(new View.OnClickListener() {
            // every tap reads the release info again: a release published since the last check
            // would otherwise fail its checksum on every retry
            @Override public void onClick(View v) { check(b); }
        });
        // the card's width, not a fixed one: 340 dp ran past the card's right edge (car, 1 Dec)
        card.addView(b, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(BUTTON_DP)));
        // download progress (owner, 8 Nov: a counting number alone was hard to read)
        final ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        bar.setProgressTintList(android.content.res.ColorStateList.valueOf(Style.ACCENT));
        bar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(Style.LINE));
        bar.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(Style.ACCENT));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(10));
        blp.topMargin = dp(8);
        card.addView(bar, blp);
        updateButton = b;
        // the card follows Updater's stage, so a rebuilt card (or the dash's part, started by
        // Updater after CarPlay installed) still shows where the update is
        Runnable redraw = new Runnable() {
            @Override public void run() {
                if (updateButton != b) return;   // an older card
                String stage = Updater.stage;
                if (stage == null) {
                    b.setEnabled(true);
                    b.setText(offered == null ? "Vérifier"
                            : needsUpdate(offered) ? "Installer la " + offered.versionName : "À jour");
                    bar.setVisibility(View.GONE);
                    return;
                }
                b.setText(stage);
                // while Android's screen is up the button stays live: if it was left without an
                // answer (Home pressed), a tap offers the update again
                b.setEnabled(Updater.stageProgress < 0);
                bar.setIndeterminate(Updater.stageProgress < 0);
                if (Updater.stageProgress >= 0) bar.setProgress(Updater.stageProgress);
                bar.setVisibility(View.VISIBLE);
            }
        };
        stageRedraw = redraw;
        Updater.onStage = redraw;
        redraw.run();
        return card;
    }

    /** This screen's Updates card redraw, cleared from Updater when the screen goes. */
    private Runnable stageRedraw;

    /** The release found by the last check (kept while the screen is rebuilt). */
    private static Updater.Release offered;

    /** True if the release is newer than the dash or than the installed CarPlay app. */
    private boolean needsUpdate(Updater.Release r) {
        return r.versionCode > Updater.installedCode(this) || carplayNeedsUpdate(r);
    }

    private boolean carplayNeedsUpdate(Updater.Release r) {
        int cpHave = Updater.installedCode(this, true);
        return r.carplay != null && cpHave > 0 && r.carplay.versionCode > cpHave;
    }

    /** Reads the latest release's info, then asks if it is newer. */
    private void check(final TextView b) {
        b.setEnabled(false);
        b.setText("Vérification…");
        new Thread(new Runnable() {
            @Override public void run() {
                Updater.Release found = null;
                String err = null;
                try {
                    found = Updater.check();
                } catch (Exception e) {
                    err = e.getMessage();
                }
                final Updater.Release r = found;
                final String problem = err;
                main.post(new Runnable() {
                    @Override public void run() {
                        if (isFinishing() || isDestroyed()) {   // left (or rebuilt) meanwhile: keep the result only
                            if (r != null) offered = r;
                            return;
                        }
                        if (r == null) {
                            Toast.makeText(HubActivity.this, "Vérification impossible : " + problem
                                    + "\nL'écran est-il connecté au Wi-Fi ?", Toast.LENGTH_LONG).show();
                        } else {
                            offered = r;
                        }
                        if (Updater.onStage != null) Updater.onStage.run();
                        if (r != null && needsUpdate(r)) offerUpdate(r);
                    }
                });
            }
        }, "update-check").start();
    }

    /**
     * One question for the whole release (owner, 8 Nov), then CarPlay first if it is older (the
     * dash keeps running) and the dash last (it restarts and reopens). Android still shows its own
     * install screen for each package, so the question says so (owner, 17 Nov).
     */
    private void offerUpdate(final Updater.Release r) {
        boolean dash = r.versionCode > Updater.installedCode(this);
        boolean carplay = carplayNeedsUpdate(r);
        String body = dash && carplay ? "Android demande deux fois : CarPlay d'abord, puis Binnacle."
                : carplay ? "Ceci met CarPlay à jour." : "Le détail est sur la page de la version.";
        BinnacleDialog.show(this, "Passer Binnacle en " + r.versionName + " ?", body,
                new String[]{"Pas maintenant", "Installer"}, true, new BinnacleDialog.Choice() {
                    @Override public void chosen(int index) {
                        if (index == 1) beginUpdate(r);
                    }
                });
    }

    /** The release's parts in order: CarPlay (if installed and older), then the dash (if newer). */
    private void beginUpdate(Updater.Release r) {
        boolean dash = r.versionCode > Updater.installedCode(this);
        boolean carplay = carplayNeedsUpdate(r);
        if (carplay) startUpdate(r, true, dash);
        else if (dash) startUpdate(r, false, false);
    }

    /**
     * An update waiting on Android's "Install unknown apps" switch; it resumes on return (onResume).
     * Static so it outlives this screen being rebuilt meanwhile (theme or text size changed).
     */
    private static Updater.Release pendingUpdate;
    private static boolean pendingCarplay, pendingDashNext;
    /** The Updates card's button on screen now; set by updateCard(). */
    private TextView updateButton;

    /** Back from Android's install switch: carry on with the update if it is now on. True if one was waiting. */
    private boolean resumePendingUpdate() {
        final Updater.Release r = pendingUpdate;
        if (r == null || updateButton == null) return false;
        pendingUpdate = null;
        if (!Updater.allowedToInstall(this)) return true;
        startUpdate(r, pendingCarplay, pendingDashNext);
        return true;
    }

    private void startUpdate(Updater.Release r, boolean carplay, boolean dashNext) {
        DashApp app = DashApp.get(this);
        if (Updater.installing()) return;   // a download is already running
        if (!Updater.allowedToInstall(this)) {
            // straight to Android's switch (owner, 8 Nov: fewer stops); the update carries on by
            // itself on return (onResume), so no second tap and the page keeps its place
            pendingUpdate = r;
            pendingCarplay = carplay;
            pendingDashNext = dashNext;
            Toast.makeText(this, "Activez « Autoriser cette source », puis revenez", Toast.LENGTH_LONG).show();
            try {
                startActivity(new Intent("android.settings.MANAGE_UNKNOWN_APP_SOURCES",
                        android.net.Uri.parse("package:" + getPackageName())));
            } catch (RuntimeException e) {
                pendingUpdate = null;
                Toast.makeText(HubActivity.this, "Réglage introuvable : Paramètres Android → Applis → Binnacle → Installer des applis inconnues",
                        Toast.LENGTH_LONG).show();
            }
            return;
        }
        Updater.start(this, r, carplay, dashNext, false);
    }

    /** About: who made it and where it lives; the button opens the full About pop-up. */
    private View aboutCard() {
        LinearLayout card = card("À propos", "Binnacle " + versionName() + " · Créé par Lotech");
        TextView b = chip("À propos de Binnacle");
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { showAbout(); }
        });
        card.addView(b, new LinearLayout.LayoutParams(dp(220), dp(BUTTON_DP)));
        return card;
    }

    private String versionName() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "";
        }
    }

    /**
     * About pop-up: the app, this unit (read from Android only: nothing is asked of the car or the
     * MCU, and no serial numbers are shown) and the 3D model credits.
     */
    private void showAbout() {
        DashApp app = DashApp.get(this);
        String installed = "";
        try {
            long t = getPackageManager().getPackageInfo(getPackageName(), 0).lastUpdateTime;
            installed = ", installée le " + new java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.FRANCE).format(new java.util.Date(t));
        } catch (PackageManager.NameNotFoundException ignored) {
            // no date
        }
        android.util.DisplayMetrics dm = getResources().getDisplayMetrics();
        String feed = app.feedProblem() == null ? "reçues" : app.feedProblem();
        String logger = !app.loggerInstalled() ? "non installé" : app.loggerRecording() ? "installé, enregistre" : "installé";
        String app1 = "Créé par Lotech, version de guillaume-rbe\n"
                + "github.com/guillaume-rbe/binnacle\n"
                + "Il écoute seulement la voiture et ne lui envoie jamais rien.\n\n"
                + "Modèles 3D (CC BY 4.0, modifiés)\n"
                + "Model 3 : « Tesla 2018 Model 3 » par Ameer Studio\n"
                + "Model Y : « 2021 Tesla Model Y » par tonielpro520";
        String unit = androidVersion() + "\n"
                + "Firmware " + android.os.Build.DISPLAY.replace(" release-keys", "") + "\n"
                + "Carte " + android.os.Build.BOARD + " · écran " + dm.widthPixels + " × " + dm.heightPixels + ", " + dm.densityDpi + " dpi\n"
                + "Mémoire " + memory() + "\n"
                + "Stockage " + storage() + "\n"
                + "GPS " + app.compass().summary() + "\n"
                + "Données de la voiture : " + feed + "\n"
                + "Enregistreur : " + logger;

        final android.app.Dialog d = new android.app.Dialog(this);
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(26), dp(18), dp(18), dp(22));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Style.PANEL);
        bg.setStroke(dp(1), Style.LINE);
        bg.setCornerRadius(dp(22));
        box.setBackground(bg);

        // header: icon, name and version, and an X that starts focused so one wheel press closes it
        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        android.widget.ImageView icon = new android.widget.ImageView(this);
        icon.setImageResource(R.drawable.ic_launcher);
        head.addView(icon, new LinearLayout.LayoutParams(dp(52), dp(52)));
        LinearLayout names = new LinearLayout(this);
        names.setOrientation(LinearLayout.VERTICAL);
        names.setPadding(dp(14), 0, 0, 0);
        TextView title = text("Binnacle", 22, Style.FG);
        title.setTypeface(Style.DISPLAY);
        names.addView(title);
        names.addView(text("Version " + versionName() + installed, 13, Style.MUTED));
        head.addView(names, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        TextView close = chip("✕");
        close.setContentDescription("Fermer");
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) { d.dismiss(); }
        });
        head.addView(close, new LinearLayout.LayoutParams(dp(52), dp(52)));
        box.addView(head);

        // two columns: the app on the left, this unit on the right
        LinearLayout cols = new LinearLayout(this);
        cols.setOrientation(LinearLayout.HORIZONTAL);
        cols.setPadding(0, dp(14), 0, 0);
        cols.addView(aboutColumn("Binnacle", app1), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        View gap = new View(this);
        cols.addView(gap, new LinearLayout.LayoutParams(dp(24), 1));
        cols.addView(aboutColumn("Cet appareil", unit), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        box.addView(cols);

        // the X is the only thing to press, so the wheel's OK closes straight away (no focus step first)
        d.setOnKeyListener(new android.content.DialogInterface.OnKeyListener() {
            @Override public boolean onKey(android.content.DialogInterface di, int code, KeyEvent e) {
                if (code != KeyEvent.KEYCODE_ENTER && code != KeyEvent.KEYCODE_DPAD_CENTER) return false;
                if (e.getAction() == KeyEvent.ACTION_UP) d.dismiss();
                return true;
            }
        });
        d.setContentView(box);
        android.view.Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(0x00000000));
            w.setLayout(dp(860), ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setDimAmount(0.55f);
        }
        d.show();
        close.requestFocus();
    }

    /** RAM in use of the total, from Android's memory info. */
    private String memory() {
        android.app.ActivityManager am = (android.app.ActivityManager) getSystemService(ACTIVITY_SERVICE);
        if (am == null) return "inconnu";
        android.app.ActivityManager.MemoryInfo mi = new android.app.ActivityManager.MemoryInfo();
        am.getMemoryInfo(mi);
        return android.text.format.Formatter.formatShortFileSize(this, mi.totalMem - mi.availMem) + " utilisés sur "
                + android.text.format.Formatter.formatShortFileSize(this, mi.totalMem);
    }

    /** Internal storage (the data partition) in use of its size. */
    private String storage() {
        try {
            android.os.StatFs fs = new android.os.StatFs(android.os.Environment.getDataDirectory().getPath());
            long total = fs.getTotalBytes(), free = fs.getAvailableBytes();
            return android.text.format.Formatter.formatShortFileSize(this, total - free) + " utilisés sur "
                    + android.text.format.Formatter.formatShortFileSize(this, total);
        } catch (RuntimeException e) {
            return "inconnu";
        }
    }

    private View aboutColumn(String heading, String body) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(text(heading, 15, Style.FG));
        TextView t = text(body, 13, Style.MUTED);
        t.setPadding(0, dp(4), 0, 0);
        col.addView(t);
        return col;
    }

    /**
     * The real Android version from the API level: this unit's firmware calls itself 12 (RELEASE)
     * but is API 29, which is Android 10.
     */
    private static String androidVersion() {
        int api = android.os.Build.VERSION.SDK_INT;
        String[] names = {"8", "8.1", "9", "10", "11", "12", "12L", "13", "14", "15"};   // API 26..35
        String real = api >= 26 && api - 26 < names.length ? names[api - 26] : "API " + api;
        String label = android.os.Build.VERSION.RELEASE;
        return "Android " + real + " (API " + api + ")" + (label.equals(real) ? "" : ", affiché " + label);
    }

    /** Cards one under another in a single grid cell, with the same gap as between grid cells. */
    private View stack(View... cards) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        for (View card : cards) {
            if (card == null) continue;   // a card that doesn't apply here (e.g. CarPlay layout with Binnacle's CarPlay)
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.setMargins(0, box.getChildCount() == 0 ? 0 : dp(12), 0, 0);
            box.addView(card, lp);
        }
        return box;
    }

    private String carplayLayoutText() {
        String now = StockScreens.carplayLayout(this);
        return (now == null ? "Actuelle : inconnue" : "Actuelle : " + now)
                + ". Conseillée : CarPlay à gauche, donc la vitesse à droite"
                + " (ou pleine largeur). À changer dans l'écran d'origine : Settings, Screen display mode ; l'appareil redémarre.";
    }

    // ---- building blocks ----

    private TextView tabButton(String label) {
        TextView t = text(label, 20, Style.MUTED);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setPadding(dp(16), 0, dp(12), 0);
        t.setFocusable(true);
        t.setClickable(true);
        t.setBackground(states(Style.PANEL, 0xff1f5b80, Style.LINE, 10));   // selected: the same blue as a selected button
        return t;
    }

    private LinearLayout.LayoutParams tabParams() {
        // seven rows (Back + six tabs) at 44 + 3 dp fit the unit's 360 dp height with the rail padding
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(44));
        lp.setMargins(0, 0, 0, dp(3));
        return lp;
    }

    private TextView chip(String label) {
        TextView b = text(label, 15, Style.FG);
        b.setGravity(Gravity.CENTER);
        b.setFocusable(true);
        b.setClickable(true);
        b.setBackground(states(Style.PANEL2, 0xff1f5b80, Style.LINE, 12));
        // white on the blue selected fill in both themes (the light theme's dark text was unreadable on it)
        b.setTextColor(new android.content.res.ColorStateList(
                new int[][]{{android.R.attr.state_selected}, {}}, new int[]{0xffffffff, Style.FG}));
        return b;
    }

    /** No tile at rest; an accent outline when the wheel focuses it, a light fill while pressed. */
    private Drawable bareBackground() {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused, android.R.attr.state_pressed}, shape(Style.PANEL2, Style.ACCENT, 14, 3));
        s.addState(new int[]{android.R.attr.state_focused}, shape(0x00000000, Style.ACCENT, 14, 3));
        s.addState(new int[]{android.R.attr.state_pressed}, shape(Style.PANEL2, 0, 14, 0));
        s.addState(new int[]{}, new android.graphics.drawable.ColorDrawable(0x00000000));
        return s;
    }

    /** Rounded background: normal / selected / pressed fills, and an accent outline when focused. */
    private Drawable states(int normal, int selected, int pressed, int radiusDp) {
        StateListDrawable s = new StateListDrawable();
        // focus is an outline only, so a focused chip never looks like the chosen one
        s.addState(new int[]{android.R.attr.state_focused, android.R.attr.state_selected}, shape(selected, Style.ACCENT, radiusDp, 3));
        s.addState(new int[]{android.R.attr.state_focused}, shape(normal, Style.ACCENT, radiusDp, 3));
        s.addState(new int[]{android.R.attr.state_pressed}, shape(pressed, 0, radiusDp, 0));
        s.addState(new int[]{android.R.attr.state_selected}, shape(selected, 0, radiusDp, 0));
        s.addState(new int[]{}, shape(normal, Style.LINE, radiusDp, 1));
        return s;
    }

    private GradientDrawable shape(int fill, int stroke, int radiusDp, int strokeDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radiusDp));
        if (strokeDp > 0) g.setStroke(dp(strokeDp), stroke);
        return g;
    }

    private TextView text(String s, float sp, int colour) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextColor(colour);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp * Style.textScale);
        return t;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
