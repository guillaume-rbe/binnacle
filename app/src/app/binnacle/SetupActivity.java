package app.binnacle;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Bundle;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.InputStream;
import java.util.ArrayList;

/**
 * Setup wizard: shown on first start, and again from Advanced → Run setup. One step per screen,
 * each with a clear choice or Not now, so nothing here is forced and every step can be changed
 * later in settings:
 * <ol>
 *   <li>welcome;</li>
 *   <li>your car: model (with a picture of each), driving side, colour;</li>
 *   <li>make Binnacle the Home app (Android's own Home picker: an app can't make itself the default);</li>
 *   <li>compass: location permission;</li>
 *   <li>camera in the dash: camera permission;</li>
 *   <li>done.</li>
 * </ol>
 * Only Binnacle's own settings and Android permission prompts: nothing is sent to the car.
 */
public final class SetupActivity extends Activity {
    static final String DONE_KEY = "setup_done";
    /** The step to come back to if the wizard was closed under us (Android's Home picker). */
    private static final String STEP_KEY = "setup_step";
    /** The compass step's place. */
    private static final int COMPASS = 3;
    private static final int REQ_LOCATION = 11, REQ_CAMERA = 12;
    private static final int STEPS = 7;
    private static final int BUTTON_DP = 52;
    /** Paint swatches in carcolor order: white, red, blue, black, dark grey (silver). */
    private static final int[] PAINT = {0xfff2f2f0, 0xffb3202a, 0xff1f4f9f, 0xff121314, 0xff4b4f55};

    private SharedPreferences prefs;
    private FrameLayout page;
    private LinearLayout dots;
    private int step;

    /** Opens the wizard (from first start or Advanced). */
    static void start(Activity from) {
        from.startActivity(new Intent(from, SetupActivity.class));
    }

