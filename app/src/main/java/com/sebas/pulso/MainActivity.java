package com.sebas.pulso;

import android.app.*;
import android.content.*;
import android.database.Cursor;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.concurrent.*;
import org.json.*;
import org.schabi.newpipe.extractor.NewPipe;
import org.schabi.newpipe.extractor.ServiceList;
import org.schabi.newpipe.extractor.stream.*;

/** Pantalla principal: construye la interfaz y coordina biblioteca, descargas y ajustes. */
public class MainActivity extends Activity {
  // PLAYER es una vista superpuesta. Las otras tres páginas tienen pestañas.
  private static final int PAGE_LIBRARY = 0;
  private static final int PAGE_PLAYER = 1;
  private static final int PAGE_DOWNLOADS = 2;
  private static final int PAGE_SETTINGS = 3;
  private static final int PAGE_COUNT = 4;
  private static final long PLAYER_REFRESH_MS = 500;
  private final int BG = Color.rgb(8, 8, 8),
      CARD = Color.rgb(26, 20, 20),
      GOLD = Color.rgb(201, 173, 114),
      RED = Color.rgb(87, 25, 35),
      MUTED = Color.rgb(191, 179, 164);
  private ThemePalette palette;
  private final Map<TextView, Integer> textRoles = new WeakHashMap<>();
  private final Map<View, Integer> backgroundRoles = new WeakHashMap<>();
  private final Set<View> roundedViews = Collections.newSetFromMap(new WeakHashMap<>());
  private final Set<Button> themedButtons = Collections.newSetFromMap(new WeakHashMap<>());
  private final Set<TextView> metalLabels = Collections.newSetFromMap(new WeakHashMap<>());
  private TextView themeName;
  private Switch automatic;
  private PlaybackHeaderView brandLogo;
  private VisualizerPermission visualizerPermission;
  private boolean foreground;
  private LinearLayout root, songs;
  private TextView now, status, time;
  private Button play, download;
  private WaveSeekBar seek;
  private EditText link;
  private PlayerService player;
  private boolean bound, seeking;
  private final ArrayList<Track> tracks = new ArrayList<>();
  private LibraryStore libraryStore;
  private TrackDownloader trackDownloader;
  private Updater updater;
  private CoverArt covers;
  private final ViewGroup[] pages = new ViewGroup[PAGE_COUNT];
  private final TextView[] tabs = new TextView[PAGE_COUNT];
  private int selectedTab;
  private boolean navigationReady;
  private ImageView playerCover, miniCover;
  private TextView artist, miniTitle, miniSubtitle, libraryCount;
  private Button saveOnlineButton;
  private String savedQuality = "";
  private final Set<Button> primaryButtons = Collections.newSetFromMap(new WeakHashMap<>());
  private Button duplicatesButton;
  private Button miniPlay;
  private Button shuffleButton;
  private boolean playerExpanded, gestureEligible, gestureConsumed;
  private float gestureX, gestureY;
  private LinearLayout miniPlayer;
  private Track coverTarget;
  private String shownCover = "";

