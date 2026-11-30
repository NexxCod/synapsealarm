package cl.local.synapse;
import android.app.*; import android.os.*; import android.content.*; import android.webkit.*; import android.widget.*; import android.view.*; import android.net.Uri;

public class MainActivity extends Activity {
 static final String HOST="sjdcwm.synapsetimed.cl"; WebView web;
 static boolean allowed(String url){ try { Uri u=Uri.parse(url); return "https".equals(u.getScheme()) && HOST.equalsIgnoreCase(u.getHost()) && (u.getPort()==-1 || u.getPort()==443); } catch(Exception e){return false;} }
 private final java.util.ArrayDeque<String> events = new java.util.ArrayDeque<>();
 private boolean desktop;
 private String mobileUserAgent;

 private LinearLayout controls;
 private boolean fullScreen;
 private static final String FOCUS_DIAGNOSTICS = """
  (() => {
    if (window.__synapseFocusDiagnostics) return;
    window.__synapseFocusDiagnostics = true;
    for (const event of ['focusin', 'focusout', 'change', 'submit']) {
      document.addEventListener(event, () => console.info('SynapseFocus:' + event), true);
    }
  })();
  """;

 private static final String PORTAL_PRESENTATION = """
  (() => {
    const header = document.getElementById('tblExamsHeader');
    const exams = document.getElementById('tblExams');
    if (!header || !exams) return false;
    if (!document.getElementById('synapse-monitor-presentation')) {
      const style = document.createElement('style');
      style.id = 'synapse-monitor-presentation';
      style.textContent = `
        #tblExamsHeader th { border-bottom-color: #bdbdbd; }
        #tblExams tr.datatablebody > td { border-bottom-color: #e0e0e0; }
        #tblExamsHeader :is(input, button, select, a):focus-visible,
        #ctl00_MainContent_lkSearch:focus-visible { outline: 2px solid #b10000; outline-offset: 2px; }
      `;
      document.head.append(style);
    }
    return Boolean(document.getElementById('ctl00_MainContent_lkSearch'));
  })()
  """;

 private static final int EXPORT_SETTINGS = 301;
 private static final int IMPORT_SETTINGS = 302;