    /** True once the wizard has been finished or skipped (or settings from before it exist). */
    static boolean done(SharedPreferences p) {
        // a run under way (a step saved) wins, also a re-run from Advanced after an earlier finish: the
        // Home picker brings the dash forward over the wizard and it has to come back. Installs from
        // before the wizard already answered its questions.
        if (p.contains(STEP_KEY)) return false;
        return p.getBoolean(DONE_KEY, false) || (p.contains("car_model") && p.contains("drive_side"));
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = DashApp.get(this).prefs();
        step = state != null ? state.getInt("step", 0) : prefs.getInt(STEP_KEY, 0);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Style.BG);
        root.setPadding(dp(48), dp(10), dp(48), dp(12));
        page = new FrameLayout(this);
        root.addView(page, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        dots = new LinearLayout(this);
        dots.setGravity(Gravity.CENTER);
        root.addView(dots, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(16)));
        setContentView(root);
        show(step);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("step", step);
    }

    @Override protected void onResume() {
        super.onResume();
        if (step == 2) show(2);     // back from Android's Home picker: show whether it took
        if (step == 4) show(4);     // back from Android's over-other-apps switch
        if (step == 5) show(5);     // back from EngineerMode: check whether ADB answers now
    }

    /**
     * The car started to drive: out of the way of the cluster (audit D2). The step is kept, so the
     * dash brings the wizard back where it was once the car is in Park again.
     */
    private final DriveWatch drive = new DriveWatch();
    private final DashApp.Listener driveListener = new DashApp.Listener() {
        @Override public void onCarChanged(int code) {
            DashApp app = DashApp.get(SetupActivity.this);
            if (drive.startedDriving(app.car) && !app.isDemo()) finish();   // show() already saved the step
        }
    };

    @Override protected void onStart() {
        super.onStart();
        drive.seed(DashApp.get(this).car);
        DashApp.get(this).addListener(driveListener);
    }

    @Override protected void onStop() {
        DashApp.get(this).removeListener(driveListener);
        super.onStop();
    }

    @Override public void onBackPressed() {
        if (step > 0) show(step - 1); else finishSetup();
    }

    private void next() {
        if (step + 1 >= STEPS) finishSetup(); else show(step + 1);
    }

    private void finishSetup() {
        prefs.edit().putBoolean(DONE_KEY, true).remove(STEP_KEY).apply();
        finish();
    }

    private void show(int i) {
        if (i == COMPASS && !Compass.GPS_FITTED) i = step > COMPASS ? COMPASS - 1 : COMPASS + 1;   // no GPS on this unit: nothing to ask
        step = i;
        prefs.edit().putInt(STEP_KEY, i).apply();
        page.removeAllViews();
        View v;
        switch (i) {
            case 0: v = welcome(); break;
            case 1: v = car(); break;
            case 2: v = home(); break;
            case COMPASS: v = compass(); break;
            case 4: v = camera(); break;
            case 5: v = unit(); break;
            default: v = finished(); break;
        }
        page.addView(v);
        dots.removeAllViews();
        for (int d = 0; d < STEPS; d++) {
            if (d == COMPASS && !Compass.GPS_FITTED) continue;
            View dot = new View(this);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(d == i ? Style.ACCENT : Style.LINE);
            dot.setBackground(g);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(8), dp(8));
            lp.setMargins(dp(5), 0, dp(5), 0);
            dots.addView(dot, lp);
        }
        // the main button (the usual answer, always last) takes the wheel's focus
        ArrayList<View> f = page.getFocusables(View.FOCUS_FORWARD);
        if (!f.isEmpty()) f.get(f.size() - 1).requestFocus();
    }

    // ---- steps ----

    private View welcome() {
        LinearLayout s = stepLayout("Bienvenue dans Binnacle",
                "Un tableau de bord pour votre Tesla. Il écoute seulement la voiture et ne lui "
                        + "envoie jamais rien. L'écran d'origine reste installé : vous pouvez y revenir à tout moment.\n\n"
                        + "Quelques questions pour le régler. Vous pouvez les passer et tout changer plus tard dans les réglages.");
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_launcher);
        s.addView(icon, 0, new LinearLayout.LayoutParams(dp(64), dp(64)));
        s.addView(buttons(new String[]{"Passer", "Commencer"}, new Runnable[]{
                new Runnable() { @Override public void run() { finishSetup(); } },
                new Runnable() { @Override public void run() { next(); } }}));
        return s;
    }

    private View car() {
        LinearLayout s = stepLayout("Votre voiture", null);
        // model: a picture of each, the chosen one ringed
        LinearLayout models = new LinearLayout(this);
        final View[] cards = new View[2];
        String[] values = {"3", "y"}, names = {"Model 3", "Model Y"}, dirs = {"cars/lhd/silver/turn/0.png", "cars/model-y.png"};
        for (int m = 0; m < 2; m++) {
            final String value = values[m];
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setGravity(Gravity.CENTER);
            card.setFocusable(true);
            card.setClickable(true);
            card.setPadding(dp(8), dp(16), dp(8), dp(8));     // room above the car
            card.setBackground(pictureCard());
            ImageView pic = new ImageView(this);
            pic.setImageBitmap(asset(dirs[m]));
            pic.setScaleType(ImageView.ScaleType.FIT_CENTER);
            card.addView(pic, new LinearLayout.LayoutParams(dp(200), dp(74)));
            TextView name = text(names[m], 17, Style.FG);
            name.setGravity(Gravity.CENTER);
            card.addView(name, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            card.setSelected(value.equals(prefs.getString("car_model", "3")));
            card.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    prefs.edit().putString("car_model", value).apply();
                    for (View c : cards) c.setSelected(c == v);
                }
            });
            cards[m] = card;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            lp.setMargins(m == 0 ? 0 : dp(16), 0, 0, 0);
            models.addView(card, lp);
        }
        LinearLayout row = new LinearLayout(this);
        row.addView(models, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f));
        // side and colour, stacked beside the pictures
        LinearLayout right = new LinearLayout(this);
        right.setOrientation(LinearLayout.VERTICAL);
        right.setPadding(dp(28), 0, 0, 0);
        right.addView(text("Volant", 15, Style.MUTED));
        right.addView(choice("drive_side", prefs.getString("drive_side", "lhd"),
                new String[]{"lhd", "rhd"}, new String[]{"Gauche", "Droite"}));
        TextView colourLabel = text("Couleur", 15, Style.MUTED);
        colourLabel.setPadding(0, dp(14), 0, 0);
        right.addView(colourLabel);
        right.addView(colours());
        row.addView(right, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        s.addView(row);
        // the note shares the row with the buttons: the screen is only ~360 dp tall
        LinearLayout foot = new LinearLayout(this);
        foot.setGravity(Gravity.CENTER_VERTICAL);
        TextView note = text("Les images de voiture qui manquent se téléchargent en Wi-Fi au besoin.", 13, Style.MUTED);
        note.setPadding(0, dp(14), dp(16), 0);
        foot.addView(note, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        s.addView(foot);
        foot.addView(buttons(new String[]{"Retour", "Suivant"}, new Runnable[]{
                new Runnable() { @Override public void run() { show(step - 1); } },
                new Runnable() { @Override public void run() {
                    if (!prefs.contains("car_model")) prefs.edit().putString("car_model", "3").apply();
                    if (!prefs.contains("drive_side")) setDriveSide("lhd");
                    next();
                } }}));
        return s;
    }

    private View home() {
        final boolean isDefault = isDefaultHome();
        LinearLayout s = stepLayout("Ouvrir Binnacle au démarrage",
                isDefault ? "L'écran d'origine reste installé si vous voulez y revenir "
                        + "(Avancé → Écran d'accueil, ou Avancé → Retirer Binnacle)."
                        : "Android affiche sa liste d'écrans d'accueil : choisissez Binnacle. L'écran d'origine reste installé, "
                        + "et vous pouvez y revenir de la même façon.");
        if (isDefault) s.addView(tick("Binnacle est votre écran d'accueil"));
        s.addView(buttons(isDefault ? new String[]{"Suivant"} : new String[]{"Pas maintenant", "Choisir Binnacle"},
                isDefault ? new Runnable[]{new Runnable() { @Override public void run() { next(); } }}
                        : new Runnable[]{
                        new Runnable() { @Override public void run() { next(); } },
                        new Runnable() { @Override public void run() { openHomePicker(); } }}));
        return s;
    }

    private View compass() {
        final boolean granted = granted(Manifest.permission.ACCESS_FINE_LOCATION);
        LinearLayout s = stepLayout("Boussole",
                "Montre la direction suivie (N, NE, E…) avec le GPS de l'appareil. La position ne sert qu'à "
                        + "cela : rien n'est gardé ni envoyé.");
        if (granted) s.addView(tick("Déjà autorisé"));
        s.addView(buttons(granted ? new String[]{"Suivant"} : new String[]{"Pas maintenant", "Autoriser"},
                granted ? new Runnable[]{new Runnable() { @Override public void run() { next(); } }}
                        : new Runnable[]{
                        new Runnable() { @Override public void run() { next(); } },
                        new Runnable() { @Override public void run() {
                            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, REQ_LOCATION);
                        } }}));
        return s;
    }

    private View camera() {
        final boolean on = prefs.getBoolean("dash_camera", false) && granted(Manifest.permission.CAMERA);
        LinearLayout s = stepLayout("Caméra avant dans Binnacle",
                "Quand la voiture demande la caméra avant (passage en D), Binnacle peut la montrer au "
                        + "centre, plus fluide, à la place de la caméra d'origine en plein écran.");
        if (on) s.addView(tick("Déjà activée"));
        if (!Launch.canOpenOverApps(this)) {
            // audit D6: otherwise Android silently blocks the Drive camera while another app is in front.
            // The button opens Android's own switch for Binnacle (owner, 8 Nov: no adb needed); this
            // step redraws on return, so the note goes once it is on.
            TextView t = text("Autorisez l'affichage par-dessus les autres applis, pour que la caméra s'ouvre par-dessus CarPlay.", 15, Style.WARN);
            t.setPadding(0, 0, 0, dp(4));
            s.addView(t);
            s.addView(buttons(new String[]{"Autoriser"}, new Runnable[]{new Runnable() {
                @Override public void run() { Launch.overAppsSetting(SetupActivity.this); }
            }}));
        }
        s.addView(buttons(on ? new String[]{"Suivant"} : new String[]{"Pas maintenant", "Utiliser cette caméra"},
                on ? new Runnable[]{new Runnable() { @Override public void run() { next(); } }}
                        : new Runnable[]{
                        new Runnable() { @Override public void run() { next(); } },
                        new Runnable() { @Override public void run() {
                            if (granted(Manifest.permission.CAMERA)) {
                                prefs.edit().putBoolean("dash_camera", true).apply();
                                next();
                            } else {
                                requestPermissions(new String[]{Manifest.permission.CAMERA}, REQ_CAMERA);
                            }
                        } }}));
        return s;
    }

    /**
     * Set up the unit (owner, 8 Nov): what the owner did by hand over adb, so a new user only has to
     * install Binnacle. A fresh unit has its ADB off, and only EngineerMode can switch it on the
     * first time, so this step shows how (three lines typed there) and checks again on return.
     * Once ADB answers, one button makes every recommended change (UnitSetup, pinned commands, each
     * undone on the Unit page). Nothing here reaches the car.
     */
    private View unit() {
        final LinearLayout s = stepLayout("Régler l'appareil", null);
        final TextView status = text("Vérification de l'appareil…", 17, Style.MUTED);
        s.addView(status, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        final LinearLayout more = new LinearLayout(this);
        more.setOrientation(LinearLayout.VERTICAL);
        s.addView(more);
        new Thread(new Runnable() {
            @Override public void run() {
                final UnitSetup.Status st = UnitSetup.read(SetupActivity.this);
                status.post(new Runnable() {
                    @Override public void run() { if (step == 5) showUnit(st, status, more); }
                });
            }
        }, "unit-status").start();
        return s;
    }

    private void showUnit(UnitSetup.Status st, final TextView status, final LinearLayout more) {
        more.removeAllViews();
        if (!st.reachable) {
            status.setText("Un déverrouillage, une seule fois, pour que Binnacle règle l'appareil :\n"
                    + "1. Ouvrez EngineerMode → DEBUG&LOG → Adb shell.\n"
                    + "2. Pour chaque ligne : Copier ici, appui long sur le champ du haut là-bas, Coller, START/END.\n"
                    + "3. Revenez ici avec Retour.");
            for (String line : ENGINEER_LINES) more.addView(copyRow(line));
            final boolean hasEm = UnitSetup.hasEngineerMode(this);
            more.addView(buttons(hasEm ? new String[]{"Pas maintenant", "Revérifier", "Ouvrir EngineerMode"} : new String[]{"Pas maintenant", "Revérifier"},
                    hasEm ? new Runnable[]{
                            new Runnable() { @Override public void run() { next(); } },
                            new Runnable() { @Override public void run() { show(5); } },
                            new Runnable() { @Override public void run() { openEngineerMode(); } }}
                            : new Runnable[]{
                            new Runnable() { @Override public void run() { next(); } },
                            new Runnable() { @Override public void run() { show(5); } }}));
            focusLast();
            return;
        }
        final ArrayList<UnitSetup.Change> todo = new ArrayList<>();
        StringBuilder done = new StringBuilder();
        for (UnitSetup.Change ch : UnitSetup.Change.values()) {
            if (!ch.recommended(this, st)) continue;
            if (st.isOn(ch)) more.addView(tick(ch.title));
            else todo.add(ch);
        }
        // say so once if a change setup would make here is left out for want of root (issue #90)
        boolean rootMissing = false;
        for (UnitSetup.Change ch : UnitSetup.Change.values())
            rootMissing |= ch.blocked(st) && ch.applies(this) && !ch.untested();
        if (todo.isEmpty()) {
            status.setText("L'appareil est réglé.");
            if (rootMissing) more.addView(text("Certains changements demandent l'accès root, absent sur cet appareil.", 15, Style.MUTED));
            more.addView(buttons(new String[]{"Suivant"}, new Runnable[]{new Runnable() { @Override public void run() { next(); } }}));
            focusLast();
            return;
        }
        status.setText("Binnacle fera ces changements (à annuler dans Applis → Appareil) :");
        for (UnitSetup.Change ch : todo) {
            TextView t = text("•  " + ch.title, 17, Style.FG);
            t.setPadding(0, dp(2), 0, 0);
            more.addView(t);
        }
        if (rootMissing) more.addView(text("Certains changements demandent l'accès root, absent sur cet appareil.", 15, Style.MUTED));
        more.addView(buttons(new String[]{"Pas maintenant", "Régler l'appareil"}, new Runnable[]{
                new Runnable() { @Override public void run() { next(); } },
                new Runnable() { @Override public void run() { applyUnit(todo, status, more); } }}));
        focusLast();
    }

    private void applyUnit(final ArrayList<UnitSetup.Change> todo, final TextView status, final LinearLayout more) {
        more.removeAllViews();
        status.setText("Réglage de l'appareil…");
        new Thread(new Runnable() {
            @Override public void run() {
                final ArrayList<String> failed = new ArrayList<>();
                boolean restart = false;
                for (UnitSetup.Change ch : todo) {
                    try {
                        UnitSetup.set(ch, true);
                        restart |= ch.needsRestart;
                    } catch (Exception e) {
                        failed.add(ch.title + ": " + e.getMessage());
                    }
                }
                final boolean needRestart = restart;
                status.post(new Runnable() {
                    @Override public void run() {
                        if (step != 5) return;
                        status.setText(failed.isEmpty() ? "Terminé." : "Terminé, sauf :");
                        for (String f : failed) more.addView(text(f, 15, Style.WARN));
                        if (needRestart) more.addView(text("Redémarrez l'appareil pour terminer.", 17, Style.FG));
                        // Name the dash Batmobile: an iPhone set up with the old CarPlay names connects again
                        if (todo.contains(UnitSetup.Change.BT_NAME) && failed.isEmpty())
                            more.addView(text("Si CarPlay ne se connecte pas, oubliez la voiture dans les réglages CarPlay de l'iPhone.", 15, Style.MUTED));
                        more.addView(buttons(new String[]{"Suivant"}, new Runnable[]{new Runnable() { @Override public void run() { next(); } }}));
                        focusLast();
                    }
                });
            }
        }, "unit-setup").start();
    }

    /** EngineerMode's Adb shell runs one command at a time (docs/ADB-GUIDE.md step 5). */
    private static final String[] ENGINEER_LINES = {
            "setprop service.adb.tcp.port 5555", "settings put global adb_enabled 1", "setprop ctl.restart adbd"};

    /** One command in monospace with a Copy button: the unit's keyboard is awkward to type on. */
    private View copyRow(final String line) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(16), dp(6), 0, 0);
        TextView t = text(line, 17, Style.FG);
        t.setTypeface(android.graphics.Typeface.MONOSPACE);
        row.addView(t, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        final TextView copy = text("Copier", 15, Style.FG);
        copy.setGravity(Gravity.CENTER);
        copy.setFocusable(true);
        copy.setClickable(true);
        copy.setPadding(dp(18), 0, dp(18), 0);
        copy.setBackground(states(Style.PANEL2, Style.PANEL2));
        copy.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                android.content.ClipboardManager cm = (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
                if (cm == null) return;
                cm.setPrimaryClip(android.content.ClipData.newPlainText("EngineerMode", line));
                copy.setText("Copié");
            }
        });
        row.addView(copy, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(40)));
        return row;
    }

    private void openEngineerMode() {
        try {
            startActivity(new Intent().setComponent(UnitSetup.ENGINEER_MODE));
        } catch (RuntimeException e) {
            // not on this firmware: the guide in docs/ADB-GUIDE.md has another way
        }
    }

    /** The step's buttons came after show(): give the main one the wheel's focus. */
    private void focusLast() {
        ArrayList<View> f = page.getFocusables(View.FOCUS_FORWARD);
        if (!f.isEmpty()) f.get(f.size() - 1).requestFocus();
    }

    private View finished() {
        LinearLayout s = stepLayout("C'est prêt",
                "Tout peut être changé dans Applis, et Avancé → Configuration remontre ces étapes.\n\n"
                        + "Quelques changements restent à faire à la main. Voir UNIT-CHANGES.md dans le dépôt "
                        + "(github.com/guillaume-rbe/binnacle).");
        s.addView(buttons(new String[]{"Terminé"}, new Runnable[]{
                new Runnable() { @Override public void run() { finishSetup(); } }}));
        return s;
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] results) {
        boolean ok = results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED;
        if (code == REQ_LOCATION) {
            if (ok) DashApp.get(this).compass().start();
            next();
        } else if (code == REQ_CAMERA) {
            if (ok) prefs.edit().putBoolean("dash_camera", true).apply();
            next();
        }
    }

    // ---- helpers ----

    private boolean granted(String permission) {
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    private void setDriveSide(String side) {
        SharedPreferences.Editor e = prefs.edit().putString("drive_side", side);
        if (!prefs.contains("menu_side")) e.putString("menu_side", "lhd".equals(side) ? "left" : "right");
        e.apply();
    }

    private boolean isDefaultHome() {
        Intent h = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME);
        ResolveInfo ri = getPackageManager().resolveActivity(h, PackageManager.MATCH_DEFAULT_ONLY);
        return ri != null && ri.activityInfo != null && getPackageName().equals(ri.activityInfo.packageName);
    }

    private void openHomePicker() {
        for (String a : new String[]{Settings.ACTION_HOME_SETTINGS, Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS, Settings.ACTION_SETTINGS}) {
            try {
                startActivity(new Intent(a));
                return;
            } catch (RuntimeException ignored) {
                // not on this ROM: try the next
            }
        }
    }

    private Bitmap asset(String path) {
        try (InputStream in = getAssets().open(path)) {
            return BitmapFactory.decodeStream(in);
        } catch (Exception e) {
            return null;
        }
    }

    /** A green tick and a short line: this step is already done, just carry on. */
    private TextView tick(String what) {
        TextView t = text("✓  " + what, 19, Style.GOOD);
        t.setPadding(0, 0, 0, dp(4));
        return t;
    }

    /** Title, optional body, then whatever the step adds. */
    private LinearLayout stepLayout(String title, String body) {
        LinearLayout s = new LinearLayout(this);
        s.setOrientation(LinearLayout.VERTICAL);
        s.setGravity(Gravity.CENTER_VERTICAL);
        TextView t = text(title, 28, Style.FG);
        t.setTypeface(Style.DISPLAY);
        t.setPadding(0, dp(6), 0, dp(10));
        s.addView(t);
        if (body != null) {
            TextView b = text(body, 17, Style.MUTED);
            b.setPadding(0, 0, 0, dp(14));
            b.setMaxWidth(dp(860));
            s.addView(b, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        return s;
    }

    /** Buttons right-aligned, the last one (the usual answer) filled. */
    private View buttons(String[] labels, final Runnable[] actions) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.END);
        row.setPadding(0, dp(14), 0, 0);
        for (int i = 0; i < labels.length; i++) {
            final int index = i;
            TextView b = text(labels[i], 17, Style.FG);
            b.setGravity(Gravity.CENTER);
            b.setFocusable(true);
            b.setClickable(true);
            b.setPadding(dp(28), 0, dp(28), 0);
            boolean primary = i == labels.length - 1;
            b.setBackground(states(primary ? 0xff1f5b80 : Style.PANEL2, primary ? 0xff1f5b80 : Style.PANEL2));
            if (primary) b.setTextColor(0xffffffff);
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) { actions[index].run(); }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(BUTTON_DP));
            lp.setMargins(dp(12), 0, 0, 0);
            row.addView(b, lp);
        }
        return row;
    }

    /** A row of chips for a string setting. */
    private View choice(final String key, String current, final String[] values, String[] labels) {
        LinearLayout row = new LinearLayout(this);
        final View[] chips = new View[values.length];
        for (int i = 0; i < values.length; i++) {
            final String value = values[i];
            TextView c = text(labels[i], 17, Style.FG);
            c.setGravity(Gravity.CENTER);
            c.setFocusable(true);
            c.setClickable(true);
            c.setBackground(states(Style.PANEL2, 0xff1f5b80));
            c.setTextColor(new android.content.res.ColorStateList(
                    new int[][]{{android.R.attr.state_selected}, {}}, new int[]{0xffffffff, Style.FG}));
            c.setSelected(value.equals(current));
            c.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if ("drive_side".equals(key)) setDriveSide(value); else prefs.edit().putString(key, value).apply();
                    for (View o : chips) o.setSelected(o == v);
                }
            });
            chips[i] = c;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(48), 1);
            lp.setMargins(i == 0 ? 0 : dp(10), dp(6), 0, 0);
            row.addView(c, lp);
        }
        return row;
    }

    /** Auto plus a swatch per paint (Car → Car colour). */
    private View colours() {
        LinearLayout row = new LinearLayout(this);
        String current = prefs.getString("car_colour", "auto");
        final ArrayList<View> all = new ArrayList<>();
        String[] values = {"auto", "0", "1", "2", "3", "4"};
        for (int i = 0; i < values.length; i++) {
            final String value = values[i];
            View b;
            if (i == 0) {
                TextView t = text("Auto", 17, Style.FG);
                t.setGravity(Gravity.CENTER);
                t.setBackground(states(Style.PANEL2, 0xff1f5b80));
                t.setTextColor(new android.content.res.ColorStateList(
                        new int[][]{{android.R.attr.state_selected}, {}}, new int[]{0xffffffff, Style.FG}));
                b = t;
            } else {
                b = new View(this);
                b.setContentDescription(CarPacks.COLOURS[i - 1]);
                StateListDrawable sw = new StateListDrawable();
                sw.addState(new int[]{android.R.attr.state_selected}, shape(PAINT[i - 1], Style.ACCENT, 4));
                sw.addState(new int[]{android.R.attr.state_focused}, shape(PAINT[i - 1], Style.ACCENT, 3));
                sw.addState(new int[]{}, shape(PAINT[i - 1], Style.LINE, 1));
                b.setBackground(sw);
            }
            b.setFocusable(true);
            b.setClickable(true);
            b.setSelected(value.equals(current));
            b.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    prefs.edit().putString("car_colour", value).apply();
                    for (View o : all) o.setSelected(o == v);
                }
            });
            all.add(b);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(i == 0 ? 0 : dp(48), dp(48), i == 0 ? 1 : 0);
            lp.setMargins(i == 0 ? 0 : dp(8), dp(6), 0, 0);
            row.addView(b, lp);
        }
        return row;
    }

    /** Fill, the selected fill, and the accent outline when focused by the wheel. */
    private StateListDrawable states(int normal, int selected) {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_focused, android.R.attr.state_selected}, shape(selected, Style.ACCENT, 3));
        s.addState(new int[]{android.R.attr.state_focused}, shape(normal, Style.ACCENT, 3));
        s.addState(new int[]{android.R.attr.state_selected}, shape(selected, 0, 0));
        s.addState(new int[]{}, shape(normal, Style.LINE, 1));
        return s;
    }

    /** Model picture card: an accent ring when chosen, a thinner one when focused. */
    private StateListDrawable pictureCard() {
        StateListDrawable s = new StateListDrawable();
        s.addState(new int[]{android.R.attr.state_selected}, shape(Style.PANEL2, Style.ACCENT, 4));
        s.addState(new int[]{android.R.attr.state_focused}, shape(Style.PANEL, Style.FG, 2));   // not the chosen colour
        s.addState(new int[]{}, shape(Style.PANEL, Style.LINE, 1));
        return s;
    }

    private GradientDrawable shape(int fill, int stroke, int strokeDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(14));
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

    /**
     * Steering wheel: up/down walks the buttons in reading order, wrapping round (the stock focus
     * search would jump by column); OK presses the focused one.
     */
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int code = e.getKeyCode();
        if ((code == KeyEvent.KEYCODE_DPAD_DOWN || code == KeyEvent.KEYCODE_DPAD_UP) && e.getAction() == KeyEvent.ACTION_DOWN) {
            ArrayList<View> order = page.getFocusables(View.FOCUS_FORWARD);
            if (order.isEmpty()) return true;
            View f = getCurrentFocus();
            int i = order.indexOf(f), n = order.size();
            int j = i < 0 ? n - 1 : (i + (code == KeyEvent.KEYCODE_DPAD_DOWN ? 1 : -1) + n) % n;
            order.get(j).requestFocus();
            return true;
        }
        return super.dispatchKeyEvent(e);
    }
}