  private final Handler handler = new Handler(Looper.getMainLooper());
  // Trabajo con archivos y audio. Se ejecuta de forma secuencial para evitar dos descargas
  // simultáneas.
  private final ExecutorService jobs = Executors.newSingleThreadExecutor();
  private final DownloadQueue downloadQueue = new DownloadQueue();
  // Consultas de YouTube, separadas para no bloquear la pantalla ni la copia de audio.
  private final ExecutorService lookups = Executors.newSingleThreadExecutor();
  private EditText query;
  private Button searchButton, moreResults, downloadAll, cancelBatch, listToggle;
  private TextView searchStatus, queueCount;
  private LinearLayout searchRows, queueRows, linksPanel, queuePanel, resultPanel, downloadProgress;
  private final List<Button> queueButtons = new ArrayList<>();
  private final List<StreamInfoItem> searchVideos = new ArrayList<>();
  private String searchTerm = "";
  private org.schabi.newpipe.extractor.Page nextSearchPage;
  private boolean lookupBusy, bulkLoading;
  private volatile boolean lookupCancelled;
  private File exportFile;
  private volatile boolean cancelled, busy;
  private final ServiceConnection connection =
      new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName n, IBinder b) {
          player = ((PlayerService.LocalBinder) b).get();
          bound = true;
          player.setQueue(tracks);
          refreshPlaybackHeader();
        }

        @Override
        public void onServiceDisconnected(ComponentName n) {
          player = null;
          bound = false;
          brandLogo.setPlayback(false, 0);
        }
      };

  // Al abrir Pulso, recupera los datos, prepara la interfaz y conecta el servicio de música.
  @Override
  public void onCreate(Bundle state) {
    super.onCreate(state);
    libraryStore = new LibraryStore(getPreferences(MODE_PRIVATE));
    visualizerPermission = new VisualizerPermission(this, getPreferences(MODE_PRIVATE));
    trackDownloader = new TrackDownloader(getFilesDir());
    loadTheme();
    setVolumeControlStream(android.media.AudioManager.STREAM_MUSIC);
    getWindow().setStatusBarColor(palette.background);
    getWindow().setNavigationBarColor(palette.background);
    loadLibrary();
    covers = new CoverArt(this);
    covers.setAccent(palette.accent);
    NewPipe.init(new Net());
    build();
    bindService(new Intent(this, PlayerService.class), connection, BIND_AUTO_CREATE);
    if (Build.VERSION.SDK_INT >= 33
        && checkSelfPermission("android.permission.POST_NOTIFICATIONS")
            != android.content.pm.PackageManager.PERMISSION_GRANTED)
      requestPermissions(new String[] {"android.permission.POST_NOTIFICATIONS"}, 9);
    acceptShare(getIntent());
    handler.post(tick);
  }

  // Adapta las medidas a la densidad de la pantalla.
  private int dp(int n) {
    return (int) (n * getResources().getDisplayMetrics().density);
  }

  private TextView text(String s, int size, int color) {
    TextView t = new TextView(this);
    t.setText(s);
    t.setTextSize(size);
    textRoles.put(t, color);
    t.setTextColor(themeColor(color));
    t.setPadding(0, dp(5), 0, dp(5));
    return t;
  }

  // Obtiene el color equivalente para el tema elegido.
  private int themeColor(int role) {
    if (role == BG) return palette.background;
    if (role == CARD) return palette.card();
    if (role == GOLD) return palette.accent;
    if (role == RED) return palette.button;
    if (role == MUTED) return palette.muted();
    if (role == Color.WHITE) return ThemePalette.foreground(palette.background);
    return role;
  }

  private void background(View v, int role, boolean round) {
    backgroundRoles.put(v, role);
    if (round) roundedViews.add(v);
    else roundedViews.remove(v);
    paintBackground(v, role, round);
  }

  private void paintBackground(View v, int role, boolean round) {
    GradientDrawable d = new GradientDrawable();
    d.setColor(themeColor(role));
    if (round) {
      d.setCornerRadius(dp(14));
      if (role == CARD) d.setStroke(dp(1), ThemePalette.mix(palette.card(), ThemePalette.foreground(palette.background), .08f));
    }
    v.setBackground(d);
  }

  private void rounded(View v, int color) {
    background(v, color, true);
  }

  private GradientDrawable metallicRed(boolean selected) {
    int base =
        selected ? ThemePalette.mix(palette.background, palette.button, .35f) : palette.button;
    GradientDrawable d = new GradientDrawable();
    d.setColor(base);
    d.setCornerRadius(dp(13));
    d.setStroke(dp(1), ThemePalette.mix(base, selected ? palette.accent : ThemePalette.foreground(base), selected ? .40f : .13f));
    return d;
  }

  private void paintGold(TextView view) {
    int h = view.getHeight();
    if (h <= 0) return;
    int[] colors =
        palette.original()
            ? new int[] {0xffa98b53, 0xffe1cb9c, GOLD, 0xffa98b53}
            : new int[] {
              ThemePalette.mix(palette.accent, Color.BLACK, .16f),
              ThemePalette.mix(palette.accent, Color.WHITE, .30f),
              palette.accent,
              ThemePalette.mix(palette.accent, Color.BLACK, .16f)
            };
    view.getPaint()
        .setShader(
            new android.graphics.LinearGradient(
                0,
                0,
                0,
                h,
                colors,
                new float[] {0, .38f, .58f, 1},
                android.graphics.Shader.TileMode.CLAMP));
    view.invalidate();
  }

  private void goldMetal(TextView view) {
    metalLabels.add(view);
    view.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> paintGold(view));
  }

  private void paintButton(Button b) {
    boolean primary = primaryButtons.contains(b);
    b.setTextColor(ThemePalette.foreground(primary ? palette.accent : palette.button));
    android.graphics.drawable.StateListDrawable states =
        new android.graphics.drawable.StateListDrawable();
    GradientDrawable fill = metallicRed(false);
    GradientDrawable disabled = metallicRed(false);
    if (primary) {
      fill.setColor(palette.accent);
      disabled.setColor(palette.accent);
    }
    disabled.setAlpha(110);
    states.addState(new int[] {-android.R.attr.state_enabled}, disabled);
    states.addState(new int[] {}, fill);
    GradientDrawable mask = new GradientDrawable();
    mask.setColor(Color.WHITE);
    mask.setCornerRadius(dp(13));
    b.setBackground(
        new android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf((palette.accent & 0xffffff) | 0x26000000),
            states,
            mask));
  }

  private Button button(String s, Runnable r) {
    Button b = new Button(this);
    b.setText(s);
    b.setAllCaps(false);
    b.setTextSize(14);
    b.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
    b.setPadding(dp(10), dp(8), dp(10), dp(8));
    themedButtons.add(b);
    paintButton(b);
    b.setOnClickListener(
        v -> {
          pressFeedback(b);
          r.run();
        });
    return b;
  }

  private Button primaryButton(String title, Runnable action) {
    Button b = button(title, action);
    primaryButtons.add(b);
    paintButton(b);
    return b;
  }

  private void spacedButton(LinearLayout parent, Button b) {
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.setMargins(0, dp(10), 0, 0);
    b.setMinHeight(dp(48));
    parent.addView(b, lp);
  }

  private void togglePanel(View panel) {
    boolean opening = panel.getVisibility() != View.VISIBLE;
    panel.setVisibility(opening ? View.VISIBLE : View.GONE);
    if (opening)
      pages[PAGE_DOWNLOADS].post(
          () -> ((ScrollView) pages[PAGE_DOWNLOADS]).smoothScrollTo(0, panel.getTop()));
  }

  private void downloadStatus(String message) {
    status.setText(message);
    downloadProgress.setVisibility(View.VISIBLE);
  }

  // Recupera los colores guardados o usa el tema clásico.
  private void loadTheme() {
    boolean custom = getPreferences(0).getBoolean("theme.custom", false);
    palette =
        custom
            ? new ThemePalette(
                getPreferences(0).getInt("theme.background", BG),
                getPreferences(0).getInt("theme.button", RED),
                getPreferences(0).getInt("theme.accent", GOLD))
            : new ThemePalette(BG, RED, GOLD);
  }

  // Guarda la elección y actualiza los colores de la pantalla.
  private void saveTheme(ThemePalette colors, boolean custom) {
    palette = colors;
    android.content.SharedPreferences.Editor e =
        getPreferences(0).edit().putBoolean("theme.custom", custom);
    if (custom)
      e.putInt("theme.background", colors.background)
          .putInt("theme.button", colors.button)
          .putInt("theme.accent", colors.accent);
    e.apply();
    applyTheme();
  }

  private void paintSeek() {
    seek.setWaveColors(palette.accent, palette.muted());
    seek.setProgressTintList(android.content.res.ColorStateList.valueOf(palette.accent));
    seek.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(palette.muted()));
    GradientDrawable thumb =
        new GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            new int[] {
              ThemePalette.mix(palette.accent, Color.WHITE, .30f),
              palette.accent,
              ThemePalette.mix(palette.accent, Color.BLACK, .30f)
            });
    thumb.setShape(GradientDrawable.OVAL);
    thumb.setSize(dp(20), dp(20));
    thumb.setStroke(dp(1), ThemePalette.mix(palette.accent, Color.BLACK, .30f));
    seek.setThumb(thumb);
  }

  private void paintSwitch() {
    automatic.setTextColor(themeColor(MUTED));
    automatic.setThumbTintList(
        new android.content.res.ColorStateList(
            new int[][] {new int[] {android.R.attr.state_checked}, new int[] {}},
            new int[] {palette.accent, palette.muted()}));
    automatic.setTrackTintList(
        new android.content.res.ColorStateList(
            new int[][] {new int[] {android.R.attr.state_checked}, new int[] {}},
            new int[] {palette.button, palette.card()}));
  }

  // Repinta las vistas existentes para aplicar el tema durante la reproducción.
  private void applyTheme() {
    getWindow().setStatusBarColor(palette.background);
    getWindow().setNavigationBarColor(palette.background);
    int flags = getWindow().getDecorView().getSystemUiVisibility();
    int light = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
    getWindow()
        .getDecorView()
        .setSystemUiVisibility(
            ThemePalette.foreground(palette.background) == 0xff101010
                ? flags | light
                : flags & ~light);
    for (Map.Entry<View, Integer> e : backgroundRoles.entrySet())
      paintBackground(e.getKey(), e.getValue(), roundedViews.contains(e.getKey()));
    for (Map.Entry<TextView, Integer> e : textRoles.entrySet()) {
      TextView v = e.getKey();
      v.setTextColor(themeColor(e.getValue()));
      if (v instanceof EditText) {
        ((EditText) v).setHintTextColor(palette.muted());
        v.setBackgroundTintList(android.content.res.ColorStateList.valueOf(palette.accent));
      }
    }
    for (Button b : themedButtons) paintButton(b);
    for (TextView v : metalLabels) paintGold(v);
    paintSeek();
    paintSwitch();
    for (int i : new int[] {PAGE_LIBRARY, PAGE_DOWNLOADS, PAGE_SETTINGS}) {
      tabs[i].setTextColor(themeColor(i == selectedTab ? GOLD : MUTED));
      if (i == selectedTab) tabs[i].setBackground(metallicRed(true));
    }
    brandLogo.setAccent(palette.accent);
    covers.setAccent(palette.accent);
    refreshShuffle();
    themeName.setText(
        getPreferences(0).getBoolean("theme.custom", false)
            ? "Tema actual: Personalizado"
            : "Tema actual: Pulso clásico");
  }

  // Crea los controles de apariencia de Ajustes.
  private void buildAppearance() {
    LinearLayout appearance = section();
    appearance.addView(text("Apariencia", 21, Color.WHITE));
    themeName =
        text(
            getPreferences(0).getBoolean("theme.custom", false)
                ? "Tema actual: Personalizado"
                : "Tema actual: Pulso clásico",
            13,
            GOLD);
    appearance.addView(themeName);
    appearance.addView(
        text("Fondo: negro · Botones: rojo · Detalles: dorado en el tema clásico.", 12, MUTED));
    spacedButton(
        appearance,
        button(
            "Escoger tema",
            () ->
                new AlertDialog.Builder(this)
                    .setTitle("Tema de Pulso")
                    .setSingleChoiceItems(
                        new String[] {"Pulso clásico · predeterminado", "Personalizado"},
                        getPreferences(0).getBoolean("theme.custom", false) ? 1 : 0,
                        (d, w) -> {
                          d.dismiss();
                          if (w == 0) saveTheme(new ThemePalette(BG, RED, GOLD), false);
                          else
                            saveTheme(
                                new ThemePalette(
                                    getPreferences(0)
                                        .getInt("theme.background", palette.background),
                                    getPreferences(0).getInt("theme.button", palette.button),
                                    getPreferences(0).getInt("theme.accent", palette.accent)),
                                true);
                        })
                    .setNegativeButton("Cerrar", null)
                    .show()));
    spacedButton(appearance, button("Fondo y superficies", () -> chooseThemeColor(0)));
    spacedButton(appearance, button("Botones y apartados activos", () -> chooseThemeColor(1)));
    spacedButton(
        appearance, button("Detalles, iconos y barra de progreso", () -> chooseThemeColor(2)));
    spacedButton(appearance, button("Permiso del visualizador", visualizerPermission::request));
  }

  // Permite elegir un color con barras RGB o escribir su código hexadecimal.
  private void chooseThemeColor(int role) {
    int color = role == 0 ? palette.background : role == 1 ? palette.button : palette.accent;
    String title =
        role == 0 ? "Color de fondo" : role == 1 ? "Color de botones" : "Color de detalles";
    ColorPickerDialog.show(
        this,
        title,
        color,
        value ->
            saveTheme(
                new ThemePalette(
                    role == 0 ? value : palette.background,
                    role == 1 ? value : palette.button,
                    role == 2 ? value : palette.accent),
                true));
  }

  // Respeta la configuración de animaciones de Android.
  private boolean motionEnabled() {
    return android.animation.ValueAnimator.areAnimatorsEnabled();
  }

  // Anima brevemente un control cuando se pulsa.
  private void pressFeedback(View view) {
    view.animate().cancel();
    view.setScaleX(1);
    view.setScaleY(1);
    view.setAlpha(1);
    if (!motionEnabled() || !view.isShown()) return;
    view.setScaleX(.96f);
    view.setScaleY(.96f);
    view.animate()
        .scaleX(1)
        .scaleY(1)
        .setStartDelay(0)
        .setDuration(170)
        .setInterpolator(new android.view.animation.DecelerateInterpolator())
        .start();
  }

  // Muestra una vista con una transición suave.
  private void reveal(View view, float offsetX, float offsetY) {
    view.animate().cancel();
    view.setScaleX(1);
    view.setScaleY(1);
    view.setAlpha(1);
    view.setTranslationX(0);
    view.setTranslationY(0);
    if (!motionEnabled() || !view.isShown()) return;
    view.setAlpha(.55f);
    view.setTranslationX(offsetX);
    view.setTranslationY(offsetY);
    view.animate()
        .alpha(1)
        .translationX(0)
        .translationY(0)
        .setStartDelay(0)
        .setDuration(200)
        .setInterpolator(new android.view.animation.DecelerateInterpolator())
        .start();
  }

  private void updateAnimatedText(TextView view, String value) {
    if (value.contentEquals(view.getText())) return;
    view.setText(value);
    reveal(view, 0, 0);
  }

  private LinearLayout section() {
    LinearLayout box = new LinearLayout(this);
    box.setOrientation(LinearLayout.VERTICAL);
    box.setPadding(dp(18), dp(14), dp(18), dp(14));
    rounded(box, CARD);
    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
    lp.setMargins(0, dp(12), 0, dp(8));
    root.addView(box, lp);
    return box;
  }

  private ImageView cover(int size) {
    ImageView image = new ImageView(this);
    image.setScaleType(ImageView.ScaleType.CENTER_CROP);
    image.setImageResource(R.drawable.cover_placeholder);
    rounded(image, CARD);
    image.setClipToOutline(true);
    image.setContentDescription("Portada de la canción");
    image.setLayoutParams(new LinearLayout.LayoutParams(dp(size), dp(size)));
    return image;
  }

  private void page(int index, FrameLayout container) {
    ScrollView sc = new ScrollView(this);
    sc.setFillViewport(true);
    sc.setClipToPadding(false);
    background(sc, BG, false);
    root = new LinearLayout(this);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setPadding(dp(20), dp(12), dp(20), dp(24));
    sc.addView(root);
    container.addView(sc, new FrameLayout.LayoutParams(-1, -1));
    pages[index] = sc;
  }

  private void heading(String title, String subtitle) {
    TextView h = text(title, 30, Color.WHITE);
    h.setTypeface(null, Typeface.BOLD);
    root.addView(h);
    if (!subtitle.isEmpty()) root.addView(text(subtitle, 14, MUTED));
  }

  // Cambia entre Biblioteca, Descargas y Ajustes.
  private void selectTab(int index) {
    if (index == PAGE_PLAYER) {
      setPlayerExpanded(true, true);
      return;
    }
    if (index != PAGE_LIBRARY && index != PAGE_DOWNLOADS && index != PAGE_SETTINGS)
      index = PAGE_LIBRARY;
    boolean changed = navigationReady && selectedTab != index;
    int previous = selectedTab;
    if (playerExpanded) setPlayerExpanded(false, false);
    selectedTab = index;
    for (int i = 0; i < PAGE_COUNT; i++) {
      if (i != PAGE_PLAYER) {
        pages[i].animate().cancel();
        pages[i].setAlpha(1);
        pages[i].setTranslationX(0);
        pages[i].setTranslationY(0);
        pages[i].setVisibility(i == index ? View.VISIBLE : View.GONE);
      }
      if (tabs[i] != null) {
        tabs[i].setTextColor(themeColor(i == index ? GOLD : MUTED));
        tabs[i].setTypeface(null, i == index ? Typeface.BOLD : Typeface.NORMAL);
        if (i == index) tabs[i].setBackground(metallicRed(true));
        else rounded(tabs[i], BG);
        tabs[i].setSelected(i == index);
      }
    }
    pages[PAGE_PLAYER].setVisibility(View.GONE);
    miniPlayer.setVisibility(View.VISIBLE);
    if (changed) {
      reveal(pages[index], dp(index > previous ? 12 : -12), 0);
      pressFeedback(tabs[index]);
    }
  }

  // Abre o reduce el reproductor con una animación opcional.
  private void setPlayerExpanded(boolean expanded, boolean animate) {
    if (pages[PAGE_PLAYER] == null || miniPlayer == null) return;
    animate = animate && motionEnabled();
    playerExpanded = expanded;
    pages[PAGE_PLAYER].animate().cancel();
    pages[PAGE_PLAYER].setAlpha(1);
    miniPlayer.animate().cancel();
    miniPlayer.setAlpha(1);
    if (expanded) {
      hideKeyboard();
      pages[PAGE_PLAYER].setVisibility(View.VISIBLE);
      pages[PAGE_PLAYER].bringToFront();
      miniPlayer.setVisibility(View.GONE);
      if (animate) {
        pages[PAGE_PLAYER].setTranslationY(Math.max(dp(160), pages[PAGE_PLAYER].getHeight()));
        pages[PAGE_PLAYER]
            .animate()
            .translationY(0)
            .setStartDelay(0)
            .setDuration(300)
            .setInterpolator(new android.view.animation.DecelerateInterpolator())
            .start();
      } else pages[PAGE_PLAYER].setTranslationY(0);
    } else {
      miniPlayer.setVisibility(View.VISIBLE);
      if (animate) {
        reveal(miniPlayer, 0, 0);
        pages[PAGE_PLAYER]
            .animate()
            .translationY(Math.max(dp(160), pages[PAGE_PLAYER].getHeight()))
            .setStartDelay(0)
            .setDuration(240)
            .setInterpolator(new android.view.animation.AccelerateDecelerateInterpolator())
            .withEndAction(
                () -> {
                  if (!playerExpanded) {
                    pages[PAGE_PLAYER].setVisibility(View.GONE);
                    pages[PAGE_PLAYER].setTranslationY(0);
                  }
                })
            .start();
      } else {
        pages[PAGE_PLAYER].setVisibility(View.GONE);
        pages[PAGE_PLAYER].setTranslationY(0);
      }
    }
  }

  private boolean inside(View v, float x, float y) {
    android.graphics.Rect r = new android.graphics.Rect();
    return v != null && v.getGlobalVisibleRect(r) && r.contains((int) x, (int) y);
  }

  // Reconoce gestos sobre el reproductor y evita que también activen un botón.
  @Override
  public boolean dispatchTouchEvent(MotionEvent e) {
    int action = e.getActionMasked();
    if (action == MotionEvent.ACTION_DOWN) {
      gestureX = e.getRawX();
      gestureY = e.getRawY();
      gestureConsumed = false;
      gestureEligible =
          playerExpanded
              ? inside(pages[PAGE_PLAYER], gestureX, gestureY) && !inside(seek, gestureX, gestureY)
              : inside(miniPlayer, gestureX, gestureY);
    }
    if (action == MotionEvent.ACTION_POINTER_DOWN) gestureEligible = false;
    if (action == MotionEvent.ACTION_MOVE && gestureEligible && !gestureConsumed) {
      PlayerGesture.Action swipe =
          PlayerGesture.resolve(
              e.getRawX() - gestureX, e.getRawY() - gestureY, dp(48), playerExpanded);
      if (swipe != PlayerGesture.Action.NONE) {
        MotionEvent cancel = MotionEvent.obtain(e);
        cancel.setAction(MotionEvent.ACTION_CANCEL);
        super.dispatchTouchEvent(cancel);
        cancel.recycle();
        gestureConsumed = true;
        switch (swipe) {
          case NEXT:
            if (player != null) player.next();
            break;
          case PREVIOUS:
            if (player != null) player.skipPrevious();
            break;
          case EXPAND:
            setPlayerExpanded(true, true);
            break;
          case COLLAPSE:
            setPlayerExpanded(false, true);
            break;
          default:
            break;
        }
      }
    }
    if (gestureConsumed) {
      if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL)
        gestureEligible = false;
      return true;
    }
    if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL)
      gestureEligible = false;
    return super.dispatchTouchEvent(e);
  }

  @Override
  public void onBackPressed() {
    if (playerExpanded) setPlayerExpanded(false, true);
    else super.onBackPressed();
  }

  // Inicia el servicio y alterna entre reproducir y pausar.
  private void togglePlayback() {
    if (player != null) {
      startService(new Intent(this, PlayerService.class));
      player.toggle();
    }
  }

  // Construye las pantallas, los controles y la navegación en Java.
  private void build() {
    LinearLayout shell = buildShell();
    buildBrandHeader(shell);
    FrameLayout container = buildPageContainer(shell);
    buildLibraryPage(container);
    buildExpandedPlayerPage(container);
    page(PAGE_DOWNLOADS, container);
    buildDownloads();
    buildSettingsPage(container);
    buildMiniPlayer(shell);
    buildNavigation(shell);
    int initialTab = getPreferences(0).getInt("tab", 0);
    selectTab(initialTab == PAGE_PLAYER ? PAGE_LIBRARY : initialTab);
    navigationReady = true;
    applyTheme();
  }

  /** Contenedor general y espacio para las barras del sistema Android. */
  private LinearLayout buildShell() {
    LinearLayout shell = new LinearLayout(this);
    shell.setOrientation(LinearLayout.VERTICAL);
    background(shell, BG, false);
    shell.setFocusableInTouchMode(true);
    setContentView(shell);
    shell.setOnApplyWindowInsetsListener(
        (v, insets) -> {
          v.setPadding(0, insets.getSystemWindowInsetTop(), 0, insets.getSystemWindowInsetBottom());
          return insets;
        });
    return shell;
  }

  /** La marca y el visualizador comparten tamaño y posición en todas las pantallas. */
  private void buildBrandHeader(LinearLayout shell) {
    LinearLayout brand = new LinearLayout(this);
    brand.setOrientation(LinearLayout.VERTICAL);
    brand.setGravity(Gravity.CENTER);
    brand.setPadding(dp(20), dp(8), dp(20), dp(4));
    shell.addView(brand, new LinearLayout.LayoutParams(-1, -2));
    brandLogo = new PlaybackHeaderView(this);
    brandLogo.setAccent(palette.accent);
    brand.addView(brandLogo, new LinearLayout.LayoutParams(-1, dp(38)));
  }

  /** Las páginas comparten este espacio y se alternan mediante su visibilidad. */
  private FrameLayout buildPageContainer(LinearLayout shell) {
    FrameLayout container = new FrameLayout(this);
    shell.addView(container, new LinearLayout.LayoutParams(-1, 0, 1));

    return container;
  }

  /** Pantalla que muestra las canciones guardadas y el botón de importación. */
  private void buildLibraryPage(FrameLayout container) {
    page(PAGE_LIBRARY, container);
    heading("Tu biblioteca", "Música guardada en tu teléfono");
    LinearLayout libraryRow = new LinearLayout(this);
    libraryRow.setGravity(Gravity.CENTER_VERTICAL);
    root.addView(libraryRow);
    libraryCount = text("0 canciones", 13, MUTED);
    libraryRow.addView(libraryCount, new LinearLayout.LayoutParams(0, -2, 1));
    libraryRow.addView(button("+ Importar", this::pick));
    duplicatesButton = button("Revisar duplicados", this::reviewDuplicates);
    spacedButton(root, duplicatesButton);
    songs = new LinearLayout(this);
    songs.setOrientation(LinearLayout.VERTICAL);
    root.addView(songs);

    renderSongs();
  }

  /** Reproductor grande; el área de portada recibe el espacio restante de la pantalla. */
  private void buildExpandedPlayerPage(FrameLayout container) {
    FrameLayout playerPage = new FrameLayout(this);
    background(playerPage, BG, false);
    container.addView(playerPage, new FrameLayout.LayoutParams(-1, -1));
    pages[PAGE_PLAYER] = playerPage;
    root = new LinearLayout(this);
    root.setOrientation(LinearLayout.VERTICAL);
    root.setPadding(dp(20), 0, dp(20), dp(8));
    playerPage.addView(root, new FrameLayout.LayoutParams(-1, -1));
    TextView handle = text("━", 24, GOLD);
    handle.setPadding(0, 0, 0, 0);
    handle.setGravity(Gravity.CENTER);
    handle.setContentDescription("Reducir reproductor");
    handle.setOnClickListener(v -> setPlayerExpanded(false, true));
    root.addView(handle, new LinearLayout.LayoutParams(-1, dp(32)));
    LinearLayout box = new LinearLayout(this);
    box.setOrientation(LinearLayout.VERTICAL);
    box.setPadding(dp(16), dp(8), dp(16), dp(12));
    rounded(box, CARD);
    root.addView(box, new LinearLayout.LayoutParams(-1, 0, 1));
    FrameLayout artSpace = new FrameLayout(this);
    LinearLayout.LayoutParams spaceLp = new LinearLayout.LayoutParams(-1, 0, 1);
    spaceLp.setMargins(0, 0, 0, dp(8));
    box.addView(artSpace, spaceLp);
    playerCover = cover(0);
    artSpace.addView(playerCover, new FrameLayout.LayoutParams(0, 0, Gravity.CENTER));
    artSpace.addOnLayoutChangeListener(
        (v, l, t, r, b, ol, ot, or, ob) -> {
          int size = Math.max(0, Math.min(dp(300), Math.min(r - l, b - t)));
          FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) playerCover.getLayoutParams();
          if (lp.width != size || lp.height != size) {
            lp.width = size;
            lp.height = size;
            playerCover.setLayoutParams(lp);
          }
        });
    now = text("Elige una canción", 21, Color.WHITE);
    now.setTypeface(null, Typeface.BOLD);
    now.setMaxLines(2);
    now.setEllipsize(android.text.TextUtils.TruncateAt.END);
    box.addView(now);
    artist = text("Tu biblioteca", 14, MUTED);
    artist.setMaxLines(1);
    artist.setEllipsize(android.text.TextUtils.TruncateAt.END);
    box.addView(artist);
    seek = new WaveSeekBar(this);
    paintSeek();
    box.addView(seek, new LinearLayout.LayoutParams(-1, dp(40)));
    time = text("0:00 / 0:00", 12, MUTED);
    box.addView(time);
    seek.setOnSeekBarChangeListener(
        new SeekBar.OnSeekBarChangeListener() {
          public void onProgressChanged(SeekBar s, int p, boolean user) {}

          public void onStartTrackingTouch(SeekBar s) {
            seeking = true;
          }

          public void onStopTrackingTouch(SeekBar s) {
            if (player != null) player.seek(s.getProgress());
            seeking = false;
          }
        });
    LinearLayout controls = new LinearLayout(this);
    controls.setGravity(Gravity.CENTER);
    box.addView(controls);
    Button prev =
        button(
            "◀",
            () -> {
              if (player != null) player.previous();
            });
    play = primaryButton("Reproducir", this::togglePlayback);
    Button next =
        button(
            "▶",
            () -> {
              if (player != null) player.next();
            });
    prev.setContentDescription("Canción anterior");
    next.setContentDescription("Canción siguiente");
    for (Button b : new Button[] {prev, play, next}) {
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(56), b == play ? 2 : 1);
      lp.setMargins(dp(3), dp(4), dp(3), dp(4));
      controls.addView(b, lp);
    }
    shuffleButton =
        button(
            "Aleatorio: desactivado",
            () -> {
              if (player != null) {
                player.setShuffle(!player.shuffleEnabled());
                refreshShuffle();
              }
            });
    LinearLayout extras = new LinearLayout(this);
    extras.addView(shuffleButton, new LinearLayout.LayoutParams(0, dp(48), 1));
    saveOnlineButton = button("↓ Guardar", this::downloadCurrentOnline);
    saveOnlineButton.setVisibility(View.GONE);
    LinearLayout.LayoutParams saveParams = new LinearLayout.LayoutParams(0, dp(48), 1);
    saveParams.leftMargin = dp(8);
    extras.addView(saveOnlineButton, saveParams);
    box.addView(extras);
  }

  /** Apariencia, actualizaciones e información de la aplicación. */
  private void buildSettingsPage(FrameLayout container) {
    page(PAGE_SETTINGS, container);
    heading("Ajustes", "");
    buildAppearance();
    LinearLayout updates = section();
    updates.addView(text("Actualizaciones", 21, Color.WHITE));
    TextView updateStatus = text("Pulso " + BuildConfig.VERSION_NAME, 13, MUTED);
    updates.addView(updateStatus);
    Button updateButton = button("Buscar actualizaciones", () -> {});
    updates.addView(updateButton);
    updater = new Updater(this, updateButton, updateStatus);
    automatic = new Switch(this);
    automatic.setText("Avisar al abrir Pulso");
    paintSwitch();
    automatic.setChecked(updater.automatic());
    automatic.setOnCheckedChangeListener((v, value) -> updater.automatic(value));
    updates.addView(automatic);
    updater.checkOnLaunch();
    LinearLayout about = section();
    about.addView(text("Tu música es tuya", 21, Color.WHITE));
    about.addView(
        text(
            "Importa tus archivos FLAC y otros formatos. Si una canción no tiene portada, puedes"
                + " elegir una desde su menú ⋮.",
            14,
            MUTED));
    about.addView(text("Pulso " + BuildConfig.VERSION_NAME + " · Hecha para escuchar", 12, GOLD));
  }

  /** Barra inferior que permite seguir escuchando mientras se cambia de apartado. */
  private void buildMiniPlayer(LinearLayout shell) {
    miniPlayer = new LinearLayout(this);
    miniPlayer.setGravity(Gravity.CENTER_VERTICAL);
    miniPlayer.setContentDescription(
        "Reproductor: desliza arriba para expandir, izquierda para siguiente o derecha para"
            + " anterior");
    miniPlayer.setOnClickListener(v -> setPlayerExpanded(true, true));
    miniPlayer.setPadding(dp(12), dp(8), dp(12), dp(8));
    rounded(miniPlayer, CARD);
    LinearLayout.LayoutParams miniLp = new LinearLayout.LayoutParams(-1, -2);
    miniLp.setMargins(dp(12), dp(4), dp(12), dp(8));
    shell.addView(miniPlayer, miniLp);
    miniCover = cover(44);
    miniPlayer.addView(miniCover);
    miniCover.setOnClickListener(v -> setPlayerExpanded(true, true));
    LinearLayout miniLabels = new LinearLayout(this);
    miniLabels.setOrientation(LinearLayout.VERTICAL);
    miniLabels.setPadding(dp(12), 0, dp(8), 0);
    miniPlayer.addView(miniLabels, new LinearLayout.LayoutParams(0, -2, 1));
    miniLabels.setOnClickListener(v -> setPlayerExpanded(true, true));
    miniTitle = text("Elige una canción", 14, Color.WHITE);
    miniTitle.setTypeface(null, Typeface.BOLD);
    miniTitle.setMaxLines(1);
    miniTitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
    miniTitle.setPadding(0, 0, 0, 0);
    miniLabels.addView(miniTitle);
    miniSubtitle = text("Biblioteca", 11, MUTED);
    miniSubtitle.setPadding(0, dp(3), 0, 0);
    miniSubtitle.setMaxLines(1);
    miniLabels.addView(miniSubtitle);
    miniTitle.setOnClickListener(v -> setPlayerExpanded(true, true));
    miniPlay = primaryButton("▶", this::togglePlayback);
    miniPlay.setContentDescription("Reproducir o pausar");
    miniPlayer.addView(miniPlay, new LinearLayout.LayoutParams(dp(56), dp(48)));
  }

  /** Pestañas inferiores. El reproductor grande se abre por gesto y no tiene pestaña propia. */
  private void buildNavigation(LinearLayout shell) {
    LinearLayout navigation = new LinearLayout(this);
    navigation.setPadding(dp(4), dp(2), dp(4), dp(8));
    shell.addView(navigation);
    String[] labels = {"Biblioteca", "Explorar", "Ajustes"};
    String[] icons = {"♫", "⌕", "⚙"};
    int[] destinations = {PAGE_LIBRARY, PAGE_DOWNLOADS, PAGE_SETTINGS};
    for (int i = 0; i < 3; i++) {
      final int tab = destinations[i];
      TextView item = text(icons[i] + "\n" + labels[i], 11, MUTED);
      item.setGravity(Gravity.CENTER);
      item.setMinHeight(dp(56));
      item.setContentDescription(labels[i]);
      item.setOnClickListener(v -> selectTab(tab));
      tabs[tab] = item;
      navigation.addView(item, new LinearLayout.LayoutParams(0, -2, 1));
    }
  }

  // Dibuja la biblioteca con portadas, títulos y opciones para cada canción.
  private void renderSongs() {
    songs.removeAllViews();
    if (navigationReady) songs.post(() -> reveal(songs, 0, dp(8)));
    libraryCount.setText(tracks.size() + (tracks.size() == 1 ? " canción" : " canciones"));
    int duplicateGroups = SongDuplicates.groups(tracks).size();
    duplicatesButton.setText(
        duplicateGroups == 0
            ? "Revisar duplicados"
            : "Revisar duplicados · "
                + duplicateGroups
                + (duplicateGroups == 1 ? " grupo" : " grupos"));
    if (tracks.isEmpty()) {
      LinearLayout empty = new LinearLayout(this);
      empty.setOrientation(LinearLayout.VERTICAL);
      empty.setGravity(Gravity.CENTER);
      empty.setPadding(dp(20), dp(40), dp(20), dp(40));
      ImageView art = cover(100);
      empty.addView(art);
      empty.addView(text("Tu próxima canción te espera", 19, Color.WHITE));
      empty.addView(text("Importa música o añade un enlace en Explorar.", 14, MUTED));
      songs.addView(empty);
      return;
    }
    for (int i = 0; i < tracks.size(); i++) {
      final int n = i;
      Track t = tracks.get(i);
      LinearLayout row = new LinearLayout(this);
      row.setGravity(Gravity.CENTER_VERTICAL);
      row.setPadding(dp(10), dp(10), dp(6), dp(10));
      rounded(row, CARD);
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
      lp.setMargins(0, dp(8), 0, 0);
      songs.addView(row, lp);
      ImageView image = cover(58);
      row.addView(image);
      covers.bind(image, t, null);
      LinearLayout titles = new LinearLayout(this);
      titles.setOrientation(LinearLayout.VERTICAL);
      titles.setPadding(dp(12), 0, dp(4), 0);
      row.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));
      TextView title = text(t.title, 15, Color.WHITE);
      title.setTypeface(null, Typeface.BOLD);
      title.setMaxLines(2);
      title.setEllipsize(android.text.TextUtils.TruncateAt.END);
      titles.addView(title);
      TextView subtitle = text(t.artist.isEmpty() ? "Audio local" : t.artist, 12, MUTED);
      subtitle.setMaxLines(1);
      subtitle.setEllipsize(android.text.TextUtils.TruncateAt.END);
      titles.addView(subtitle);
      View.OnClickListener listen =
          v -> {
            if (player != null) {
              startService(new Intent(this, PlayerService.class));
              player.setQueue(tracks);
              player.play(n);
            }
          };
      image.setOnClickListener(listen);
      titles.setOnClickListener(listen);
      TextView more = text("⋮", 24, GOLD);
      more.setGravity(Gravity.CENTER);
      more.setContentDescription("Opciones de " + t.title);
      row.addView(more, new LinearLayout.LayoutParams(dp(48), dp(56)));
      more.setOnClickListener(
          v ->
              new AlertDialog.Builder(this)
                  .setTitle(t.title)
                  .setItems(
                      new String[] {
                        "Elegir portada…", "Guardar una copia…", "Quitar de la biblioteca"
                      },
                      (d, w) -> {
                        if (w == 0) chooseCover(t);
                        else if (w == 1) export(t);
                        else {
                          tracks.remove(t);
                          saveLibrary();
                          renderSongs();
                          if (player != null) {
                            player.pause();
                            player.setQueue(tracks);
                          }
                        }
                      })
                  .show());
    }
  }

  /** Revisa también las canciones antiguas. Nunca borra archivos al encontrar una coincidencia. */
  private void reviewDuplicates() {
    List<SongDuplicates.Group> groups = SongDuplicates.groups(tracks);
    if (groups.isEmpty()) {
      toast("No se encontraron duplicados por video, archivo o nombre y artista.");
      return;
    }
    String[] labels = new String[groups.size()];
    for (int index = 0; index < groups.size(); index++) {
      SongDuplicates.Group group = groups.get(index);
      labels[index] =
          (group.exact ? "Duplicado · " : "Posible duplicado · ")
              + group.tracks.size()
              + " copias\n"
              + group.tracks.get(0).title;
    }
    new AlertDialog.Builder(this)
        .setTitle("Revisar duplicados")
        .setItems(labels, (d, which) -> reviewDuplicateGroup(groups.get(which)))
        .setNegativeButton("Cerrar", null)
        .show();
  }

  private void reviewDuplicateGroup(SongDuplicates.Group group) {
    List<Track> current = new ArrayList<>(group.tracks);
    current.retainAll(tracks);
    if (current.size() < 2) {
      reviewDuplicates();
      return;
    }
    String[] copies = new String[current.size()];
    int[] selected = {0};
    for (int index = 0; index < current.size(); index++) {
      Track track = current.get(index);
      copies[index] =
          "Copia "
              + (index + 1)
              + " · "
              + track.title
              + "\n"
              + (track.artist.isEmpty() ? "Audio local" : track.artist)
              + "\n"
              + Uri.decode(Uri.parse(track.uri).getLastPathSegment());
      if (player != null && player.currentTrack() == track) selected[0] = index;
    }
    new AlertDialog.Builder(this)
        .setTitle(
            group.exact
                ? "Elige la copia que quieres conservar"
                : "Posibles versiones de la misma canción")
        .setSingleChoiceItems(copies, selected[0], (d, which) -> selected[0] = which)
        .setNeutralButton(
            "Escuchar elegida", (d, which) -> playLibraryTrack(current.get(selected[0])))
        .setNegativeButton("Conservar todas", null)
        .setPositiveButton(
            "Conservar elegida",
            (d, which) -> confirmDuplicateRemoval(current, current.get(selected[0]), group.exact))
        .show();
  }

  private void confirmDuplicateRemoval(List<Track> copies, Track keep, boolean exact) {
    new AlertDialog.Builder(this)
        .setTitle("Conservar una copia en la biblioteca")
        .setMessage(
            (exact
                    ? "Se detectó el mismo video o archivo. "
                    : "Coinciden el nombre y el artista, pero podrían ser versiones distintas. ")
                + "Se conservará «"
                + keep.title
                + "» y se quitarán las otras entradas de la biblioteca. Los archivos de audio"
                + " seguirán guardados.")
        .setNegativeButton("Cancelar", null)
        .setPositiveButton(
            "Quitar otras entradas",
            (d, which) -> {
              if (!tracks.contains(keep)) return;
              Track playing = player == null ? null : player.currentTrack();
              for (Track copy : copies) if (copy != keep) tracks.remove(copy);
              saveLibrary();
              renderSongs();
              if (player != null) {
                if (playing != null && !tracks.contains(playing)) player.pause();
                player.setQueue(tracks);
              }
              toast("Biblioteca actualizada. Los archivos se conservaron.");
            })
        .show();
  }

  private void playLibraryTrack(Track track) {
    int index = tracks.indexOf(track);
    if (player == null || index < 0) return;
    startService(new Intent(this, PlayerService.class));
    player.setQueue(tracks);
    player.play(index);
  }

  private void showExistingSong(Track existing) {
    downloadStatus("Ya tienes esta canción: " + existing.title + ". No se descargó otra copia.");
    new AlertDialog.Builder(this)
        .setTitle("Ya está en tu biblioteca")
        .setMessage(existing.title)
        .setPositiveButton("Escuchar", (d, which) -> playLibraryTrack(existing))
        .setNegativeButton("Cerrar", null)
        .show();
  }

  // Abre el selector de Android para elegir una portada.
  private void chooseCover(Track t) {
    coverTarget = t;
    Intent i =
        new Intent(Intent.ACTION_OPEN_DOCUMENT)
            .setType("image/*")
            .addCategory(Intent.CATEGORY_OPENABLE);
    startActivityForResult(i, 3);
  }

  // Abre el selector para importar uno o varios archivos de audio.
  private void pick() {
    Intent i =
        new Intent(Intent.ACTION_OPEN_DOCUMENT)
            .setType("audio/*")
            .addCategory(Intent.CATEGORY_OPENABLE)
            .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
    startActivityForResult(i, 1);
  }

  // Añade un archivo sin duplicarlo e intenta conservar el permiso para leerlo.
  private void addUri(Uri u, int flags) {
    try {
      getContentResolver()
          .takePersistableUriPermission(u, flags & Intent.FLAG_GRANT_READ_URI_PERMISSION);
    } catch (Exception ignored) {
    }
    String name = "Canción";
    try (Cursor c = getContentResolver().query(u, null, null, null, null)) {
      if (c != null && c.moveToFirst()) {
        int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
        if (idx >= 0) name = c.getString(idx);
      }
    } catch (Exception ignored) {
    }
    for (Track t : tracks) if (t.uri.equals(u.toString())) return;
    tracks.add(new Track(name, u.toString()));
  }

  // Recibe la portada, las canciones o el destino de exportación elegidos en Android.
  @Override
  protected void onActivityResult(int req, int res, Intent data) {
    super.onActivityResult(req, res, data);
    if (res != RESULT_OK || data == null) return;
    if (req == 3 && data.getData() != null && coverTarget != null) {
      Uri u = data.getData();
      try {
        getContentResolver().takePersistableUriPermission(u, Intent.FLAG_GRANT_READ_URI_PERMISSION);
      } catch (Exception ignored) {
      }
      coverTarget.cover = u.toString();
      saveLibrary();
      renderSongs();
      shownCover = "";
      coverTarget = null;
    } else if (req == 1) {
      if (data.getClipData() != null)
        for (int i = 0; i < data.getClipData().getItemCount(); i++)
          addUri(data.getClipData().getItemAt(i).getUri(), data.getFlags());
      else if (data.getData() != null) addUri(data.getData(), data.getFlags());
      saveLibrary();
      renderSongs();
      if (player != null) player.setQueue(tracks);
    } else if (req == 2 && data.getData() != null && exportFile != null) {
      File f = exportFile;
      Uri dest = data.getData();
      jobs.execute(
          () -> {
            try (InputStream in = new FileInputStream(f);
                OutputStream out = getContentResolver().openOutputStream(dest)) {
              if (out == null) throw new IOException();
              copy(in, out);
              ui(() -> toast("Copia guardada"));
            } catch (Exception e) {
              ui(() -> toast("No se pudo guardar la copia"));
            }
          });
    }
  }

  // Pide dónde guardar una copia de una canción descargada.
  private void export(Track t) {
    if (!t.uri.startsWith("file:")) {
      toast("Este archivo ya está en tu dispositivo.");
      return;
    }
    exportFile = new File(Uri.parse(t.uri).getPath());
    Intent i =
        new Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType(exportFile.getName().endsWith(".m4a") ? "audio/mp4" : "audio/webm")
            .putExtra(Intent.EXTRA_TITLE, exportFile.getName());
    startActivityForResult(i, 2);
  }

  // Recupera la biblioteca guardada como JSON en las preferencias de la app.
  private void loadLibrary() {
    tracks.addAll(libraryStore.loadTracks());
  }

  // Guarda los datos de la biblioteca para la próxima apertura.
  private void saveLibrary() {
    libraryStore.saveTracks(tracks);
  }

  // Envía una tarea al hilo de la pantalla si la actividad sigue abierta.
  private void ui(Runnable r) {
    handler.post(
        () -> {
          if (!isDestroyed()) r.run();
        });
  }

  private void toast(String s) {
    Toast.makeText(this, s, Toast.LENGTH_LONG).show();
  }

  // Acepta enlaces de videos de YouTube y los convierte a una dirección común.
  private String normalize(String raw) {
    java.util.regex.Matcher m = java.util.regex.Pattern.compile("https?://[^\\s]+").matcher(raw);
    if (!m.find()) throw new IllegalArgumentException("Pega un enlace de YouTube o HTTPS de audio directo.");
    if (DirectAudio.supports(m.group())) return m.group();
    Uri u = Uri.parse(m.group());
    String host = u.getHost();
    String id = null;
    if ("youtu.be".equals(host)) {
      id = u.getLastPathSegment();
    } else if ("youtube.com".equals(host)
        || "www.youtube.com".equals(host)
        || "m.youtube.com".equals(host)) {
      id = u.getQueryParameter("v");
      List<String> p = u.getPathSegments();
      if (id == null && p.size() == 2 && (p.get(0).equals("shorts") || p.get(0).equals("live")))
        id = p.get(1);
    }
    if (id == null || !id.matches("[A-Za-z0-9_-]{11}"))
      throw new IllegalArgumentException("Usa un video de YouTube o un enlace HTTPS a un archivo de audio.");
    return "https://www.youtube.com/watch?v=" + id;
  }

  // Construye la búsqueda y la lista de descargas; recupera los pendientes.
  private void buildDownloads() {
    heading("Explorar", "Escucha en línea o guarda tu música.");
    buildSearchPanel();
    buildDownloadProgressPanel();
    buildResultsPanel();
    buildLinksPanel();
    buildQueuePanel();
    libraryStore.restoreDownloads(downloadQueue);
    renderQueue();
  }

  /** Buscador y botones para abrir los paneles plegados. */
  private void buildSearchPanel() {
    LinearLayout find = section();

    query = field("Canción o artista");
    query.setMinHeight(dp(48));
    query.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
    find.addView(query);
    searchButton = primaryButton("Buscar música", () -> search(false));
    spacedButton(find, searchButton);
    query.setOnEditorActionListener(
        (v, action, event) -> {
          if (action == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) {
            search(false);
            return true;
          }
          return false;
        });
    searchStatus = text("", 12, MUTED);
    find.addView(searchStatus);
    LinearLayout shortcuts = new LinearLayout(this);
    find.addView(shortcuts);
    Button linksToggle = button("Por enlace", () -> togglePanel(linksPanel));
    listToggle = button("Tu lista", () -> togglePanel(queuePanel));
    for (Button b : new Button[] {linksToggle, listToggle}) {
      LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1);
      lp.setMargins(b == listToggle ? dp(6) : 0, dp(10), b == linksToggle ? dp(6) : 0, 0);
      shortcuts.addView(b, lp);
    }
  }

  /** Mensajes y cancelación de preparación o descarga. */
  private void buildDownloadProgressPanel() {
    downloadProgress = section();
    status = text("", 13, MUTED);
    downloadProgress.addView(status);
    cancelBatch = button("Detener descargas", this::stopBatch);
    spacedButton(downloadProgress, cancelBatch);
    cancelBatch.setVisibility(View.GONE);
    downloadProgress.addView(text("Mantén Pulso abierta durante la descarga.", 12, MUTED));
    downloadProgress.setVisibility(View.GONE);
  }

  /** Resultados de YouTube y carga de la página siguiente. */
  private void buildResultsPanel() {
    resultPanel = section();
    resultPanel.addView(text("Resultados", 19, Color.WHITE));
    searchRows = new LinearLayout(this);
    searchRows.setOrientation(LinearLayout.VERTICAL);
    resultPanel.addView(searchRows);
    moreResults = button("Ver más resultados", () -> search(true));
    spacedButton(resultPanel, moreResults);
    moreResults.setVisibility(View.GONE);
    resultPanel.setVisibility(View.GONE);
  }

  /** Entrada de un enlace o de varios enlaces. */
  private void buildLinksPanel() {
    linksPanel = section();
    linksPanel.addView(text("También por enlace", 19, Color.WHITE));
    link = field("YouTube o enlace HTTPS de audio");
    link.setInputType(
        android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
    linksPanel.addView(link);
    linksPanel.addView(text("También admite enlaces directos a MP3, M4A, FLAC, WAV, Ogg y WebM.", 12, MUTED));
    download = button("Agregar enlace a la lista", () -> prepareLink(link.getText().toString()));
    spacedButton(linksPanel, primaryButton("▶ Escuchar enlace", this::listenToLink));
    spacedButton(linksPanel, download);
    spacedButton(linksPanel, button("Pegar varios enlaces…", this::pasteLinks));
    linksPanel.setVisibility(View.GONE);
  }

  /** Listado pendiente con su botón de descarga por lotes. */
  private void buildQueuePanel() {
    queuePanel = section();
    queueCount = text("Tu lista", 21, Color.WHITE);
    queuePanel.addView(queueCount);
    queuePanel.addView(text("Elige la calidad de cada canción antes de descargar.", 12, MUTED));
    queueRows = new LinearLayout(this);
    queueRows.setOrientation(LinearLayout.VERTICAL);
    queuePanel.addView(queueRows);
    downloadAll = primaryButton("Descargar todo", this::startBatch);
    spacedButton(queuePanel, downloadAll);
    queuePanel.setVisibility(View.GONE);
  }

  private EditText field(String hint) {
    EditText e = new EditText(this);
    textRoles.put(e, Color.WHITE);
    e.setTextColor(themeColor(Color.WHITE));
    e.setHintTextColor(themeColor(MUTED));
    e.setTextSize(14);
    e.setHint(hint);
    e.setSingleLine(true);
    e.setBackgroundTintList(android.content.res.ColorStateList.valueOf(palette.accent));
    return e;
  }

  private void hideKeyboard() {
    android.view.inputmethod.InputMethodManager m =
        (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
    if (m != null && getCurrentFocus() != null)
      m.hideSoftInputFromWindow(getCurrentFocus().getWindowToken(), 0);
  }

  private void scrollToSection(View child) {
    pages[PAGE_DOWNLOADS].post(
        () ->
            ((ScrollView) pages[PAGE_DOWNLOADS])
                .smoothScrollTo(0, ((View) child.getParent()).getTop()));
  }

  // Actualiza la lista intentando mantener la posición de lectura.
  private void renderQueueKeepingPosition() {
    final ScrollView page = (ScrollView) pages[PAGE_DOWNLOADS];
    final int y = page.getScrollY(), x = page.getScrollX();
    final View results = (View) searchRows.getParent();
    final int before = results.getTop();
    final boolean showingResults = y >= before - dp(24);
    renderQueue();
    page.getViewTreeObserver()
        .addOnPreDrawListener(
            new android.view.ViewTreeObserver.OnPreDrawListener() {
              public boolean onPreDraw() {
                if (page.getViewTreeObserver().isAlive())
                  page.getViewTreeObserver().removeOnPreDrawListener(this);
                int delta = showingResults ? results.getTop() - before : 0;
                page.scrollTo(x, Math.max(0, y + delta));
                return true;
              }
            });
  }

  private void confirmAdded(boolean edited) {
    reveal(searchStatus, 0, 0);
    pressFeedback(downloadAll);
    Toast.makeText(
            this, edited ? "✓ Calidad actualizada" : "✓ Añadida a tu lista", Toast.LENGTH_SHORT)
        .show();
  }

  // Guarda biblioteca y pendientes juntos al terminar una descarga.
  private void saveLibraryAndQueue() {
    libraryStore.saveSnapshot(tracks, downloadQueue);
  }

  // Guarda los pendientes y sus calidades.
  private void saveQueue() {
    libraryStore.saveDownloads(downloadQueue);
  }

  // Habilita los botones según las tareas en marcha.
  private void controls() {
    boolean edit = !busy && !lookupBusy;
    download.setEnabled(edit);
    downloadAll.setEnabled(edit && !downloadQueue.pending().isEmpty());
    searchButton.setEnabled(!lookupBusy);
    moreResults.setEnabled(!lookupBusy);
    cancelBatch.setText(bulkLoading ? "Detener preparación" : "Detener descargas");
    cancelBatch.setVisibility(busy || bulkLoading ? View.VISIBLE : View.GONE);
    for (Button b : queueButtons) b.setEnabled(edit);
  }

  // Muestra pendientes, calidades, estados y errores.
  private void renderQueue() {
    queueRows.removeAllViews();
    queueButtons.clear();
    int pending = downloadQueue.pending().size();
    listToggle.setText("Tu lista · " + downloadQueue.entries.size());
    queueCount.setText("Tu lista · " + downloadQueue.entries.size() + " canciones");
    if (downloadQueue.entries.isEmpty())
      queueRows.addView(
          text(
              "Agrega resultados o pega enlaces. Nada se descarga hasta que pulses Descargar todo.",
              13,
              MUTED));
    for (DownloadQueue.Entry e : downloadQueue.entries) {
      LinearLayout item = new LinearLayout(this);
      item.setOrientation(LinearLayout.VERTICAL);
      item.setPadding(0, dp(12), 0, dp(12));
      queueRows.addView(item);
      LinearLayout top = new LinearLayout(this);
      top.setGravity(Gravity.CENTER_VERTICAL);
      item.addView(top);
      ImageView image = cover(48);
      top.addView(image);
      covers.bind(image, new Track(e.title, e.url, e.cover, e.artist), null);
      TextView name = text(e.title, 14, Color.WHITE);
      name.setMaxLines(2);
      name.setEllipsize(android.text.TextUtils.TruncateAt.END);
      name.setPadding(dp(10), 0, 0, 0);
      top.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
      item.addView(text(e.quality.label, 12, GOLD));
      String state =
          DownloadQueue.DONE.equals(e.state)
              ? "✓ En tu biblioteca"
              : DownloadQueue.RUNNING.equals(e.state)
                  ? "Descargando…"
                  : DownloadQueue.FAILED.equals(e.state)
                      ? "No se descargó: " + e.error
                      : "Pendiente";
      item.addView(text(state, 12, MUTED));
      LinearLayout actions = new LinearLayout(this);
      item.addView(actions);
      if (!DownloadQueue.DONE.equals(e.state) && !DirectAudio.supports(e.url)) {
        Button quality = button("Calidad", () -> prepareVideo(e.url, e));
        actions.addView(quality, new LinearLayout.LayoutParams(0, dp(48), 1));
        queueButtons.add(quality);
      }
      Button remove =
          button(
              "Quitar",
              () -> {
                if (busy || lookupBusy) return;
                downloadQueue.entries.remove(e);
                saveQueue();
                renderQueue();
              });
      actions.addView(remove, new LinearLayout.LayoutParams(0, dp(48), 1));
      queueButtons.add(remove);
    }
    downloadAll.setText(pending > 0 ? "Descargar todo · " + pending : "Descargar todo");
    controls();
  }

  private String thumbnail(List<org.schabi.newpipe.extractor.Image> images) {
    return images.isEmpty() ? "" : images.get(images.size() - 1).getUrl();
  }

  private String duration(long seconds) {
    if (seconds < 0) return "Duración no indicada";
    return String.format(
        Locale.ROOT,
        seconds >= 3600 ? "%d:%02d:%02d" : "%d:%02d",
        seconds >= 3600
            ? new Object[] {seconds / 3600, seconds / 60 % 60, seconds % 60}
            : new Object[] {seconds / 60, seconds % 60});
  }

  // Busca videos o consulta la siguiente página fuera del hilo de la pantalla.
  private void search(boolean more) {
    if (lookupBusy) return;
    String term = more ? searchTerm : query.getText().toString().trim();
    if (term.isEmpty()) {
      toast("Escribe una canción o un artista.");
      return;
    }
    if (more && !org.schabi.newpipe.extractor.Page.isValid(nextSearchPage)) return;
    hideKeyboard();
    lookupBusy = true;
    controls();
    searchStatus.setText(more ? "Buscando más resultados…" : "Buscando en YouTube…");
    final org.schabi.newpipe.extractor.Page page = nextSearchPage;
    lookups.execute(
        () -> {
          try {
            org.schabi.newpipe.extractor.linkhandler.SearchQueryHandler q =
                ServiceList.YouTube.getSearchQHFactory()
                    .fromQuery(term, Collections.singletonList("videos"), "");
            List<org.schabi.newpipe.extractor.InfoItem> items;
            org.schabi.newpipe.extractor.Page next;
            if (more) {
              org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage<
                      org.schabi.newpipe.extractor.InfoItem>
                  p =
                      org.schabi.newpipe.extractor.search.SearchInfo.getMoreItems(
                          ServiceList.YouTube, q, page);
              items = p.getItems();
              next = p.getNextPage();
            } else {
              org.schabi.newpipe.extractor.search.SearchInfo info =
                  org.schabi.newpipe.extractor.search.SearchInfo.getInfo(ServiceList.YouTube, q);
              items = info.getRelatedItems();
              next = info.getNextPage();
            }
            List<StreamInfoItem> videos = new ArrayList<>();
            for (org.schabi.newpipe.extractor.InfoItem item : items)
              if (item instanceof StreamInfoItem) videos.add((StreamInfoItem) item);
            ui(
                () -> {
                  if (!more) searchVideos.clear();
                  Set<String> existing = new HashSet<>();
                  for (StreamInfoItem v : searchVideos) existing.add(v.getUrl());
                  for (StreamInfoItem v : videos)
                    if (existing.add(v.getUrl()) && searchVideos.size() < 200) searchVideos.add(v);
                  searchTerm = term;
                  nextSearchPage = next;
                  lookupBusy = false;
                  renderSearch();
                  if (!more && !searchVideos.isEmpty()) scrollToSection(searchRows);
                  searchStatus.setText(
                      searchVideos.isEmpty()
                          ? "No se encontraron videos. Prueba otro nombre."
                          : searchVideos.size() + " resultados · " + term);
                  controls();
                });
          } catch (Exception e) {
            ui(
                () -> {
                  lookupBusy = false;
                  searchStatus.setText(
                      "No se pudo buscar. Comprueba tu conexión y vuelve a intentar.");
                  controls();
                });
          }
        });
  }

  // Muestra resultados y opciones para agregar o descargar una canción.
  private void renderSearch() {
    resultPanel.setVisibility(searchVideos.isEmpty() ? View.GONE : View.VISIBLE);
    searchRows.removeAllViews();
    searchRows.post(() -> reveal(searchRows, 0, dp(8)));
    for (StreamInfoItem v : searchVideos) {
      LinearLayout item = new LinearLayout(this);
      item.setOrientation(LinearLayout.VERTICAL);
      item.setPadding(0, dp(12), 0, dp(12));
      searchRows.addView(item);
      LinearLayout top = new LinearLayout(this);
      top.setGravity(Gravity.CENTER_VERTICAL);
      item.addView(top);
      ImageView image = cover(88);
      image.setLayoutParams(new LinearLayout.LayoutParams(dp(84), dp(68)));
      top.addView(image);
      covers.bind(
          image,
          new Track(v.getName(), v.getUrl(), thumbnail(v.getThumbnails()), v.getUploaderName()),
          null);
      LinearLayout labels = new LinearLayout(this);
      labels.setOrientation(LinearLayout.VERTICAL);
      labels.setPadding(dp(12), 0, 0, 0);
      top.addView(labels, new LinearLayout.LayoutParams(0, -2, 1));
      TextView title = text(v.getName(), 15, Color.WHITE);
      title.setTypeface(null, Typeface.BOLD);
      title.setMaxLines(3);
      title.setEllipsize(android.text.TextUtils.TruncateAt.END);
      labels.addView(title);
      labels.addView(
          text(
              (v.getUploaderName() == null ? "YouTube" : v.getUploaderName())
                  + " · "
                  + duration(v.getDuration()),
              12,
              MUTED));
      top.setOnClickListener(view -> playSearchResult(v));
      LinearLayout actions = new LinearLayout(this);
      Button listen = primaryButton("▶ Escuchar", () -> playSearchResult(v));
      Button save = button("↓ Descargar", () -> chooseDownload(v.getUrl(), v.getName()));
      LinearLayout.LayoutParams listenParams = new LinearLayout.LayoutParams(0, dp(44), 1);
      listenParams.rightMargin = dp(6);
      actions.addView(listen, listenParams);
      LinearLayout.LayoutParams downloadParams = new LinearLayout.LayoutParams(0, dp(44), 1);
      downloadParams.leftMargin = dp(6);
      actions.addView(save, downloadParams);
      LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(-1, -2);
      actionParams.topMargin = dp(8);
      item.addView(actions, actionParams);
      View divider = new View(this);
      background(divider, BG, false);
      searchRows.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));
    }
    moreResults.setVisibility(
        org.schabi.newpipe.extractor.Page.isValid(nextSearchPage) && searchVideos.size() < 200
            ? View.VISIBLE
            : View.GONE);
  }

  private Track onlineTrack(StreamInfoItem item) {
    return new Track(item.getName(), item.getUrl(), thumbnail(item.getThumbnails()),
        item.getUploaderName(), item.getUrl());
  }

  private void playSearchResult(StreamInfoItem selected) {
    if (player == null) {
      toast("El reproductor todavía se está iniciando.");
      return;
    }
    Track track = onlineTrack(selected);
    SongDuplicates.Match existing = SongDuplicates.find(tracks, track);
    if (existing != null && existing.exact) {
      playLibraryTrack(existing.track);
    } else {
      List<Track> results = new ArrayList<>();
      for (StreamInfoItem item : searchVideos) results.add(onlineTrack(item));
      int index = searchVideos.indexOf(selected);
      startService(new Intent(this, PlayerService.class));
      player.playOnline(results, index);
    }
    refreshPlaybackUi();
    setPlayerExpanded(true, true);
  }

  private void chooseDownload(String url, String title) {
    new AlertDialog.Builder(this)
        .setTitle(title)
        .setItems(new String[] {"Descargar ahora", "Agregar a la lista"},
            (dialog, index) -> prepareVideo(url, null, index == 0))
        .setNegativeButton("Cancelar", null)
        .show();
  }

  private void downloadCurrentOnline() {
    if (player == null || !player.isOnline()) return;
    Track track = player.currentTrack();
    selectTab(PAGE_DOWNLOADS);
    chooseDownload(track.sourceUrl, track.title);
  }

  private void listenToLink() {
    if (player == null) return;
    try {
      String url = normalize(link.getText().toString());
      Track candidate = DirectAudio.supports(url)
          ? new Track(DirectAudio.title(url), url, "", "Audio directo", url)
          : new Track("Audio en línea", url, "", "YouTube", url);
      SongDuplicates.Match existing = SongDuplicates.find(tracks, candidate);
      if (existing != null && existing.exact) playLibraryTrack(existing.track);
      else {
        startService(new Intent(this, PlayerService.class));
        player.playOnline(Collections.singletonList(candidate), 0);
      }
      hideKeyboard();
      setPlayerExpanded(true, true);
    } catch (IllegalArgumentException e) {
      toast(e.getMessage());
    }
  }

  // Valida el enlace escrito antes de consultar el video.
  private void prepareLink(String raw) {
    try {
      prepareVideo(normalize(raw), null);
    } catch (IllegalArgumentException e) {
      toast(e.getMessage());
    }
  }

  // Consulta formatos: elige el de mayor bitrate o permite cambiar una calidad guardada.
  private void prepareVideo(String raw, DownloadQueue.Entry editing) {
    prepareVideo(raw, editing, false);
  }

  private void prepareVideo(String raw, DownloadQueue.Entry editing, boolean direct) {
    if (busy || lookupBusy) {
      toast("Espera a que termine la tarea actual para editar la lista.");
      return;
    }
    final String url;
    try {
      url = normalize(raw);
    } catch (IllegalArgumentException e) {
      toast(e.getMessage());
      return;
    }
    if (!direct && editing == null)
      for (DownloadQueue.Entry e : downloadQueue.entries)
        if (e.url.equals(url)) {
          toast("Esta canción ya está en tu lista.");
          return;
        }
    if (editing == null) {
      SongDuplicates.Match existing = SongDuplicates.find(tracks, new Track("", "", "", "", url));
      if (existing != null && existing.exact) {
        showExistingSong(existing.track);
        return;
      }
    }
    if (DirectAudio.supports(url)) {
      DownloadQueue.Entry candidate = new DownloadQueue.Entry(url, DirectAudio.title(url), "", "",
          DirectAudio.choice(url));
      acceptAudioQuality(candidate, editing, direct);
      return;
    }
    lookupBusy = true;
    controls();
    downloadStatus("Consultando las calidades disponibles…");
    hideKeyboard();
    query.clearFocus();
    link.clearFocus();
    ((View) pages[PAGE_DOWNLOADS].getParent().getParent()).requestFocus();
    lookups.execute(
        () -> {
          try {
            StreamInfo info = StreamInfo.getInfo(ServiceList.YouTube, url);
            List<AudioStream> list = AudioChoice.available(info.getAudioStreams());
            if (list.isEmpty()) throw new IOException("No hay audio compatible.");
            ui(
                () -> {
                  lookupBusy = false;
                  controls();
                  if (editing == null) {
                    useAudioQuality(url, info, null, direct, AudioChoice.maximum(list.get(0)));
                    return;
                  }
                  String[] options = new String[list.size() + 1];
                  options[0] = AudioChoice.maximum(list.get(0)).label;
                  for (int i = 0; i < list.size(); i++)
                    options[i + 1] = AudioChoice.of(list.get(i)).label;
                  new AlertDialog.Builder(this)
                      .setTitle(info.getName())
                      .setItems(
                          options,
                          (d, w) ->
                              useAudioQuality(
                                  url, info, editing, false, w == 0 ? AudioChoice.maximum(list.get(0))
                                      : AudioChoice.of(list.get(w - 1))))
                      .setNegativeButton("Cerrar", null)
                      .show();
                  downloadStatus("Elige la calidad de esta canción del listado.");
                });
          } catch (Exception e) {
            ui(
                () -> {
                  lookupBusy = false;
                  controls();
                  downloadStatus(
                      "No se pudo consultar el audio. Revisa el enlace o vuelve a intentar.");
                });
          }
        });
  }

  // Aplica la calidad elegida a la lista o inicia la descarga individual.
  private void useAudioQuality(
      String url,
      StreamInfo info,
      DownloadQueue.Entry editing,
      boolean direct,
      AudioChoice quality) {
    if (busy || lookupBusy) {
      toast("Espera a que termine la tarea actual.");
      return;
    }
    DownloadQueue.Entry candidate =
        new DownloadQueue.Entry(
            url,
            info.getName(),
            thumbnail(info.getThumbnails()),
            info.getUploaderName() == null ? "" : info.getUploaderName(),
            quality);
    if (editing == null) {
      SongDuplicates.Match match = SongDuplicates.find(tracks, SongDuplicates.candidate(candidate));
      if (match != null) {
        if (match.exact) showExistingSong(match.track);
        else
          new AlertDialog.Builder(this)
              .setTitle("Posible canción duplicada")
              .setMessage(
                  "Ya tienes «"
                      + match.track.title
                      + "» del mismo artista o canal. Podría ser otra versión. ¿Quieres continuar?")
              .setNegativeButton("Cancelar", null)
              .setNeutralButton("Escuchar existente", (d, which) -> playLibraryTrack(match.track))
              .setPositiveButton(
                  "Continuar",
                  (d, which) -> {
                    candidate.allowSimilar = true;
                    acceptAudioQuality(candidate, null, direct);
                  })
              .show();
        return;
      }
    }
    acceptAudioQuality(candidate, editing, direct);
  }

  /** Se llama después de revisar duplicados o de confirmar una posible versión diferente. */
  private void acceptAudioQuality(
      DownloadQueue.Entry candidate, DownloadQueue.Entry editing, boolean direct) {
    if (busy || lookupBusy) {
      toast("Espera a que termine la tarea actual.");
      return;
    }
    if (direct) {
      startDownloads(Collections.singletonList(candidate), false);
      return;
    }
    try {
      if (editing != null) {
        editing.quality = candidate.quality;
        editing.state = DownloadQueue.PENDING;
        editing.error = "";
      } else if (!downloadQueue.add(candidate)) {
        toast("Esta canción ya está en tu lista.");
        return;
      }
      saveQueue();
      renderQueueKeepingPosition();
      confirmAdded(editing != null);
      downloadStatus(
          editing != null
              ? "Calidad actualizada. Pulsa Descargar todo cuando estés listo."
              : "Añadida con la mejor calidad disponible: "
                  + candidate.quality.label
                  + ". Puedes cambiarla desde Calidad en tu lista.");
    } catch (IllegalStateException e) {
      toast(e.getMessage());
    }
  }

  // Abre el cuadro para pegar un enlace por línea.
  private void pasteLinks() {
    if (busy || lookupBusy) {
      toast("Espera a que termine la tarea actual.");
      return;
    }
    EditText input = field("Un enlace por línea");
    input.setSingleLine(false);
    input.setMinLines(4);
    input.setMaxLines(8);
    input.setInputType(
        android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
    new AlertDialog.Builder(this)
        .setTitle("Agregar varios enlaces")
        .setMessage(
            "Se añadirá el audio de mayor tasa disponible de cada video. Luego puedes cambiar"
                + " Calidad en cada canción.")
        .setView(input)
        .setPositiveButton("Agregar", (d, w) -> addLinks(input.getText().toString()))
        .setNegativeButton("Cancelar", null)
        .show();
  }

  // Consulta varios enlaces sin duplicarlos y añade los que se pudieron preparar.
  private void addLinks(String raw) {
    if (busy || lookupBusy) return;
    Set<String> urls = new LinkedHashSet<>();
    int invalid = 0;
    for (String line : raw.split("\\R"))
      if (!line.trim().isEmpty())
        try {
          urls.add(normalize(line));
        } catch (IllegalArgumentException e) {
          invalid++;
        }
    if (urls.isEmpty()) {
      toast("No hay enlaces válidos.");
      return;
    }
    if (urls.size() > 100) {
      toast("Agrega como máximo 100 enlaces a la vez.");
      return;
    }
    final int invalidCount = invalid;
    lookupBusy = true;
    bulkLoading = true;
    lookupCancelled = false;
    cancelBatch.setEnabled(true);
    controls();
    downloadStatus("Preparando enlaces…");
    lookups.execute(
        () -> {
          List<DownloadQueue.Entry> additions = new ArrayList<>();
          int errors = invalidCount;
          int preparing = 0;
          for (String url : urls) {
            if (Thread.currentThread().isInterrupted()) return;
            if (lookupCancelled) break;
            final int index = ++preparing;
            ui(
                () -> {
                  if (!lookupCancelled)
                    downloadStatus("Preparando enlace " + index + "/" + urls.size() + "…");
                });
            try {
              if (DirectAudio.supports(url)) {
                additions.add(new DownloadQueue.Entry(url, DirectAudio.title(url), "", "", DirectAudio.choice(url)));
                continue;
              }
              StreamInfo info = StreamInfo.getInfo(ServiceList.YouTube, url);
              List<AudioStream> audio = AudioChoice.available(info.getAudioStreams());
              if (audio.isEmpty()) throw new IOException();
              additions.add(
                  new DownloadQueue.Entry(
                      url,
                      info.getName(),
                      thumbnail(info.getThumbnails()),
                      info.getUploaderName() == null ? "" : info.getUploaderName(),
                      AudioChoice.maximum(audio.get(0))));
            } catch (Exception e) {
              errors++;
            }
          }
          final int failed = errors;
          ui(
              () -> {
                int added = 0, duplicates = 0, full = 0;
                for (DownloadQueue.Entry e : additions)
                  try {
                    SongDuplicates.Match match =
                        SongDuplicates.find(tracks, SongDuplicates.candidate(e));
                    if (match != null && match.exact) {
                      duplicates++;
                      continue;
                    }
                    if (downloadQueue.add(e)) added++;
                    else duplicates++;
                  } catch (IllegalStateException limitError) {
                    full++;
                  }
                lookupBusy = false;
                bulkLoading = false;
                saveQueue();
                renderQueueKeepingPosition();
                Toast.makeText(this, added + " canciones añadidas", Toast.LENGTH_SHORT).show();
                downloadStatus(
                    added
                        + " añadidas · "
                        + duplicates
                        + " ya estaban en la biblioteca o lista · "
                        + (failed + full)
                        + " no añadidas. Revisa Calidad antes de descargar.");
              });
        });
  }

  // Detiene la preparación o descarga y conserva lo pendiente.
  private void stopBatch() {
    if (bulkLoading) {
      lookupCancelled = true;
      downloadStatus("Deteniendo preparación… Se conservarán los enlaces ya consultados.");
      cancelBatch.setEnabled(false);
      return;
    }
    cancelled = true;
    if (trackDownloader != null) trackDownloader.cancel();
    downloadStatus("Deteniendo… Las canciones pendientes quedan en la lista.");
    cancelBatch.setEnabled(false);
  }

  // Toma una copia de los pendientes para descargarlos.
  private void startBatch() {
    if (busy || lookupBusy) return;
    final List<DownloadQueue.Entry> batch = downloadQueue.pending();
    if (batch.isEmpty()) {
      toast("Agrega canciones a tu lista.");
      return;
    }
    startDownloads(batch, true);
  }

  // Descarga una canción a la vez y añade cada archivo terminado a la biblioteca.
  private void startDownloads(List<DownloadQueue.Entry> batch, boolean queued) {
    if (busy || lookupBusy || batch.isEmpty()) return;
    DownloadPlan plan = new DownloadPlan(batch, tracks);
    if (!plan.similar.isEmpty()) {
      new AlertDialog.Builder(this)
          .setTitle("Revisar posibles duplicados")
          .setMessage(duplicateDownloadSummary(plan))
          .setNegativeButton("Cancelar", null)
          .setPositiveButton(
              "Omitir coincidencias", (d, which) -> applyDownloadPlan(batch, queued, plan, false))
          .setNeutralButton(
              "Descargar posibles versiones",
              (d, which) -> applyDownloadPlan(batch, queued, plan, true))
          .show();
      return;
    }
    applyDownloadPlan(batch, queued, plan, false);
  }

  private String duplicateDownloadSummary(DownloadPlan plan) {
    StringBuilder message =
        new StringBuilder(
            plan.similar.size()
                + " canciones coinciden en nombre y artista con tu biblioteca o con otra del"
                + " lote:\n\n");
    for (int index = 0; index < Math.min(6, plan.similar.size()); index++) {
      DownloadQueue.Entry entry = plan.similar.get(index);
      message.append("• ").append(entry.title).append(" · ").append(entry.artist).append('\n');
    }
    if (plan.similar.size() > 6)
      message.append("Y ").append(plan.similar.size() - 6).append(" más.\n");
    return message
        .append(
            "\n"
                + "Omitir las quita del listado sin descargarlas. Puedes continuar si son otras"
                + " versiones. Las coincidencias del mismo video se omiten siempre.")
        .toString();
  }

  private void applyDownloadPlan(
      List<DownloadQueue.Entry> batch, boolean queued, DownloadPlan plan, boolean allowSimilar) {
    if (busy || lookupBusy) return;
    List<DownloadQueue.Entry> ready = new ArrayList<>();
    int omitted = 0;
    for (DownloadQueue.Entry entry : batch) {
      boolean skip =
          plan.existing.contains(entry) || (!allowSimilar && plan.similar.contains(entry));
      if (skip) {
        omitted++;
        if (queued) downloadQueue.complete(entry.url);
      } else {
        if (allowSimilar && plan.similar.contains(entry)) {
          entry.allowSimilar = true;
          if (queued)
            for (DownloadQueue.Entry saved : downloadQueue.entries)
              if (saved.url.equals(entry.url)) saved.allowSimilar = true;
        }
        ready.add(entry);
      }
    }
    saveQueue();
    renderQueue();
    if (ready.isEmpty()) {
      downloadStatus(omitted + " coincidencias omitidas. No se descargaron copias nuevas.");
      return;
    }
    cancelled = false;
    trackDownloader.resetCancellation();
    busy = true;
    cancelBatch.setEnabled(true);
    controls();
    downloadStatus("Preparando " + ready.size() + " canciones…");
    scrollToSection(status);
    getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    List<Track> known = new ArrayList<>(tracks);
    final int alreadyOmitted = omitted;
    jobs.execute(() -> runDownloadBatch(ready, queued, known, alreadyOmitted));
  }

  /**
   * Recorre una copia del listado en el hilo de trabajo. queued indica si hay que actualizar
   * pendientes o si es una descarga individual.
   */
  private void runDownloadBatch(
      List<DownloadQueue.Entry> batch, boolean queued, List<Track> known, int alreadyOmitted) {
    int completed = 0;
    int failed = 0;
    int omitted = alreadyOmitted;
    try {
      for (int index = 0; index < batch.size(); index++) {
        if (cancelled || Thread.currentThread().isInterrupted()) break;
        DownloadQueue.Entry entry = batch.get(index);
        SongDuplicates.Match duplicate =
            SongDuplicates.find(known, SongDuplicates.candidate(entry));
        if (duplicate != null && (duplicate.exact || !entry.allowSimilar)) {
          omitted++;
          if (queued)
            ui(
                () -> {
                  downloadQueue.complete(entry.url);
                  saveQueue();
                  renderQueue();
                });
          continue;
        }
        int position = index + 1;
        ui(() -> showDownloadStarted(entry, position, batch.size(), queued));
        try {
          Track downloaded =
              trackDownloader.download(
                  entry,
                  (bytes, total, startedAt) ->
                      showDownloadProgress(
                          entry.title, position, batch.size(), bytes, total, startedAt));
          completed++;
          known.add(downloaded);
          ui(() -> addDownloadedTrack(entry, downloaded, queued));
        } catch (Exception failure) {
          if (cancelled || Thread.currentThread().isInterrupted()) {
            if (queued) ui(() -> updateDownloadState(entry, DownloadQueue.PENDING, ""));
            break;
          }
          failed++;
          String reason =
              failure instanceof IOException && failure.getMessage() != null
                  ? failure.getMessage()
                  : "No disponible o sin conexión. Vuelve a intentar.";
          ui(() -> showDownloadFailed(entry, reason, queued));
        }
      }
    } finally {
      int finalCompleted = completed;
      int finalFailed = failed;
      int finalOmitted = omitted;
      ui(() -> finishDownloads(queued, finalCompleted, finalFailed, finalOmitted));
    }
  }

  /** Estos cambios de estado y vistas solo se ejecutan en el hilo de la pantalla. */
  private void showDownloadStarted(
      DownloadQueue.Entry entry, int position, int total, boolean queued) {
    if (queued) updateDownloadState(entry, DownloadQueue.RUNNING, "");
    downloadStatus(position + "/" + total + " · Consultando " + entry.title);
  }

  private void updateDownloadState(DownloadQueue.Entry entry, String state, String error) {
    downloadQueue.update(entry.url, state, error);
    saveQueue();
    renderQueue();
  }

  /** El descargador llama desde su hilo; este método envía el mensaje al hilo de la pantalla. */
  private void showDownloadProgress(
      String title, int position, int count, long bytes, long total, long startedAtNanos) {
    String message =
        String.format(
            Locale.ROOT,
            "%d/%d · %s\n%s · %.1f MB · %.0f KB/s",
            position,
            count,
            title,
            total > 0 ? (bytes * 100 / total) + " %" : "…",
            bytes / 1048576.0,
            bytes / 1024.0 / Math.max(.1, (System.nanoTime() - startedAtNanos) / 1e9));
    ui(
        () -> {
          if (!cancelled) downloadStatus(message);
        });
  }

  /** Publica en la biblioteca solo archivos que el descargador ya terminó de guardar. */
  private void addDownloadedTrack(DownloadQueue.Entry entry, Track downloaded, boolean queued) {
    savedQuality = entry.quality.label;
    tracks.add(downloaded);
    if (queued) downloadQueue.complete(entry.url);
    saveLibraryAndQueue();
    renderSongs();
    if (player != null) player.setQueue(tracks);
    renderQueue();
  }

  private void showDownloadFailed(DownloadQueue.Entry entry, String reason, boolean queued) {
    if (queued) updateDownloadState(entry, DownloadQueue.FAILED, reason);
    else downloadStatus("No se pudo descargar " + entry.title + ": " + reason);
  }

  /** Restablece los controles y permite volver a intentar las entradas pendientes. */
  private void finishDownloads(boolean queued, int completed, int errors, int omitted) {
    busy = false;
    getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    renderQueue();
    if (queued) {
      downloadStatus(
          (cancelled ? "Detenido. " : "Lista terminada. ")
              + completed
              + " descargadas · "
              + errors
              + " fallidas · "
              + omitted
              + " duplicadas omitidas. Las pendientes pueden reintentarse.");
    } else if (cancelled) {
      downloadStatus("Descarga detenida. Tu lista se conserva.");
    } else if (completed > 0) {
      downloadStatus("✓ Guardada en tu biblioteca · " + savedQuality);
    } else if (omitted > 0) {
      downloadStatus("Ya tienes esta canción. No se descargó otra copia.");
    } else if (errors == 0) {
      downloadStatus("No se descargó ninguna canción.");
    }
  }

  private static void copy(InputStream in, OutputStream out) throws IOException {
    byte[] b = new byte[65536];
    int n;
    while ((n = in.read(b)) != -1) out.write(b, 0, n);
  }

  // Recibe un enlace compartido desde otra app y abre Descargas.
  private void acceptShare(Intent i) {
    if (Intent.ACTION_SEND.equals(i.getAction())) {
      String s = i.getStringExtra(Intent.EXTRA_TEXT);
      if (s != null) {
        link.setText(s);
        linksPanel.setVisibility(View.VISIBLE);
        selectTab(PAGE_DOWNLOADS);
      }
    }
  }

  @Override
  protected void onNewIntent(Intent i) {
    super.onNewIntent(i);
    acceptShare(i);
  }

  private String clock(int ms) {
    return String.format(Locale.ROOT, "%d:%02d", ms / 60000, ms / 1000 % 60);
  }

  // Actualiza el botón que indica si el modo aleatorio está activo.
  private void refreshShuffle() {
    if (player != null && shuffleButton != null) {
      boolean enabled = player.shuffleEnabled();
      shuffleButton.setText(enabled ? "⇄ Aleatorio: activado" : "⇄ Aleatorio: desactivado");
      shuffleButton.setTextColor(
          enabled
              ? palette.accent
              : (palette.original() ? 0xfff1e7da : ThemePalette.foreground(palette.button)));
      shuffleButton.setContentDescription(
          enabled ? "Desactivar modo aleatorio" : "Activar modo aleatorio");
    }
  }

  // Cada medio segundo actualiza títulos, portadas y posición desde el servicio.
  private final Runnable tick =
      new Runnable() {
        @Override
        public void run() {
          if (player != null) refreshPlaybackUi();
          handler.postDelayed(this, PLAYER_REFRESH_MS);
        }
      };

  private void refreshPlaybackUi() {
    refreshPlaybackHeader();
    refreshShuffle();
    refreshPlayerLabels();
    refreshPlayerArtwork();
    refreshPlaybackProgress();
    if (!player.error.isEmpty()) {
      toast(player.error);
      player.error = "";
    }
  }

  private void refreshPlaybackHeader() {
    boolean playing = player != null && player.playing();
    if (foreground && playing) visualizerPermission.offerOnPlayback();
    brandLogo.setPlayback(playing, playing ? player.audioSessionId() : 0);
  }

  private void refreshPlayerLabels() {
    updateAnimatedText(now, player.title());
    updateAnimatedText(miniTitle, player.title());
    updateAnimatedText(play, player.willPlay() ? "Pausar" : "Reproducir");
    updateAnimatedText(miniPlay, player.willPlay() ? "Ⅱ" : "▶");
    updateAnimatedText(miniSubtitle, player.isPreparing() ? "Cargando audio…" : player.isOnline() ? "En línea" : "Biblioteca");
    Track current = player.currentTrack();
    boolean online = player.isOnline() && current != null;
    SongDuplicates.Match existing = online ? SongDuplicates.find(tracks, current) : null;
    saveOnlineButton.setVisibility(online ? View.VISIBLE : View.GONE);
    saveOnlineButton.setEnabled(online && !busy && (existing == null || !existing.exact));
    String saveLabel = existing != null && existing.exact ? "✓ Guardada" : "↓ Guardar";
    if (!saveLabel.contentEquals(saveOnlineButton.getText())) saveOnlineButton.setText(saveLabel);
  }

  /** Solo vuelve a cargar las imágenes cuando cambia la canción o su portada. */
  private void refreshPlayerArtwork() {
    Track current = player.currentTrack();
    String id = current == null ? "empty" : current.uri + "\n" + current.cover;
    if (id.equals(shownCover)) return;
    shownCover = id;
    updateAnimatedText(
        artist, (current == null || current.artist.isEmpty() ? "Tu biblioteca" : current.artist)
            + (player.isOnline() ? " · En línea" : ""));
    reveal(playerCover, 0, 0);
    reveal(miniCover, 0, 0);
    covers.bind(
        playerCover,
        current,
        () -> {
          reveal(playerCover, 0, 0);
          if (player != null) player.refreshArtwork();
        });
    covers.bind(miniCover, current, () -> reveal(miniCover, 0, 0));
  }

  /** No sobrescribe la posición mientras el usuario arrastra la barra de avance. */
  private void refreshPlaybackProgress() {
    seek.setPlaying(player.playing());
    if (!seeking) {
      seek.setMax(Math.max(player.duration(), 1));
      seek.setProgress(player.position());
    }
    time.setText(player.isPreparing() ? "Cargando audio…" : clock(player.position()) + " / " + clock(player.duration()));
    seek.setEnabled(!player.isPreparing());
  }

  @Override
  protected void onResume() {
    super.onResume();
    foreground = true;
    brandLogo.setForeground(true);
    refreshPlaybackHeader();
  }

  @Override
  protected void onPause() {
    foreground = false;
    brandLogo.setForeground(false);
    super.onPause();
  }

  @Override
  public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
    super.onRequestPermissionsResult(requestCode, permissions, results);
    if (requestCode == VisualizerPermission.REQUEST_CODE) {
      visualizerPermission.onResult();
      refreshPlaybackHeader();
    }
  }

  // Guarda la pestaña y libera conexiones, tareas y recursos de la pantalla.
  @Override
  public void onDestroy() {
    getPreferences(0).edit().putInt("tab", selectedTab).apply();
    if (covers != null) covers.close();
    if (updater != null) updater.close();
    if (brandLogo != null) brandLogo.setForeground(false);
    if (visualizerPermission != null) visualizerPermission.close();
    handler.removeCallbacksAndMessages(null);
    cancelled = true;
    if (trackDownloader != null) trackDownloader.cancel();
    jobs.shutdownNow();
    lookups.shutdownNow();
    if (bound) unbindService(connection);
    super.onDestroy();
  }
}
