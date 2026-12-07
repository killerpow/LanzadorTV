package com.lanzador.tv;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentUris;
import android.content.ComponentName;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Outline;
import android.animation.ValueAnimator;
import android.graphics.Canvas;
import android.view.ViewOutlineProvider;
import android.graphics.Typeface;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Lanzador TV: pantalla de inicio ligera, sin anuncios, organizada por secciones.
 * - OK: abrir app
 * - Mantener OK: mover la app a otra sección / crear sección / reordenar
 * - Botón ⚙ Secciones: renombrar, ordenar o borrar secciones
 */
public class MainActivity extends Activity {

    static class App {
        String pkg, label;
        ComponentName cn;
        Drawable img;
        boolean tv, custom;
    }

    static class Section {
        String name;
        String icon = "";   // "" = automático según el nombre, "-" = sin icono, otro = clave de icono 3D
        final List<String> apps = new ArrayList<>();
        Section(String n) { name = n; }
    }

    interface NameCallback { void onName(String name); }

    private static final String OTHERS = "Aplicaciones";
    private static final String WALL = "__fondo__";
    private static final int REQ_PICK = 1, REQ_PERM = 2;

    private final Map<String, App> apps = new HashMap<>();
    private final List<Section> sections = new ArrayList<>();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private LinearLayout rows;
    private TextView clock, date;
    private String focusPkg;
    private String pickTarget;
    private ImageView bgImage;
    private View bgShade;
    private ScrollView scroll;
    private boolean alInicio;
    // La fila «Aplicaciones» se enseña plegada en un botón; al salir de ella se vuelve a plegar
    private View filaOtras, botonTodas;
    private final List<View> tilesOtras = new ArrayList<>();
    private final List<View> rowViews = new ArrayList<>();

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            updateClock();
            handler.postDelayed(this, 15000);
        }
    };

    // ---------- Ciclo de vida ----------

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences("lanzador", MODE_PRIVATE);
        alInicio = true;   // al encender la tele o reiniciar el lanzador: a la primera sección
        loadSections();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(48), dp(24), dp(48), dp(8));
        root.setClipChildren(false);

        FrameLayout frame = new FrameLayout(this);
        frame.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{Color.parseColor("#0B0F1A"), Color.parseColor("#18203A")}));
        bgImage = new ImageView(this);
        bgImage.setScaleType(ImageView.ScaleType.CENTER_CROP);
        frame.addView(bgImage, new FrameLayout.LayoutParams(-1, -1));
        bgShade = new View(this);
        // Oscurece un poco solo la izquierda y abajo, para que el fondo se vea pero el texto se lea
        bgShade.setBackground(new GradientDrawable(GradientDrawable.Orientation.TR_BL,
                new int[]{Color.parseColor("#22000000"), Color.parseColor("#55000000"), Color.parseColor("#AA000000")}));
        frame.addView(bgShade, new FrameLayout.LayoutParams(-1, -1));

        // Cabecera fija arriba a la derecha: botón de ajustes + hora + fecha (no se mueve al bajar por las filas)
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL | Gravity.END);

        TextView settings = new TextView(this);
        settings.setText("⚙");
        settings.setTextColor(Color.WHITE);
        settings.setTextSize(22);
        settings.setGravity(Gravity.CENTER);
        settings.setPadding(dp(12), dp(4), dp(12), dp(4));
        sombra(settings);
        makeFocusable(settings, settings);
        settings.setOnClickListener(v -> settingsMenu());
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.rightMargin = dp(18);
        header.addView(settings, slp);

        LinearLayout timeBox = new LinearLayout(this);
        timeBox.setOrientation(LinearLayout.VERTICAL);
        timeBox.setGravity(Gravity.END);
        clock = new TextView(this);
        clock.setTextColor(Color.WHITE);
        clock.setTextSize(40);
        clock.setTypeface(Typeface.DEFAULT_BOLD);
        clock.setGravity(Gravity.END);
        sombra(clock);
        date = new TextView(this);
        date.setTextColor(Color.parseColor("#E6E9F2"));
        date.setTextSize(16);
        date.setGravity(Gravity.END);
        sombra(date);
        timeBox.addView(clock);
        timeBox.addView(date);
        header.addView(timeBox);
        root.addView(header, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipChildren(false);
        scroll.setClipToPadding(false);
        rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        rows.setClipChildren(false);
        rows.setPadding(0, 0, 0, dp(400));   // espacio para que la última fila pueda subir arriba
        scroll.addView(rows);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        frame.addView(root, new FrameLayout.LayoutParams(-1, -1));
        setContentView(frame);
        applyBackground();
    }

    @Override
    protected void onResume() {
        super.onResume();
        reload();
        handler.removeCallbacks(tick);
        handler.post(tick);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(tick);
    }

    /** Al final (o al principio) de una fila, las flechas laterales no saltan a otra fila: se queda donde está. */
    @Override
    public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        if (e.getAction() == KeyEvent.ACTION_DOWN && (k == KeyEvent.KEYCODE_DPAD_RIGHT || k == KeyEvent.KEYCODE_DPAD_LEFT)) {
            View f = getCurrentFocus();
            if (f != null && f.getParent() instanceof LinearLayout && f.getParent().getParent() instanceof HorizontalScrollView) {
                LinearLayout line = (LinearLayout) f.getParent();
                int idx = line.indexOfChild(f), paso = k == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : -1;
                boolean hayMas = false;
                for (int i = idx + paso; i >= 0 && i < line.getChildCount(); i += paso)
                    if (line.getChildAt(i).getVisibility() == View.VISIBLE) { hayMas = true; break; }
                if (!hayMas) return true;
            }
        }
        return super.dispatchKeyEvent(e);
    }

    @Override
    public void onBackPressed() {
        // Es la pantalla de inicio: "Atrás" no hace nada.
    }

    // ---------- Apps instaladas ----------

    private void reload() {
        new Thread(() -> {
            Map<String, App> found = queryApps();
            handler.post(() -> {
                apps.clear();
                apps.putAll(found);
                if (!prefs.getBoolean("plantillaP1", false)) {
                    prefs.edit().putBoolean("plantillaP1", true).apply();
                    aplicarPlantilla();
                }
                build();
            });
        }).start();
    }

    private Map<String, App> queryApps() {
        PackageManager pm = getPackageManager();
        Map<String, App> m = new HashMap<>();
        addFrom(pm, m, Intent.CATEGORY_LEANBACK_LAUNCHER, true);
        addFrom(pm, m, Intent.CATEGORY_LAUNCHER, false);
        return m;
    }

    private void addFrom(PackageManager pm, Map<String, App> m, String category, boolean tv) {
        Intent i = new Intent(Intent.ACTION_MAIN).addCategory(category);
        List<ResolveInfo> list;
        try {
            list = pm.queryIntentActivities(i, 0);
        } catch (Exception e) {
            return;
        }
        for (ResolveInfo ri : list) {
            ActivityInfo ai = ri.activityInfo;
            if (ai == null) continue;
            String pkg = ai.packageName;
            if (pkg.equals(getPackageName()) || m.containsKey(pkg)) continue;
            App a = new App();
            a.pkg = pkg;
            a.cn = new ComponentName(pkg, ai.name);
            a.label = String.valueOf(ri.loadLabel(pm));
            a.tv = tv;
            Drawable d = null;
            File cf = iconFile(pkg);
            if (cf.exists()) {
                Bitmap b = BitmapFactory.decodeFile(cf.getAbsolutePath());
                if (b != null) { d = new BitmapDrawable(getResources(), b); a.custom = true; }
            }
            try {
                if (d != null) { /* imagen personalizada */ }
                else if (tv) {
                    d = ai.loadBanner(pm);
                    if (d == null && ai.applicationInfo != null) d = ai.applicationInfo.loadBanner(pm);
                }
                if (d == null) d = ri.loadIcon(pm);
            } catch (Exception ignored) { }
            a.img = d;
            m.put(pkg, a);
        }
    }

    private void launch(App a) {
        Intent i = new Intent(Intent.ACTION_MAIN);
        i.addCategory(a.tv ? Intent.CATEGORY_LEANBACK_LAUNCHER : Intent.CATEGORY_LAUNCHER);
        i.setComponent(a.cn);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
        try {
            startActivity(i);
        } catch (Exception e) {
            Intent alt = getPackageManager().getLeanbackLaunchIntentForPackage(a.pkg);
            if (alt == null) alt = getPackageManager().getLaunchIntentForPackage(a.pkg);
            try {
                if (alt != null) startActivity(alt.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                else toast("No se puede abrir " + a.label);
            } catch (Exception e2) {
                toast("No se puede abrir " + a.label);
            }
        }
    }

    // ---------- Construcción de la pantalla ----------

    private void build() {
        View f = getCurrentFocus();
        if (f != null && f.getTag() instanceof String) focusPkg = (String) f.getTag();
        if (alInicio) { focusPkg = null; alInicio = false; }

        rows.removeAllViews();
        rowViews.clear();
        Set<String> used = new HashSet<>();
        View first = null;

        for (Section s : sections) {
            List<App> list = new ArrayList<>();
            for (String pkg : s.apps) {
                App a = apps.get(pkg);
                if (a != null && used.add(pkg)) list.add(a);
            }
            if (!list.isEmpty()) {
                View v = addRow(s, list);
                if (first == null) first = v;
            }
        }

        List<App> others = new ArrayList<>();
        for (App a : apps.values()) if (!used.contains(a.pkg)) others.add(a);
        Collections.sort(others, (x, y) -> x.label.compareToIgnoreCase(y.label));
        filaOtras = null; botonTodas = null; tilesOtras.clear();
        if (!others.isEmpty()) {
            List<View> vs = new ArrayList<>();
            botonTodas = tile(new BitmapDrawable(getResources(), iconoCuadricula()), "Todas las aplicaciones (" + others.size() + ")", false, false, "__todas__");
            botonTodas.setOnClickListener(x -> desplegarOtras(true));
            vs.add(botonTodas);
            for (App a : others) {
                View t = tile(a.img, a.label, a.tv || a.custom, a.custom, a.pkg);
                t.setOnClickListener(x -> launch(a));
                t.setOnLongClickListener(x -> { appMenu(a); return true; });
                t.setVisibility(View.GONE);
                tilesOtras.add(t);
                vs.add(t);
            }
            addRowViews(OTHERS, "movil", vs);
            filaOtras = rowViews.get(rowViews.size() - 1);
            if (first == null) first = botonTodas;
        }

        View target = focusPkg == null ? null : rows.findViewWithTag(focusPkg);
        if (target != null && tilesOtras.contains(target)) desplegarOtras(false);   // volvemos de una app de esa fila
        if (target == null) { target = first; scroll.scrollTo(0, 0); }
        if (target != null) target.requestFocus();
    }

    /** Añade una fila (título + casillas) y devuelve su primera casilla. */
    private View addRow(Section s, List<App> list) {
        List<View> tiles = new ArrayList<>();
        for (App a : list) {
            View t = tile(a.img, a.label, a.tv || a.custom, a.custom, a.pkg);
            t.setOnClickListener(x -> launch(a));
            t.setOnLongClickListener(x -> { appMenu(a); return true; });
            tiles.add(t);
        }
        return addRowViews(s.name, iconoSeccion(s), tiles);
    }

    private View addRowViews(String title, String icono, List<View> tiles) {
        LinearLayout group = new LinearLayout(this);
        group.setOrientation(LinearLayout.VERTICAL);
        group.setClipChildren(false);
        group.setClipToPadding(false);

        LinearLayout cab = new LinearLayout(this);
        cab.setOrientation(LinearLayout.HORIZONTAL);
        cab.setGravity(Gravity.CENTER_VERTICAL);
        cab.setPadding(dp(6), dp(12), 0, 0);
        int res = icono == null ? 0 : resIcono(icono);
        if (res != 0) {
            ImageView iv = new ImageView(this);
            iv.setImageResource(res);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(34), dp(34));
            lp.rightMargin = dp(10);
            cab.addView(iv, lp);
        }
        TextView t = new TextView(this);
        t.setText(res != 0 ? sinEmoji(title) : title);
        t.setTextColor(Color.WHITE);
        t.setTextSize(18);
        t.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD_ITALIC));
        sombra(t);
        cab.addView(t);
        group.addView(cab);

        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        hs.setClipChildren(false);
        hs.setClipToPadding(false);
        hs.setPadding(dp(30), dp(22), dp(60), dp(4));

        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setClipChildren(false);
        line.setClipToPadding(false);
        for (View v : tiles) line.addView(v);
        hs.addView(line);
        group.addView(hs);
        rows.addView(group);
        rowViews.add(group);
        return tiles.isEmpty() ? null : tiles.get(0);
    }

    private static final int TW = 150, TH = 84;   // tamaño de la casilla (dp), formato 16:9 como los banners de la tele

    private View tile(Drawable img, String text, boolean banner, boolean custom, String tag) {
        LinearLayout v = new LinearLayout(this);
        v.setOrientation(LinearLayout.VERTICAL);
        v.setGravity(Gravity.CENTER_HORIZONTAL);
        v.setTag(tag);
        v.setClipChildren(false);
        v.setClipToPadding(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(TW), ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(34);
        v.setLayoutParams(lp);

        FrameLayout box = new FrameLayout(this);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(12));
        bg.setColor(banner ? Color.TRANSPARENT : Color.parseColor("#40FFFFFF"));
        box.setBackground(bg);
        // Capa de color que "respira" detrás del banner cuando la casilla está seleccionada
        View halo = new View(this);
        GradientDrawable hbg = new GradientDrawable();
        hbg.setCornerRadius(dp(12));
        halo.setBackground(hbg);
        halo.setAlpha(0f);
        box.addView(halo, new FrameLayout.LayoutParams(-1, -1));
        box.setOutlineProvider(new ViewOutlineProvider() {
            @Override public void getOutline(View view, Outline o) { o.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(12)); }
        });
        box.setClipToOutline(true);
        ImageView iv = new ImageView(this);
        iv.setImageDrawable(img);
        iv.setScaleType(custom ? ImageView.ScaleType.CENTER_CROP : ImageView.ScaleType.FIT_CENTER);
        if (!banner) iv.setPadding(dp(30), dp(14), dp(30), dp(14));
        else if (!custom) iv.setPadding(dp(6), dp(4), dp(6), dp(4));   // deja ver el color alrededor del banner
        box.addView(iv, new FrameLayout.LayoutParams(-1, -1));
        v.addView(box, new LinearLayout.LayoutParams(dp(TW), dp(TH)));

        // El nombre solo se ve en la casilla seleccionada (como en Projectivy)
        TextView label = new TextView(this);
        label.setText(text);
        label.setTextSize(15);
        label.setTextColor(Color.WHITE);
        label.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD_ITALIC));
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        label.setGravity(Gravity.CENTER);
        label.setPadding(0, dp(14), 0, 0);
        label.setAlpha(0f);
        sombra(label);
        v.addView(label, new LinearLayout.LayoutParams(dp(TW + 60), ViewGroup.LayoutParams.WRAP_CONTENT));

        v.setFocusable(true);
        v.setClickable(true);
        box.setAlpha(0.9f);
        final int normal = banner ? Color.TRANSPARENT : Color.parseColor("#40FFFFFF");
        final int[] tono = {0};          // color principal del banner (se calcula la primera vez)
        final ValueAnimator[] latido = {null};
        v.setOnFocusChangeListener((view, has) -> {
            float sc = has ? 1.32f : 1f;
            box.setPivotX(dp(TW) / 2f); box.setPivotY(dp(TH));
            box.animate().scaleX(sc).scaleY(sc).alpha(has ? 1f : 0.9f).setDuration(140).start();
            label.animate().alpha(has ? 1f : 0f).setDuration(140).start();
            if (latido[0] != null) { latido[0].cancel(); latido[0] = null; }
            if (has) {
                if (tono[0] == 0) tono[0] = colorPrincipal(img);
                hbg.setColor(tono[0]);
                // La capa de color "respira": de casi transparente al color del banner y vuelta
                ValueAnimator va = ValueAnimator.ofFloat(0.1f, 0.9f);
                va.setDuration(1000);
                va.setRepeatMode(ValueAnimator.REVERSE);
                va.setRepeatCount(ValueAnimator.INFINITE);
                va.addUpdateListener(an -> halo.setAlpha((float) an.getAnimatedValue()));
                va.start();
                latido[0] = va;
                enfocarFila(view);
            } else {
                halo.animate().alpha(0f).setDuration(150).start();
            }
        });
        return v;
    }

    /** Abre la fila «Aplicaciones» (y pone la selección en la primera app si se pide). */
    private void desplegarOtras(boolean enfocar) {
        if (botonTodas == null) return;
        botonTodas.setVisibility(View.GONE);
        for (View t : tilesOtras) t.setVisibility(View.VISIBLE);
        if (enfocar && !tilesOtras.isEmpty()) tilesOtras.get(0).requestFocus();
    }

    private void plegarOtras() {
        if (botonTodas == null || botonTodas.getVisibility() == View.VISIBLE) return;
        for (View t : tilesOtras) t.setVisibility(View.GONE);
        botonTodas.setVisibility(View.VISIBLE);
    }

    /** La fila elegida sube arriba; las de encima se apagan. */
    private void enfocarFila(View tile) {
        View g = tile;
        while (g != null && !rowViews.contains(g)) g = (View) g.getParent();
        if (g == null) return;
        if (g != filaOtras) plegarOtras();
        int idx = rowViews.indexOf(g);
        for (int i = 0; i < rowViews.size(); i++) {
            float a = i < idx ? 0.25f : (i == idx ? 1f : 0.8f);
            rowViews.get(i).animate().alpha(a).setDuration(180).start();
        }
        final View fila = g;
        scroll.post(() -> scroll.smoothScrollTo(0, Math.max(0, fila.getTop() - dp(6))));
    }

    /** Color que más se repite en el banner (sin contar casi blancos, negros ni transparentes). */
    private int colorPrincipal(Drawable d) {
        try {
            int w = 48, h = 27;
            Bitmap b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
            Canvas cv = new Canvas(b);
            Drawable c = d.getConstantState() != null ? d.getConstantState().newDrawable().mutate() : d;
            c.setBounds(0, 0, w, h);
            c.draw(cv);
            Map<Integer, int[]> cub = new HashMap<>();
            int mejor = -1, max = 0;
            for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
                int px = b.getPixel(x, y);
                if (Color.alpha(px) < 160) continue;
                int r = Color.red(px), g = Color.green(px), bl = Color.blue(px);
                int mx = Math.max(r, Math.max(g, bl)), mn = Math.min(r, Math.min(g, bl));
                if (mx < 40 || (mn > 215) || (mx - mn) < 28) continue;   // negro, blanco o gris
                int k = ((r >> 5) << 6) | ((g >> 5) << 3) | (bl >> 5);
                int[] a = cub.get(k);
                if (a == null) { a = new int[4]; cub.put(k, a); }
                a[0] += r; a[1] += g; a[2] += bl; a[3]++;
                if (a[3] > max) { max = a[3]; mejor = k; }
            }
            b.recycle();
            if (mejor < 0) return Color.parseColor("#8090B0");
            int[] a = cub.get(mejor);
            return Color.rgb(a[0] / a[3], a[1] / a[3], a[2] / a[3]);
        } catch (Exception e) {
            return Color.parseColor("#8090B0");
        }
    }

    /** Icono de cuadrícula 3×3 para el botón «Todas las aplicaciones». */
    private Bitmap iconoCuadricula() {
        int n = dp(60);
        Bitmap b = Bitmap.createBitmap(n, n, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(b);
        android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        p.setColor(Color.WHITE);
        float paso = n / 3f, lado = paso * 0.72f, r = lado * 0.2f;
        for (int y = 0; y < 3; y++) for (int x = 0; x < 3; x++) {
            float l = x * paso + (paso - lado) / 2, t = y * paso + (paso - lado) / 2;
            c.drawRoundRect(new android.graphics.RectF(l, t, l + lado, t + lado), r, r, p);
        }
        return b;
    }

    private void sombra(TextView t) {
        t.setShadowLayer(dp(4), 0, dp(1), Color.parseColor("#CC000000"));
    }

    /** Fondo y animación al recibir el foco del mando. */
    private void makeFocusable(View v, TextView label) {
        GradientDrawable normal = new GradientDrawable();
        normal.setColor(Color.parseColor("#1E2640"));
        normal.setCornerRadius(dp(10));
        GradientDrawable focused = new GradientDrawable();
        focused.setColor(Color.parseColor("#2E3A66"));
        focused.setCornerRadius(dp(10));
        focused.setStroke(dp(3), Color.WHITE);

        v.setFocusable(true);
        v.setClickable(true);
        v.setBackground(normal);
        label.setTextColor(Color.parseColor("#B8BFD6"));
        v.setOnFocusChangeListener((view, has) -> {
            view.setBackground(has ? focused : normal);
            label.setTextColor(has ? Color.WHITE : Color.parseColor("#B8BFD6"));
            view.animate().scaleX(has ? 1.08f : 1f).scaleY(has ? 1.08f : 1f).setDuration(110).start();
        });
    }

    // ---------- Menús ----------

    private void appMenu(App a) {
        Section cur = sectionOf(a.pkg);
        List<String> opts = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();

        for (Section s : sections) {
            if (s == cur) continue;
            opts.add("Mover a «" + s.name + "»");
            acts.add(() -> move(a.pkg, s));
        }
        opts.add("＋ Nueva sección…");
        acts.add(() -> askName("Nueva sección", "", name -> move(a.pkg, addSection(name))));

        if (cur != null) {
            opts.add("◀ Mover a la izquierda");
            acts.add(() -> shift(cur, a.pkg, -1));
            opts.add("▶ Mover a la derecha");
            acts.add(() -> shift(cur, a.pkg, 1));
            opts.add("Quitar de «" + cur.name + "»");
            acts.add(() -> { String q = vecino(a.pkg); cur.apps.remove(a.pkg); focusPkg = q != null ? q : a.pkg; save(); build(); });
        }
        opts.add("Cambiar imagen…");
        acts.add(() -> pickImage(a.pkg));
        if (a.custom) {
            opts.add("Restaurar imagen original");
            acts.add(() -> { iconFile(a.pkg).delete(); focusPkg = a.pkg; reload(); });
        }
        opts.add("Información de la app");
        acts.add(() -> {
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + a.pkg)));
            } catch (Exception e) {
                toast("No disponible");
            }
        });

        new AlertDialog.Builder(this)
                .setTitle(a.label)
                .setItems(opts.toArray(new String[0]), (d, w) -> acts.get(w).run())
                .show();
    }

    private void manageSections() {
        List<String> opts = new ArrayList<>();
        for (Section s : sections) opts.add(s.name + "  (" + s.apps.size() + ")");
        opts.add("＋ Nueva sección…");
        new AlertDialog.Builder(this)
                .setTitle("Secciones")
                .setItems(opts.toArray(new String[0]), (d, w) -> {
                    if (w == sections.size()) {
                        askName("Nueva sección", "", name -> { addSection(name); save(); build();
                            toast("Mantén OK en una app para añadirla a «" + name + "»"); });
                    } else {
                        sectionMenu(sections.get(w));
                    }
                })
                .show();
    }

    private void sectionMenu(Section s) {
        String[] opts = {"▲ Subir", "▼ Bajar", "Renombrar", "Cambiar icono…", "Borrar sección"};
        new AlertDialog.Builder(this)
                .setTitle(s.name)
                .setItems(opts, (d, w) -> {
                    int i = sections.indexOf(s);
                    switch (w) {
                        case 0: if (i > 0) Collections.swap(sections, i, i - 1); break;
                        case 1: if (i < sections.size() - 1) Collections.swap(sections, i, i + 1); break;
                        case 2: askName("Renombrar", s.name, name -> { s.name = name; save(); build(); }); return;
                        case 3: elegirIcono(s); return;
                        case 4: sections.remove(s); break;
                    }
                    save();
                    build();
                })
                .show();
    }

    private void askName(String title, String initial, NameCallback cb) {
        EditText et = new EditText(this);
        et.setSingleLine(true);
        et.setText(initial);
        et.setSelection(initial.length());
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setView(et)
                .setPositiveButton("Aceptar", (d, w) -> {
                    String n = et.getText().toString().trim();
                    if (!n.isEmpty()) cb.onName(n);
                })
                .setNegativeButton("Cancelar", null)
                .show();
    }

    // ---------- Ajustes ----------

    private void settingsMenu() {
        List<String> opts = new ArrayList<>();
        List<Runnable> acts = new ArrayList<>();
        opts.add("Secciones…");
        acts.add(this::manageSections);
        opts.add("Cambiar fondo de pantalla…");
        acts.add(() -> pickImage(WALL));
        if (wallFile().exists()) {
            opts.add("Quitar fondo de pantalla");
            acts.add(() -> { wallFile().delete(); applyBackground(); });
        }
        opts.add("Sustituir inicio: " + (watcherEnabled() ? "ACTIVADO" : "DESACTIVADO"));
        acts.add(() -> {
            toast("Activa «Lanzador TV (sustituir inicio)» en la lista");
            openSettings(Settings.ACTION_ACCESSIBILITY_SETTINGS);
        });
        opts.add("Organizar en secciones como Projectivy");
        acts.add(() -> { aplicarPlantilla(); build(); toast("Secciones organizadas"); });
        opts.add("Ajustes del televisor");
        acts.add(() -> openSettings(Settings.ACTION_SETTINGS));
        new AlertDialog.Builder(this)
                .setTitle("Ajustes")
                .setItems(opts.toArray(new String[0]), (d, w) -> acts.get(w).run())
                .show();
    }

    private void openSettings(String action) {
        try {
            startActivity(new Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            toast("No disponible en este televisor");
        }
    }

    private boolean watcherEnabled() {
        String s = Settings.Secure.getString(getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return s != null && s.contains(getPackageName() + "/");
    }

    // ---------- Imágenes (fondo e iconos personalizados) ----------

    private File iconFile(String pkg) {
        return new File(new File(getFilesDir(), "iconos"), pkg + ".png");
    }

    private File wallFile() {
        return new File(getFilesDir(), "fondo.jpg");
    }

    private void applyBackground() {
        File f = wallFile();
        Bitmap b = f.exists() ? BitmapFactory.decodeFile(f.getAbsolutePath()) : null;
        bgImage.setImageBitmap(b);
        bgImage.setVisibility(b != null ? View.VISIBLE : View.GONE);
        bgShade.setVisibility(b != null ? View.VISIBLE : View.GONE);
    }

    private String readPermission() {
        return Build.VERSION.SDK_INT >= 33
                ? "android.permission.READ_MEDIA_IMAGES"
                : "android.permission.READ_EXTERNAL_STORAGE";
    }

    /** Elige una imagen: primero la lista propia (cómoda con el mando), si no, el selector del sistema. */
    private void pickImage(String target) {
        pickTarget = target;
        if (Build.VERSION.SDK_INT >= 23
                && checkSelfPermission(readPermission()) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{readPermission()}, REQ_PERM);
            return;
        }
        ownPicker();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode != REQ_PERM) return;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) ownPicker();
        else systemPicker();
    }

    private void ownPicker() {
        List<String> names = new ArrayList<>();
        List<Uri> uris = new ArrayList<>();
        Uri base = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
        try (Cursor c = getContentResolver().query(base,
                new String[]{MediaStore.Images.Media._ID, MediaStore.Images.Media.DISPLAY_NAME},
                null, null, MediaStore.Images.Media.DATE_ADDED + " DESC")) {
            while (c != null && c.moveToNext() && names.size() < 300) {
                uris.add(ContentUris.withAppendedId(base, c.getLong(0)));
                names.add(c.getString(1));
            }
        } catch (Exception ignored) { }

        if (names.isEmpty()) {
            toast("No hay imágenes en el televisor. Abriendo el explorador…");
            systemPicker();
            return;
        }
        names.add("Buscar en otra carpeta…");
        new AlertDialog.Builder(this)
                .setTitle(WALL.equals(pickTarget) ? "Elige el fondo" : "Elige la imagen")
                .setItems(names.toArray(new String[0]), (d, w) -> {
                    if (w == uris.size()) systemPicker();
                    else saveImage(uris.get(w), pickTarget);
                })
                .show();
    }

    private void systemPicker() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("image/*");
        try {
            startActivityForResult(i, REQ_PICK);
        } catch (Exception e) {
            try {
                startActivityForResult(new Intent(Intent.ACTION_GET_CONTENT).setType("image/*"), REQ_PICK);
            } catch (Exception e2) {
                toast("Este televisor no tiene explorador de archivos. Pasa la imagen a la carpeta Descargas.");
            }
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQ_PICK && resultCode == RESULT_OK && data != null && data.getData() != null) {
            saveImage(data.getData(), pickTarget);
        }
    }

    /** Reduce la imagen y la guarda dentro de la app (no depende de que el archivo original siga ahí). */
    private void saveImage(Uri uri, String target) {
        if (target == null) return;
        final boolean wall = WALL.equals(target);
        new Thread(() -> {
            boolean ok = false;
            try {
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    BitmapFactory.decodeStream(in, null, o);
                }
                int maxW = wall ? 1920 : 640;
                int sample = 1;
                while (o.outWidth / (sample * 2) >= maxW) sample *= 2;
                BitmapFactory.Options o2 = new BitmapFactory.Options();
                o2.inSampleSize = sample;
                Bitmap b;
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    b = BitmapFactory.decodeStream(in, null, o2);
                }
                if (b != null) {
                    File dest = wall ? wallFile() : iconFile(target);
                    File dir = dest.getParentFile();
                    if (dir != null) dir.mkdirs();
                    try (FileOutputStream out = new FileOutputStream(dest)) {
                        b.compress(wall ? Bitmap.CompressFormat.JPEG : Bitmap.CompressFormat.PNG, 90, out);
                    }
                    ok = true;
                }
            } catch (Exception ignored) { }
            final boolean done = ok;
            handler.post(() -> {
                if (!done) { toast("No se pudo leer la imagen"); return; }
                if (wall) applyBackground();
                else { focusPkg = target; reload(); }
            });
        }).start();
    }

    // ---------- Datos de secciones ----------

    private Section sectionOf(String pkg) {
        for (Section s : sections) if (s.apps.contains(pkg)) return s;
        return null;
    }

    private Section addSection(String name) {
        for (Section s : sections) if (s.name.equalsIgnoreCase(name)) return s;
        Section s = new Section(name);
        sections.add(s);
        return s;
    }

    private void move(String pkg, Section target) {
        String quedarse = vecino(pkg);   // seguir en la misma sección, no saltar a donde va la app
        for (Section s : sections) s.apps.remove(pkg);
        target.apps.add(pkg);
        focusPkg = quedarse != null ? quedarse : pkg;
        save();
        build();
    }

    /** App de al lado (la siguiente o, si era la última, la anterior) en la misma sección. */
    private String vecino(String pkg) {
        Section s = sectionOf(pkg);
        if (s == null) return null;
        List<String> visibles = new ArrayList<>();
        for (String p : s.apps) if (apps.containsKey(p)) visibles.add(p);
        int i = visibles.indexOf(pkg);
        if (i < 0 || visibles.size() < 2) return null;
        return i + 1 < visibles.size() ? visibles.get(i + 1) : visibles.get(i - 1);
    }

    private void shift(Section s, String pkg, int d) {
        int i = s.apps.indexOf(pkg);
        int j = i + d;
        if (i < 0 || j < 0 || j >= s.apps.size()) return;
        Collections.swap(s.apps, i, j);
        focusPkg = pkg;
        save();
        build();
    }

    /** Secciones como las de Projectivy: se colocan las apps buscándolas por su nombre. */
    private static final String[][] PLANTILLA = {
            {"📺 Tv", "tdt", "iptv", "xiaomi tv", "tv+", "tvm", "pluto", "rakuten"},
            {"🎬 Cine y Series", "kodi", "cineflix", "stremio"},
            {"🍿 Streaming", "netflix", "disney", "prime video", "amazon", "max", "skyshowtime", "movistar", "atresplayer", "rtve", "filmin", "apple tv"},
            {"🎵 Música", "spotify", "smarttube", "youtube", "music", "música"},
            {"💪 Salud", "juanmi", "booster", "fitness", "fit"},
    };

    private static String sinTildes(String t) {
        return java.text.Normalizer.normalize(t == null ? "" : t, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
    }

    private void aplicarPlantilla() {
        List<Section> nuevas = new ArrayList<>();
        Set<String> puestas = new HashSet<>();
        List<App> todas = new ArrayList<>(apps.values());
        Collections.sort(todas, (x, y) -> x.label.compareToIgnoreCase(y.label));
        for (String[] p : PLANTILLA) {
            Section s = new Section(p[0]);
            for (int k = 1; k < p.length; k++) {
                String clave = sinTildes(p[k]);
                for (App a : todas) {
                    if (puestas.contains(a.pkg)) continue;
                    if (sinTildes(a.label).contains(clave) || a.pkg.toLowerCase(Locale.ROOT).contains(clave.replace(" ", ""))) {
                        s.apps.add(a.pkg); puestas.add(a.pkg);
                    }
                }
            }
            nuevas.add(s);
        }
        // Se conservan las secciones propias con las apps que no se han colocado
        for (Section old : sections) {
            boolean dePlantilla = false;
            for (Section n : nuevas) if (sinTildes(n.name).endsWith(sinTildes(old.name))) dePlantilla = true;
            Section s = dePlantilla ? null : new Section(old.name);
            for (String pkg : old.apps) {
                if (puestas.contains(pkg)) continue;
                if (s == null) { for (Section n : nuevas) if (sinTildes(n.name).endsWith(sinTildes(old.name))) { n.apps.add(pkg); puestas.add(pkg); } }
                else { s.apps.add(pkg); puestas.add(pkg); }
            }
            if (s != null && !s.apps.isEmpty()) nuevas.add(s);
        }
        sections.clear();
        sections.addAll(nuevas);
        save();
    }

    private void loadSections() {
        sections.clear();
        String json = prefs.getString("sections", null);
        if (json == null) {
            // Primera vez: secciones por defecto con apps conocidas
            Section cine = new Section("Cine");
            Collections.addAll(cine.apps,
                    "com.disney.disneyplus", "com.amazon.amazonvideo.livingroom",
                    "com.wbd.stream", "com.apple.atve.androidtv.appletv", "com.skyshowtime.skyshowtime.google");
            Section series = new Section("Series");
            Collections.addAll(series.apps,
                    "com.netflix.ninja", "es.plus.yomvi", "com.atresmedia.atresplayer", "es.rtve.play");
            Section musica = new Section("Música");
            Collections.addAll(musica.apps,
                    "com.spotify.tv.android", "com.google.android.youtube.tvmusic", "com.google.android.youtube.tv");
            sections.add(cine);
            sections.add(series);
            sections.add(musica);
            save();
            return;
        }
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                Section s = new Section(o.getString("name"));
                s.icon = o.optString("icon", "");
                JSONArray a = o.getJSONArray("apps");
                for (int k = 0; k < a.length(); k++) s.apps.add(a.getString(k));
                sections.add(s);
            }
        } catch (Exception e) {
            sections.clear();
        }
    }

    private void save() {
        try {
            JSONArray arr = new JSONArray();
            for (Section s : sections) {
                JSONObject o = new JSONObject();
                o.put("name", s.name);
                if (!s.icon.isEmpty()) o.put("icon", s.icon);
                o.put("apps", new JSONArray(s.apps));
                arr.put(o);
            }
            prefs.edit().putString("sections", arr.toString()).apply();
        } catch (Exception ignored) { }
    }

    // ---------- Iconos 3D de las secciones (Fluent Emoji de Microsoft, licencia MIT) ----------

    /** Clave del icono, el emoji al que sustituye y palabras del nombre de la sección que lo eligen solo. */
    private static final String[][] ICONOS = {
            {"tv", "📺", "tv", "tele", "tdt", "canales", "directo"},
            {"cine", "📽", "cine", "pelicula", "peli"},
            {"claqueta", "🎬", "series", "serie"},
            {"camara_cine", "🎥", "video"},
            {"palomitas", "🍿", "streaming", "plataforma"},
            {"auriculares", "🎧", "musica", "music", "podcast"},
            {"musica", "🎵", "canciones"},
            {"radio", "📻", "radio"},
            {"futbol", "⚽", "futbol", "deporte", "sport"},
            {"baloncesto", "🏀", "baloncesto", "nba"},
            {"mando", "🎮", "juego", "game", "consola"},
            {"joystick", "🕹", "arcade", "retro"},
            {"peluche", "🧸", "infantil", "niño", "nino", "kids", "dibujo"},
            {"noticias", "📰", "noticia", "informativo"},
            {"corazon", "❤", "salud", "favorit"},
            {"estrella", "⭐", "destacad", "top"},
            {"brillo", "🌟"},
            {"movil", "📱", "aplicacion", "apps"},
            {"herramientas", "🛠", "herramienta", "utilidad"},
            {"ajustes", "⚙", "ajuste", "sistema", "configura"},
            {"internet", "🌐", "internet", "navegador", "web"},
            {"mundo", "🌍", "mundo", "viaje", "documental"},
            {"foto", "📷", "foto", "galeria", "imagen"},
            {"libros", "📚", "libro", "lectura", "educa"},
            {"casa", "🏠", "casa", "hogar", "domotica"},
            {"fuego", "🔥", "popular", "tendencia"},
            {"cohete", "🚀"},
            {"antena", "📡", "iptv", "satelite"},
            {"micro", "🎤", "karaoke"},
            {"guitarra", "🎸", "concierto"},
            {"piano", "🎹"},
            {"trofeo", "🏆", "liga", "champions"},
            {"dado", "🎲"},
            {"entradas", "🎟", "evento"},
            {"carpeta", "📁", "archivo", "fichero"},
            {"chispas", "✨", "nuevo"},
            {"cinta", "📼", "clasico"},
            {"dvd", "📀", "dvd"},
            {"portatil", "💻", "ordenador", "trabajo"},
            {"fantasma", "👻", "terror", "miedo"},
            {"alien", "👽", "ciencia ficcion", "anime"},
            {"unicornio", "🦄"},
            {"coche", "🏎", "f1", "motor", "formula"},
            {"bombilla", "💡", "idea"},
            {"fiesta", "🎉", "fiesta"},
            {"corona", "👑", "premium", "vip"},
            {"regalo", "🎁", "gratis"},
            {"cocina", "🍳", "cocina", "receta"},
            {"gorro", "🎓", "curso", "aprender"},
            {"candado", "🔒", "privad", "adulto"},
            {"huellas", "🐾", "animal", "mascota"},
            {"zapatilla", "👟", "fitness", "gym", "fit", "entrena"},
            {"caja", "📦", "otras"},
            {"gafas", "🕶"},
    };

    private int resIcono(String clave) {
        return getResources().getIdentifier("sec_" + clave, "drawable", getPackageName());
    }

    /** Icono de la sección: el elegido, el que sustituye al emoji del nombre o uno según sus palabras. */
    private String iconoSeccion(Section s) {
        if ("-".equals(s.icon)) return null;
        if (!s.icon.isEmpty() && resIcono(s.icon) != 0) return s.icon;
        String n = s.name.replace("\uFE0F", "").trim();
        for (String[] i : ICONOS) if (n.startsWith(i[1])) return i[0];
        String t = sinTildes(sinEmoji(n));
        for (String[] i : ICONOS)
            for (int k = 2; k < i.length; k++)
                if ((" " + t + " ").matches(".*[^a-z0-9]" + java.util.regex.Pattern.quote(i[k]) + ".*")) return i[0];
        return null;
    }

    /** Quita emojis y símbolos del principio del nombre («📺 Tv» → «Tv»). */
    private static String sinEmoji(String t) {
        int i = 0;
        while (i < t.length()) {
            int c = t.codePointAt(i);
            if (Character.isLetterOrDigit(c)) break;
            i += Character.charCount(c);
        }
        String r = t.substring(i).trim();
        return r.isEmpty() ? t : r;
    }

    /** Galería para elegir el icono de una sección con el mando. */
    private void elegirIcono(Section s) {
        android.widget.GridView g = new android.widget.GridView(this);
        g.setNumColumns(6);
        g.setVerticalSpacing(dp(6));
        g.setHorizontalSpacing(dp(6));
        g.setPadding(dp(12), dp(12), dp(12), dp(12));
        g.setSelector(new GradientDrawable() {{ setColor(0x553D8BFF); setCornerRadius(dp(14)); }});
        g.setDrawSelectorOnTop(false);
        final List<String> claves = new ArrayList<>();
        claves.add("-");
        for (String[] i : ICONOS) claves.add(i[0]);
        g.setAdapter(new android.widget.BaseAdapter() {
            @Override public int getCount() { return claves.size(); }
            @Override public Object getItem(int p) { return claves.get(p); }
            @Override public long getItemId(int p) { return p; }
            @Override public View getView(int p, View v, android.view.ViewGroup parent) {
                String k = claves.get(p);
                if ("-".equals(k)) {
                    TextView tv = new TextView(MainActivity.this);
                    tv.setText("Sin\nicono");
                    tv.setGravity(Gravity.CENTER);
                    tv.setTextSize(13);
                    tv.setLayoutParams(new android.widget.AbsListView.LayoutParams(dp(64), dp(64)));
                    return tv;
                }
                ImageView iv = new ImageView(MainActivity.this);
                iv.setImageResource(resIcono(k));
                iv.setPadding(dp(6), dp(6), dp(6), dp(6));
                iv.setLayoutParams(new android.widget.AbsListView.LayoutParams(dp(64), dp(64)));
                if (k.equals(iconoSeccion(s))) iv.setBackground(new GradientDrawable() {{ setStroke(dp(2), 0xFF3D8BFF); setCornerRadius(dp(14)); }});
                return iv;
            }
        });
        AlertDialog dlg = new AlertDialog.Builder(this)
                .setTitle("Icono de «" + sinEmoji(s.name) + "»")
                .setView(g)
                .setNeutralButton("Automático", (d, w) -> { s.icon = ""; save(); build(); })
                .setNegativeButton("Cancelar", null)
                .create();
        g.setOnItemClickListener((parent, v, p, id) -> {
            s.icon = claves.get(p);
            // si el nombre llevaba un emoji delante, se quita: ya lo representa el icono
            if (!"-".equals(s.icon)) s.name = sinEmoji(s.name);
            save(); build(); dlg.dismiss();
        });
        dlg.show();
        int sel = claves.indexOf(iconoSeccion(s));
        if (sel > 0) g.setSelection(sel);
        g.requestFocus();
    }

    // ---------- Utilidades ----------

    private void updateClock() {
        Date now = new Date();
        clock.setText(new SimpleDateFormat("HH:mm", Locale.getDefault()).format(now));
        String d = new SimpleDateFormat("EEEE, d 'de' MMMM", Locale.getDefault()).format(now);
        if (!d.isEmpty()) d = d.substring(0, 1).toUpperCase(Locale.getDefault()) + d.substring(1);
        date.setText(d);
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