 private void showBackups() {
  new AlertDialog.Builder(this).setTitle("Respaldo de configuración")
   .setItems(new String[]{"Exportar búsquedas y perfiles", "Importar desde un archivo"}, (dialog, choice) -> {
    if (choice == 0) {
     Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
      .setType("application/json").putExtra(Intent.EXTRA_TITLE, "synapse-configuracion.json");
     startActivityForResult(intent, EXPORT_SETTINGS);
    } else {
     startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
      .setType("*/*"), IMPORT_SETTINGS);
    }
   }).setNegativeButton("Cerrar", null).show();
 }

 private void writeBackup(Uri destination) {
  try {
   byte[] content = MonitorBackup.encode(monitors.exportConfiguration());
   new Thread(() -> {
    String result;
    try (java.io.OutputStream stream = getContentResolver().openOutputStream(destination, "wt")) {
     if (stream == null) throw new java.io.IOException("Destino no disponible");
     stream.write(content);
     result = "Configuración exportada";
    } catch (java.io.IOException | SecurityException e) {
     result = "No se pudo escribir el respaldo";
    }
    String message = result;
    runOnUiThread(() -> Toast.makeText(this, message, Toast.LENGTH_SHORT).show());
   }, "synapse-export").start();
  } catch (org.json.JSONException | java.io.IOException e) {
   Toast.makeText(this, "No se pudo preparar la configuración", Toast.LENGTH_SHORT).show();
  }
 }

 private void readBackup(Uri source) {
  new Thread(() -> {
   try (java.io.InputStream stream = getContentResolver().openInputStream(source)) {
    if (stream == null) throw new java.io.IOException("Archivo no disponible");
    org.json.JSONObject backup = MonitorBackup.parse(stream);
    runOnUiThread(() -> {
     if (!isFinishing() && !isDestroyed()) monitors.offerImport(backup);
    });
   } catch (java.io.IOException | org.json.JSONException | SecurityException e) {
    runOnUiThread(() -> Toast.makeText(this, "No se pudo leer el archivo de configuración", Toast.LENGTH_LONG).show());
   }
  }, "synapse-import").start();
 }

 private static final int SAVE_HTML = 101;
 private static final String CONTROL_STRUCTURE = """
  (() => {
    const selector = 'button,input,select,label,[role="button"],[role="combobox"],[role="listbox"],iframe';
    const knownRoles = ['button', 'combobox', 'listbox'];
    const knownTypes = ['button', 'submit', 'search', 'text', 'select-one', 'select-multiple'];
    return JSON.stringify(Array.from(document.querySelectorAll(selector)).slice(0, 200).map(el => {
      const tag = el.localName;
      const role = el.getAttribute('role');
      const type = el.type;
      const caption = [el.getAttribute('aria-label'), el.getAttribute('title'),
        tag === 'input' && ['button','submit'].includes(type) ? el.value : el.textContent]
        .filter(Boolean).join(' ');
      return {
        tag,
        role: knownRoles.includes(role) ? role : undefined,
        type: knownTypes.includes(type) ? type : undefined,
        buscar: /buscar|búsqueda/i.test(caption) || undefined,
        radiologos: /radi[oó]logo/i.test(caption) || undefined,
        ancho: Math.round(el.getBoundingClientRect().width)
      };
    }), null, 2);
  })();
  """;

 private String decodeResult(String result) throws org.json.JSONException {
  Object value = new org.json.JSONArray("[" + result + "]").get(0);
  if (value instanceof String) return (String) value;
  throw new org.json.JSONException("Respuesta sin texto");
 }

 private void showHtmlOptions() {
  new AlertDialog.Builder(this).setTitle("Exportar página")
   .setItems(new String[]{"Copiar estructura de controles", "Guardar HTML completo"}, (dialog, choice) -> {
    if (!allowed(web.getUrl())) return;
    if (choice == 0) {
     web.evaluateJavascript(CONTROL_STRUCTURE, raw -> {
      try {
       android.content.ClipboardManager clipboard =
        (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
       clipboard.setPrimaryClip(ClipData.newPlainText("Estructura de controles", decodeResult(raw)));
       Toast.makeText(this, "Estructura copiada", Toast.LENGTH_SHORT).show();
      } catch (org.json.JSONException e) {
       Toast.makeText(this, "No se pudo leer la estructura", Toast.LENGTH_SHORT).show();
      }
     });
    } else {
     new AlertDialog.Builder(this).setTitle("Guardar HTML completo")
      .setMessage("El archivo puede contener datos clínicos y valores de sesión. Comparte únicamente HTML de un entorno de prueba con datos ficticios.")
      .setNegativeButton("Cancelar", null).setPositiveButton("Elegir archivo", (d, w) -> {
       Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
        .setType("text/html").putExtra(Intent.EXTRA_TITLE, "synapse-pagina.html");
       startActivityForResult(intent, SAVE_HTML);
      }).show();
    }
   }).setNegativeButton("Cerrar", null).show();
 }

 @Override protected void onActivityResult(int request, int result, Intent data) {
  super.onActivityResult(request, result, data);
  if (result != RESULT_OK || data == null || data.getData() == null) return;
  if (request == EXPORT_SETTINGS) {
   writeBackup(data.getData());
   return;
  }
  if (request == IMPORT_SETTINGS) {
   readBackup(data.getData());
   return;
  }
  if (request != SAVE_HTML) return;
  if (!allowed(web.getUrl())) {
   Toast.makeText(this, "Abre la página de Synapse antes de exportar", Toast.LENGTH_SHORT).show();
   return;
  }
  Uri destination = data.getData();
  web.evaluateJavascript("document.documentElement.outerHTML", raw -> {
   try {
    String html = decodeResult(raw);
    java.io.OutputStream output = getContentResolver().openOutputStream(destination, "wt");
    if (output == null) throw new java.io.IOException("Destino no disponible");
    try (java.io.OutputStream stream = output) {
     stream.write(html.getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }
    Toast.makeText(this, "HTML guardado", Toast.LENGTH_SHORT).show();
   } catch (java.io.IOException | org.json.JSONException e) {
    Toast.makeText(this, "No se pudo guardar el HTML", Toast.LENGTH_LONG).show();
   }
  });
 }

 private static final String PHYSICIAN = "document.getElementById('ctl00_MainContent_ddlPhysician')";
 private static final String SEARCH = "document.getElementById('ctl00_MainContent_lkSearch')";
 private boolean pageLoading;
 private SavedMonitors monitors;

 static WebResourceResponse intercept(WebResourceRequest request) {
  if (allowed(request.getUrl().toString())) return null;
  return new WebResourceResponse("text/plain", "UTF-8", new java.io.ByteArrayInputStream(new byte[0]));
 }

 private void selectPhysician() {
  if (pageLoading || !allowed(web.getUrl())) return;
  web.evaluateJavascript("(() => { const select = " + PHYSICIAN +
   "; return select ? JSON.stringify({selected: select.selectedIndex," +
   " labels: Array.from(select.options, option => option.text)}) : null; })()", raw -> {
   try {
    org.json.JSONObject options = new org.json.JSONObject(decodeResult(raw));
    org.json.JSONArray labels = options.getJSONArray("labels");
    String[] names = new String[labels.length()];
    for (int i = 0; i < names.length; i++) names[i] = labels.getString(i);
    new AlertDialog.Builder(this).setTitle("Radiólogos")
     .setSingleChoiceItems(names, options.getInt("selected"), (dialog, choice) -> {
      dialog.dismiss();
      if (pageLoading || !allowed(web.getUrl())) return;
      web.evaluateJavascript("(() => { const select = " + PHYSICIAN +
       "; if (!select || " + choice + " >= select.options.length) return;" +
       " select.selectedIndex = " + choice +
       "; select.dispatchEvent(new Event('change', {bubbles: true})); })()", null);
     }).setNegativeButton("Cerrar", null).show();
   } catch (org.json.JSONException e) {
    Toast.makeText(this, "Abre Exámenes Generales para elegir un radiólogo", Toast.LENGTH_SHORT).show();
   }
  });
 }

 static final int INK = 0xFF262626;
 static final int ACCENT = 0xFFB10000;
 static final int GRAPHITE = 0xFF363636;
 static final int PAPER = 0xFFF4F4F4;
 static final int WHITE = android.graphics.Color.WHITE;
 private View dashboard;
 private LinearLayout portalActions;
 private Button monitorsTab;
 private Button synapseTab;
 private boolean portalVisible;
 private boolean portalHasFilters;
 private String calibrationField;
 private boolean testPermissionPending;

 int dp(int size) {
  return Math.round(size * getResources().getDisplayMetrics().density);
 }

 static android.graphics.drawable.GradientDrawable surface(int color, float radius) {
  android.graphics.drawable.GradientDrawable shape = new android.graphics.drawable.GradientDrawable();
  shape.setColor(color);
  shape.setCornerRadius(radius);
  return shape;
 }

 Button action(String title, boolean primary) {
  Button button = new Button(this);
  button.setAllCaps(false);
  button.setText(title);
  button.setTextSize(14);
  button.setTypeface(null, android.graphics.Typeface.BOLD);
  button.setMinWidth(0);
  button.setMinimumWidth(0);
  button.setMinHeight(dp(48));
  button.setPadding(dp(6), 0, dp(6), 0);
  styleAction(button, primary);
  return button;
 }

 private void styleAction(Button button, boolean primary) {
  button.setTextColor(primary ? WHITE : INK);
  button.setBackground(new android.graphics.drawable.RippleDrawable(
   android.content.res.ColorStateList.valueOf(0x22B10000),
   surface(primary ? ACCENT : 0xFFE9E9E9, dp(14)), null));
 }

 private void addAction(LinearLayout row, Button button) {
  LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(48), 1);
  params.setMargins(dp(3), dp(3), dp(3), dp(3));
  row.addView(button, params);
 }

 void showPortal(boolean visible) {
  if (!visible) cancelCalibration();
  portalVisible = visible;
  web.setVisibility(visible ? View.VISIBLE : View.GONE);
  portalActions.setVisibility(visible && portalHasFilters ? View.VISIBLE : View.GONE);
  dashboard.setVisibility(visible ? View.GONE : View.VISIBLE);
  styleAction(monitorsTab, !visible);
  styleAction(synapseTab, visible);
  monitorsTab.setSelected(!visible);
  synapseTab.setSelected(visible);
 }

 private String templateScript;
 private String templateUrl;

 void openTemplate(boolean general, String script) {
  templateUrl = SavedMonitors.LIST + (general ? "?tab=0" : "");
  templateScript = script;
  showPortal(true);
  web.loadUrl(templateUrl);
 }

 private void applyPendingTemplate(WebView view, String url) {
  if (templateScript == null || !url.equals(view.getUrl())) return;
  String script = templateScript;
  templateScript = null;
  if (!url.equals(templateUrl)) {
   monitors.clearTemplateSuggestion();
   Toast.makeText(this, "Inicia sesión en Synapse y vuelve a abrir la plantilla", Toast.LENGTH_LONG).show();
   return;
  }
  view.evaluateJavascript(script, result -> {
   if ("true".equals(result)) {
    Toast.makeText(this, "Revisa los resultados y toca Guardar búsqueda", Toast.LENGTH_LONG).show();
   } else {
    monitors.clearTemplateSuggestion();
    Toast.makeText(this, "No se pudieron aplicar todos los filtros de la plantilla", Toast.LENGTH_LONG).show();
   }
  });
 }

 void openSynapseList(boolean general) {
  monitors.clearTemplateSuggestion();
  web.loadUrl(SavedMonitors.LIST + (general ? "?tab=0" : ""));
 }

 private void chooseList() {
  new AlertDialog.Builder(this).setTitle("Listados de Synapse")
   .setItems(new String[]{"Exámenes Generales", "Mis exámenes por dictar"}, (dialog, choice) -> {
    monitors.clearTemplateSuggestion();
    web.loadUrl(SavedMonitors.LIST + (choice == 0 ? "?tab=0" : ""));
   }).show();
 }

 private void searchPortal() {
  if (pageLoading || !allowed(web.getUrl())) return;
  web.evaluateJavascript("(() => { const search = " + SEARCH +
   "; if (!search) return false; search.click(); return true; })()", raw -> {
    if (!"true".equals(raw)) Toast.makeText(this, "Buscar no está disponible", Toast.LENGTH_SHORT).show();
   });
 }

 private void addPortalControls() {
  portalActions = new LinearLayout(this);
  portalActions.setOrientation(LinearLayout.VERTICAL);
  portalActions.setPadding(dp(12), 0, dp(12), dp(8));
  controls.addView(portalActions);
  LinearLayout filters = new LinearLayout(this);
  portalActions.addView(filters);
  Button lists = action("Listados", false);
  addAction(filters, lists);
  lists.setOnClickListener(v -> chooseList());
  Button physician = action("Radiólogos", false);
  addAction(filters, physician);
  physician.setOnClickListener(v -> selectPhysician());
  Button search = action("Buscar", false);
  addAction(filters, search);
  search.setOnClickListener(v -> searchPortal());
  Button save = action("Guardar búsqueda", true);
  addAction(filters, save);
  ((LinearLayout.LayoutParams) save.getLayoutParams()).weight = 1.4f;
  save.setOnClickListener(v -> {
   if (!pageLoading) monitors.capture(web);
  });
 }

 private void showTools(View anchor) {
  PopupMenu menu = new PopupMenu(this, anchor);
  menu.getMenu().add(0, 1, 0, "Diagnóstico");
  menu.getMenu().add(0, 2, 0, "Probar notificación");
  menu.getMenu().add(0, 7, 0, "Novedades");
  menu.getMenu().add(0, 8, 0, "Avisos de interrupción");
  menu.getMenu().add(0, 9, 0, "Respaldo");
  if (portalVisible) {
   menu.getMenu().add(0, 3, 0, desktop ? "Vista móvil" : "Vista de escritorio");
   menu.getMenu().add(0, 4, 0, "Pantalla completa");
   menu.getMenu().add(0, 5, 0, "Exportar HTML");
   menu.getMenu().add(0, 6, 0, calibrationField == null ? "Calibrar exclusiones" : "Cancelar calibración");
  }
  menu.setOnMenuItemClickListener(item -> {
   switch (item.getItemId()) {
    case 1: showDiagnostic(); return true;
    case 2: testNotification(); return true;
    case 3: toggleDesktop(); return true;
    case 4:
     setFullScreen(true);
     Toast.makeText(this, "Pulsa Atrás para recuperar la barra", Toast.LENGTH_SHORT).show();
     return true;
    case 5: showHtmlOptions(); return true;
    case 7: monitors.showUpdates(); return true;
    case 8: monitors.showHealthOptions(); return true;
    case 9: showBackups(); return true;
    case 6:
     if (calibrationField == null) calibrateExclusions();
     else cancelCalibration();
     return true;
    default: return false;
   }
  });
  menu.show();
 }

 private void calibrateExclusions() {
  if (pageLoading || !portalHasFilters || !allowed(web.getUrl())) {
   Toast.makeText(this, "Abre un listado de Synapse con resultados", Toast.LENGTH_SHORT).show();
   return;
  }
  String[] labels = {"Procedimiento médico", "Radiólogo"};
  new AlertDialog.Builder(this).setTitle("Calibrar exclusiones")
   .setItems(labels, (dialog, choice) -> {
    String field = choice == 0 ? "procedimiento" : "radiólogo";
    new AlertDialog.Builder(this).setTitle(labels[choice])
     .setMessage("Toca una celda de esa columna en una fila de examen. La app guardará la posición de la celda.")
     .setNegativeButton("Cancelar", null)
     .setPositiveButton("Elegir celda", (prompt, button) -> {
      calibrationField = field;
      web.evaluateJavascript(SavedMonitors.CALIBRATION, result -> {
       if (!"true".equals(result)) {
        calibrationField = null;
        Toast.makeText(this, "Busca primero un listado con al menos un examen", Toast.LENGTH_LONG).show();
       } else {
        Toast.makeText(this, "Toca una celda de " + field, Toast.LENGTH_LONG).show();
       }
      });
     }).show();
   }).setNegativeButton("Cerrar", null).show();
 }

 private void cancelCalibration() {
  if (calibrationField == null) return;
  calibrationField = null;
  web.evaluateJavascript(SavedMonitors.CANCEL_CALIBRATION, null);
 }

 private void testNotification() {
  if (android.os.Build.VERSION.SDK_INT >= 33
    && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
     != android.content.pm.PackageManager.PERMISSION_GRANTED) {
   testPermissionPending = true;
   requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS}, 202);
   return;
  }
  monitors.testNotification();
 }

 @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
  super.onRequestPermissionsResult(request, permissions, results);
  if (request == 204) {
   if (results.length == 0 || results[0] != android.content.pm.PackageManager.PERMISSION_GRANTED) {
    monitors.notificationPermissionDenied();
   }
   return;
  }
  if (request == 203) {
   if (results.length > 0 && results[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {
    monitors.startBackground();
   }
   return;
  }
  if (request != 202 || !testPermissionPending) return;
  testPermissionPending = false;
  if (results.length > 0 && results[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) {
   monitors.testNotification();
  } else {
   Toast.makeText(this, "Permiso de notificaciones desactivado", Toast.LENGTH_LONG).show();
  }
 }

 @Override protected void onResume() {
  super.onResume();
  monitors.resume();
 }

 @Override protected void onPause() {
  monitors.pause();
  super.onPause();
 }

 private void setFullScreen(boolean enabled) {
  fullScreen=enabled;
  controls.setVisibility(enabled ? View.GONE : View.VISIBLE);
  Window window=getWindow();
  if (enabled) {
   window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
  } else {
   window.clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
  }
  ((View) controls.getParent()).requestApplyInsets();
 }

 synchronized void record(String event) {
  if (events.size() == 40) events.removeFirst();
  events.addLast(java.time.LocalTime.now().withNano(0) + " · " + event);
 }

 private synchronized String diagnostic() {
  return events.isEmpty() ? "Todavía no hay eventos." : String.join("\n", events);
 }

 @Override public void onCreate(Bundle state) {
  super.onCreate(state);
  LinearLayout root = new LinearLayout(this);
  root.setOrientation(LinearLayout.VERTICAL);
  root.setBackgroundColor(PAPER);
  root.setOnApplyWindowInsetsListener((view, insets) -> {
   view.setPadding(insets.getSystemWindowInsetLeft(), fullScreen ? 0 : insets.getSystemWindowInsetTop(),
    insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
   return insets;
  });
  setContentView(root);
  monitors = TurnService.running == null ? new SavedMonitors(this) : TurnService.running;
  monitors.attach(this);
  controls = new LinearLayout(this);
  controls.setOrientation(LinearLayout.VERTICAL);
  root.addView(controls);
  LinearLayout masthead = new LinearLayout(this);
  masthead.setGravity(Gravity.CENTER_VERTICAL);
  masthead.setPadding(dp(20), dp(7), dp(12), dp(7));
  masthead.setBackgroundColor(GRAPHITE);
  controls.addView(masthead);
  ImageView mark = new ImageView(this);
  mark.setImageResource(R.drawable.ic_synapse_foreground);
  mark.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
  mark.setBackground(surface(0xFF262626, dp(12)));
  LinearLayout.LayoutParams markParams = new LinearLayout.LayoutParams(dp(44), dp(44));
  markParams.setMarginEnd(dp(10));
  masthead.addView(mark, markParams);
  TextView identity = new TextView(this);
  identity.setText("Synapse Monitor");
  identity.setTextColor(WHITE);
  identity.setTextSize(23);
  identity.setTypeface(null, android.graphics.Typeface.BOLD);
  masthead.addView(identity, new LinearLayout.LayoutParams(0, -2, 1));
  Button tools = action("Más", false);
  masthead.addView(tools, new LinearLayout.LayoutParams(dp(64), dp(48)));
  tools.setOnClickListener(this::showTools);

  LinearLayout tabs = new LinearLayout(this);
  tabs.setPadding(dp(12), dp(8), dp(12), dp(6));
  controls.addView(tabs);
  monitorsTab = action("Monitores", true);
  synapseTab = action("Synapse", false);
  addAction(tabs, monitorsTab);
  addAction(tabs, synapseTab);
  monitorsTab.setOnClickListener(v -> showPortal(false));
  synapseTab.setOnClickListener(v -> showPortal(true));
  addPortalControls();

  dashboard = monitors.createPanel();
  root.addView(dashboard, new LinearLayout.LayoutParams(-1, 0, 1));
  web = new WebView(this);
  root.addView(web, new LinearLayout.LayoutParams(-1, 0, 1));
  WebSettings s = web.getSettings();
  s.setJavaScriptEnabled(true);
  s.setDomStorageEnabled(true);
  s.setAllowFileAccess(false);
  s.setAllowContentAccess(false);
  s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
  s.setUseWideViewPort(true);
  s.setLoadWithOverviewMode(true);
  s.setBuiltInZoomControls(true);
  s.setDisplayZoomControls(false);
  CookieManager.getInstance().setAcceptThirdPartyCookies(web, false);
 mobileUserAgent=s.getUserAgentString();
 web.setWebChromeClient(new WebChromeClient() {
  @Override public boolean onConsoleMessage(ConsoleMessage message) {
   String line = message.message();
   String marker = "SynapseCalibration:";
   if (line.startsWith(marker)) {
    if (calibrationField != null && portalVisible && !pageLoading && allowed(web.getUrl())) {
     String field = calibrationField;
     cancelCalibration();
     monitors.saveColumnCalibration(web.getUrl(), field, line.substring(marker.length()));
    }
    return true;
   }
   switch (line) {
    case "SynapseFocus:focusin": record("Un control recibió el foco"); return true;
    case "SynapseFocus:focusout": record("Un control perdió el foco"); return true;
    case "SynapseFocus:change": record("Cambio en un control"); return true;
    case "SynapseFocus:submit": record("Envío de formulario"); return true;
    default: return super.onConsoleMessage(message);
   }
  }
 });
 web.setWebViewClient(new WebViewClient() {
  @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
   return !allowed(r.getUrl().toString());
  }
  @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
   if (!allowed(r.getUrl().toString())) {
    return new WebResourceResponse("text/plain", "UTF-8", new java.io.ByteArrayInputStream(new byte[0]));
   }
   if (r.isForMainFrame()) {
    String method=r.getMethod();
    record("Solicitud principal · " + ("GET".equals(method) || "POST".equals(method) ? method : "Otro método"));
   }
   return null;
  }
  @Override public void onPageStarted(WebView v, String url, android.graphics.Bitmap icon) {
   pageLoading = true;
   calibrationField = null;
   if (allowed(url)) record("Inicio de carga de página");
  }
  @Override public void onPageFinished(WebView v, String url) {
   pageLoading = false;
   if (allowed(url)) {
    record("Fin de carga de página");
    v.evaluateJavascript(FOCUS_DIAGNOSTICS, null);
    monitors.refreshPhysicians(v);
    monitors.refreshFilterOptions(v, url);
    v.evaluateJavascript(PORTAL_PRESENTATION, result -> {
     if (!url.equals(v.getUrl()) || pageLoading) return;
     portalHasFilters = "true".equals(result);
     portalActions.setVisibility(portalVisible && portalHasFilters ? View.VISIBLE : View.GONE);
     applyPendingTemplate(v, url);
    });
   }
  }
  @Override public void onReceivedHttpError(WebView v, WebResourceRequest r, WebResourceResponse response) {
   if (r.isForMainFrame() && allowed(r.getUrl().toString())) {
    record("Error HTTP · " + response.getStatusCode());
   }
  }
 });
 showPortal(state != null && state.getBoolean("portal"));
 if (openMonitorLink(getIntent())) getIntent().setData(null);
 else web.loadUrl(SavedMonitors.LIST);
 }

 private boolean openMonitorLink(Intent intent) {
  Uri link = intent.getData();
  if (link == null || !"synapse-monitor".equals(link.getScheme()) || !"search".equals(link.getHost())) return false;
  monitors.openFromNotification(link.getLastPathSegment());
  return true;
 }

 @Override protected void onNewIntent(Intent intent) {
  super.onNewIntent(intent);
  if (openMonitorLink(intent)) intent.setData(null);
  setIntent(intent);
 }

 @Override protected void onDestroy() {
  monitors.detach(this);
  controls.removeAllViews();
  ((android.view.ViewGroup) web.getParent()).removeView(web);
  web.destroy();
  super.onDestroy();
 }

 private void toggleDesktop() {
  WebSettings s = web.getSettings();
  desktop=!desktop;
  String desktopUserAgent=mobileUserAgent
    .replaceFirst("\\(Linux; Android[^)]*\\)", "(X11; Linux x86_64)")
    .replace(" Mobile", "")
    .replace("; wv", "");
  s.setUserAgentString(desktop ? desktopUserAgent : mobileUserAgent);
  s.setLoadWithOverviewMode(!desktop);
  web.setInitialScale(desktop ? 100 : 0);
  web.setHorizontalScrollBarEnabled(desktop);
  record(desktop ? "Vista de escritorio activada" : "Vista móvil activada");
  web.reload();
 }

 private void showDiagnostic() {
  String result=diagnostic();
  ScrollView scroll=new ScrollView(this);
  TextView details=new TextView(this);
  details.setText(result);
  details.setTextIsSelectable(true);
  scroll.addView(details);
  new AlertDialog.Builder(this).setTitle("Diagnóstico de navegación")
   .setView(scroll).setNegativeButton("Cerrar", null)
   .setNeutralButton("Limpiar", (d,w) -> {
    synchronized (this) { events.clear(); }
   })
   .setPositiveButton("Copiar", (d,w) -> {
    android.content.ClipboardManager clipboard=(android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
    clipboard.setPrimaryClip(ClipData.newPlainText("Diagnóstico", result));
   }).show();
 }

 @Override protected void onSaveInstanceState(Bundle state) {
  state.putBoolean("portal", portalVisible);
  super.onSaveInstanceState(state);
 }

 @Override public void onBackPressed() {
  if (calibrationField != null) cancelCalibration();
  else if (fullScreen) setFullScreen(false);
  else if (portalVisible && web.canGoBack()) web.goBack();
  else if (portalVisible) showPortal(false);
  else super.onBackPressed();
 }
}
