package cl.local.synapse;

import android.Manifest;
import android.app.AlertDialog;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.*;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.Set;

final class SavedMonitors {
    static final String LIST = "https://sjdcwm.synapsetimed.cl/M_Relatorios/ReportsList.aspx";
    private static final String CHANNEL = "new-exams";
    private static final String SILENT_CHANNEL = "new-exams-silent";
    private static final String PRIORITY_CHANNEL = "new-exams-priority";
    private static final String[] PRIORITIES = {"Normal", "Silenciosa", "Alta · sonido y vibración"};
    private static final String HEALTH_CHANNEL = "monitor-health";
    private static final int[] MINUTES = {5, 10, 15, 30, 60, 120};
    private static final String[] INTERVAL_LABELS = {"5 minutos", "10 minutos", "15 minutos",
        "30 minutos", "1 hora", "2 horas"};
    private static final String PREFIX = "ctl00_MainContent_";
    private static final java.time.format.DateTimeFormatter DATE =
        java.time.format.DateTimeFormatter.ofPattern("dd-MM-uuuu", java.util.Locale.ROOT);
    private static final java.time.format.DateTimeFormatter TIME =
        java.time.format.DateTimeFormatter.ofPattern("H:mm", java.util.Locale.ROOT);
    private static final String FILTERS = """
        const names = ['txtPatientAgeFrom','mddPatientType','txDate','txtTimeStart',
          'mddModality','txtPatientAgeTo','mddPriorities','txtPatientLocation',
          'txEndDate','txtTimeEnd','txMedicalProcedure','ddlPhysician','mddEquipment','mddPools'];
        const prefix = 'ctl00_MainContent_';
        const fields = names.map(name => document.getElementById(prefix + name)).filter(Boolean)
          .concat([...document.querySelectorAll('input[type=checkbox][id^=ctl00_MainContent_cblSites_]')]);
        const values = el => el.tagName === 'SELECT' ? [...el.selectedOptions].map(o => o.value)
          : el.type === 'checkbox' ? el.checked : el.value;
        const snapshot = () => Object.fromEntries(fields.map(el => [el.id, values(el)]));
        const search = document.getElementById(prefix + 'lkSearch');
        """;
    private static final String EDITOR_OPTIONS = "(() => {" + FILTERS + """
        return search ? JSON.stringify(Object.fromEntries(fields.filter(el => el.tagName === 'SELECT').map(el =>
          [el.id, {multiple: el.multiple, options: [...el.options].filter(o => !o.disabled)
            .map(o => ({value: o.value, label: o.text.trim() || 'Sin filtro'}))}]))) : null;
        })()
        """;
    private static final String TABLE_LAYOUT = """
          const rowShape = row => [...row.cells].map(cell => cell.colSpan + ':' + cell.rowSpan).join(',');
          const layoutShape = (head, row) => [...head.rows].map(rowShape).join(';') + '|' + rowShape(row);
        """;
    static final String CALIBRATION = """
        (() => {
          const table = document.getElementById('tblExams');
          const header = document.getElementById('tblExamsHeader');
          if (!header || !table?.querySelector('input.__chk_study_item')) return false;
        """ + TABLE_LAYOUT + """
          if (window.__synapseCalibration) {
            table.removeEventListener('click', window.__synapseCalibration, true);
          }
          const listener = event => {
            const cell = event.target.closest('td');
            let row = cell?.closest('tr');
            while (row && row.closest('table') !== table) row = row.parentElement.closest('tr');
            const outer = row && [...row.cells].find(candidate => candidate.contains(cell));
            event.preventDefault();
            event.stopImmediatePropagation();
            event.stopPropagation();
            if (!outer || outer.colSpan !== 1 || !row.querySelector('input.__chk_study_item')) return;
            table.removeEventListener('click', listener, true);
            delete window.__synapseCalibration;
            console.info('SynapseCalibration:' + JSON.stringify({shape: layoutShape(header, row), index: outer.cellIndex}));
          };
          window.__synapseCalibration = listener;
          table.addEventListener('click', listener, true);
          return true;
        })()
        """;
    static final String CANCEL_CALIBRATION = """
        (() => {
          const table = document.getElementById('tblExams');
          if (window.__synapseCalibration) {
            table?.removeEventListener('click', window.__synapseCalibration, true);
            delete window.__synapseCalibration;
          }
        })()
        """;
    private static final String READ_LIST = """
        ((procedures, physicians, calibration) => {
          const table = document.getElementById('tblExams');
          if (!table) return {kind: 'missing', ids: [], controls: 0};
          const studies = [...table.querySelectorAll('input.__chk_study_item')];
          const ids = new Set();
          const excluded = new Set();
          const header = document.getElementById('tblExamsHeader');
        """ + TABLE_LAYOUT + """
          const width = row => [...(row?.cells || [])].reduce((sum, cell) => sum + cell.colSpan, 0);
          const column = control => {
            const cell = document.getElementById('ctl00_MainContent_' + control)?.closest('th');
            if (!header || !cell || cell.closest('table') !== header || cell.colSpan !== 1) return null;
            const cells = [...cell.parentElement.cells];
            const index = cells.slice(0, cells.indexOf(cell)).reduce((sum, value) => sum + value.colSpan, 0);
            return {cell, index};
          };
          const procedureColumn = column('txMedicalProcedure');
          const physicianColumn = column('ddlPhysician');
          const headerWidth = width(header?.rows[0]);
          const bodyRows = new Set(table.rows);
          const rowFor = study => {
            let row = study.closest('tr');
            while (row && !bodyRows.has(row)) row = row.parentElement.closest('tr');
            return row;
          };
          const edges = (cell, table) => {
            const {left, right} = cell.getBoundingClientRect();
            const origin = table.getBoundingClientRect().left;
            return {left: left - origin, right: right - origin, width: right - left};
          };
          const positionedCells = row => {
            let start = 0;
            return [...row.cells].map(cell => {
              const entry = {cell, start};
              start += cell.colSpan;
              return entry;
            });
          };
          const cellAt = (row, index) =>
            positionedCells(row).find(entry => entry.start === index && entry.cell.colSpan === 1)?.cell;
          const alignedCell = (row, target) => {
            if (!row || !target) return null;
            if (width(row) === headerWidth) {
              const direct = cellAt(row, target.index);
              if (direct) return direct;
            }
            const wanted = edges(target.cell, header);
            if (wanted.width <= 0) return null;
            const candidates = [...row.cells].filter(cell => {
              const actual = edges(cell, table);
              if (cell.colSpan !== 1 || actual.width <= 0) return false;
              const overlap = Math.min(actual.right, wanted.right) - Math.max(actual.left, wanted.left);
              return overlap >= 0.75 * Math.max(actual.width, wanted.width);
            });
            return candidates.length === 1 ? candidates[0] : null;
          };
          const normalize = text => text.normalize('NFD').replace(/[\\u0300-\\u036f]/g, '')
            .toLowerCase().replace(/\\s+/g, ' ').trim();
          const procedureTerms = procedures.map(normalize).filter(Boolean);
          const physicianTerms = physicians.map(normalize).filter(Boolean);
          const cellText = cell => cell.innerText ?? cell.textContent ?? '';
          const detailProcedure = (study, wrapper) => {
            if (!wrapper?.matches('tr.datatableexpandrow.x')) return null;
            const detail = study.closest('tr.datatablebody.y');
            const detailTable = detail?.closest('table');
            if (!detailTable || detailTable === table || !wrapper.contains(detailTable)) return null;
            const headings = [...detailTable.rows].find(row => row.matches('tr.datatableheader'));
            if (!headings) return null;
            const heading = [...headings.cells].find(cell => normalize(cellText(cell)) === 'procedimiento medico');
            if (!heading || heading.colSpan !== 1) return null;
            const position = positionedCells(headings).find(entry => entry.cell === heading);
            return cellAt(detail, position.start) || null;
          };
          const summaryPhysician = wrapper => {
            if (!physicianColumn || !wrapper?.matches('tr.datatableexpandrow.x')) return null;
            const summary = wrapper.previousElementSibling;
            if (!summary?.matches('tr.datatablebody.x[data-index]') || summary.closest('table') !== table) return null;
            // The official general list condenses several header columns in its summary row.
            const spans = [...summary.cells].map(cell => cell.colSpan).join(',');
            if (spans !== '1,2,1,2,1,1,2,1,1,1,1,1,1') return null;
            return summary.cells[8];
          };
          const person = text => normalize(text).replace(/^(dra?|doctora?)[.]? +/, '');
          const physicianSelect = document.getElementById('ctl00_MainContent_ddlPhysician');
          const directory = new Set([...(physicianSelect?.options || [])]
            .filter(option => !option.disabled && !['', '0', '-1'].includes(option.value))
            .map(option => person(option.text || '')).filter(Boolean));
          const physicianPositions = new Set();
          if (physicianTerms.length && physicianColumn && directory.size) {
            const rows = new Set(studies.map(rowFor).filter(Boolean));
            for (const row of rows) {
              const delta = width(row) - headerWidth;
              const start = physicianColumn.index + Math.min(0, delta);
              const end = physicianColumn.index + Math.max(0, delta);
              for (const entry of positionedCells(row)) {
                if (entry.cell.colSpan !== 1 || entry.start < start || entry.start > end) continue;
                const label = person(cellText(entry.cell));
                const title = person(entry.cell.getAttribute('title') || '');
                if (directory.has(label) || directory.has(title)) physicianPositions.add(entry.start);
              }
            }
          }
          const missing = new Set();
          const layouts = new Set();
          const matches = (row, target, terms, label, officialCell) => {
            if (!terms.length) return false;
            const semantic = label === 'radiólogo' && row && physicianPositions.size === 1
              ? cellAt(row, [...physicianPositions][0]) : null;
            const shape = row && header ? layoutShape(header, row) : '';
            const index = calibration[label]?.[shape];
            const calibrated = Number.isInteger(index) && index >= 0 ? row?.cells[index] : null;
            const cell = (calibrated?.colSpan === 1 ? calibrated : null) || officialCell || semantic || (label === 'radiólogo' && physicianPositions.size > 1
              ? null : alignedCell(row, target));
            if (!cell) {
              missing.add(label);
              layouts.add(label + ': encabezado ' + headerWidth + ', fila ' + width(row)
                + ', posición ' + (target ? target.index + 1 : 0)
                + (label === 'radiólogo' ? ', posiciones por selector ' + physicianPositions.size : ''));
              return false;
            }
            const text = normalize(cellText(cell));
            if (label !== 'radiólogo') return terms.some(term => text.includes(term));
            const title = normalize(cell.getAttribute('title') || '');
            return terms.some(term => text.includes(term) || title.includes(term));
          };
          for (const study of studies) {
            const id = (study.dataset.accessionnb || study.dataset.id || '').trim();
            if (!id) continue;
            const key = JSON.stringify([study.dataset.location || '', id]);
            ids.add(key);
            if (procedureTerms.length || physicianTerms.length) {
              const row = rowFor(study);
              const excludedProcedure = matches(row, procedureColumn, procedureTerms, 'procedimiento',
                procedureTerms.length ? detailProcedure(study, row) : null);
              const excludedPhysician = matches(row, physicianColumn, physicianTerms, 'radiólogo',
                physicianTerms.length ? summaryPhysician(row) : null);
              if (excludedProcedure || excludedPhysician) excluded.add(key);
            }
          }
          const empty = /^No existen datos[.]?$/i.test(table.innerText.trim());
          const kind = studies.length ? (studies.every(study =>
            (study.dataset.accessionnb || study.dataset.id || '').trim()) ? 'ready' : 'missing-id')
            : empty ? 'empty' : 'missing-controls';
          return {kind, ids: [...ids], excluded: [...excluded], missing: [...missing],
            layouts: [...layouts], controls: studies.length};
        })
        """;
    private static final String PAGER = """
        (() => {
          const footer = document.getElementById('ctl00_MainContent_tdFooterPager');
          const next = document.getElementById('ctl00_MainContent_lkNext');
          const hasNext = !!next && !next.disabled && next.getClientRects().length > 0;
          const text = (footer?.innerText || '').replace(/\\s+/g, ' ').trim();
          const count = text.match(/página (\\d+) en un total de ([\\d., ]+) registros?/i);
          return {page: count ? Number(count[1]) : 1,
            total: count ? Number(count[2].replace(/[^0-9]/g, '')) : -1, next: hasNext};
        })()
        """;
    private static final String NEXT_PAGE = """
        (() => {
          const next = document.getElementById('ctl00_MainContent_lkNext');
          if (!next || next.disabled) return false;
          next.click();
          return true;
        })()
        """;
    private static final int MAX_SEEN = 20_000;

    private static final String CAPTURE = "(() => {" + FILTERS + """
        if (!search) return null;
        const patientFields = ['txPatientID','txPatientName','txAccessionNr','txtIdDocNr',
          'familyNameCtrl_txtFirstFamilyName','familyNameCtrl_txtSecondFamilyName'];
        if (patientFields.some(name => document.getElementById(prefix + name)?.value.trim())) {
          return JSON.stringify({patientFilter: true});
        }
        return JSON.stringify({filters: snapshot(), list:
        """ + READ_LIST + "([], [], {}), pager: " + PAGER + "});})()";

    private static final String PHYSICIAN_OPTIONS = """
        (() => {
          const select = document.getElementById('ctl00_MainContent_ddlPhysician');
          if (!select) return null;
          return JSON.stringify([...new Set([...select.options]
            .filter(option => !option.disabled && !['', '0', '-1'].includes(option.value))
            .map(option => option.text.trim()).filter(Boolean))]);
        })()
        """;

    private static final class Search {
        String id = java.util.UUID.randomUUID().toString();
        String name;
        JSONArray excludedProcedures = new JSONArray();
        JSONArray excludedPhysicians = new JSONArray();
        boolean fromTurn;
        long stopAt;
        int failures;
        boolean interruptionSent;
        Search previewOf;
        Set<String> previewIds;
        int previewIncluded;
        int previewExcluded;
        boolean enabled = true;
        long lastOk;
        JSONArray history = new JSONArray();
        boolean general;
        boolean alerts;
        JSONObject filters;
        Set<String> seen;
        Set<String> manual;
        int manualCount = -1;
        int manualPage = 1;
        int pages;
        int priority;
        boolean verified;
        String userAgent;
        int unread;
        int minutes = 5;
        long due;
        boolean preferred;
        String status = "Pendiente de primera revisión";
    }

    private MainActivity activity;
    private final Context context;
    private final SharedPreferences preferences;
    private final byte[] identitySalt;
    private JSONArray profiles;
    private JSONArray updates;
    private boolean healthAlerts;
    private boolean backgroundForTurn;
    private JSONObject generalChoices;
    private JSONObject personalChoices;
    private AlertDialog progress;
    private JSONObject calibratedColumns;
    private final java.util.HashMap<String, Long> delivered = new java.util.HashMap<>();
    private boolean background;
    private Button turnMode;
    private Button finishTurn;
    private Button updatesButton;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ArrayList<Search> searches = new ArrayList<>();
    private final ArrayList<Search> queue = new ArrayList<>();
    private final NotificationManager notifications;
    private final Runnable tick = this::enqueueDue;
    private final Runnable timeout = () -> reviewFailure("La revisión tardó demasiado", false);
    private WebView worker;
    private Search current;
    private MonitorPageScan pageScan;
    private boolean matchedManualPage;
    private boolean submitted;
    private boolean foreground;
    private LinearLayout cards;
    private final ArrayList<String> physicianOptions = new ArrayList<>();
    private String suggestedName;
    private int suggestedInterval = MINUTES[0];

    SavedMonitors(MainActivity activity) {
        this.activity = activity;
        context = activity.getApplicationContext();
        preferences = activity.getPreferences(0);
        String salt = preferences.getString("identitySalt", null);
        if (salt == null) {
            salt = java.util.UUID.randomUUID().toString();
            preferences.edit().putString("identitySalt", salt).apply();
        }
        identitySalt = salt.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        notifications = context.getSystemService(NotificationManager.class);
        try {
            profiles = new JSONArray(preferences.getString("turnProfiles", "[]"));
        } catch (JSONException e) {
            profiles = new JSONArray();
        }
        try {
            calibratedColumns = new JSONObject(preferences.getString("exclusionColumns", "{}"));
        } catch (JSONException e) {
            calibratedColumns = new JSONObject();
        }
        try {
            updates = new JSONArray(preferences.getString("monitorUpdates", "[]"));
        } catch (JSONException e) {
            updates = new JSONArray();
        }
        healthAlerts = preferences.getBoolean("monitorHealthAlerts", false);
        notifications.createNotificationChannel(new NotificationChannel(HEALTH_CHANNEL,
            "Interrupciones de monitoreo", NotificationManager.IMPORTANCE_DEFAULT));
        notifications.createNotificationChannel(new NotificationChannel(CHANNEL,
            "Exámenes nuevos", NotificationManager.IMPORTANCE_DEFAULT));
        NotificationChannel silent = new NotificationChannel(SILENT_CHANNEL, "Exámenes nuevos · silencioso",
            NotificationManager.IMPORTANCE_LOW);
        silent.setSound(null, null);
        silent.enableVibration(false);
        notifications.createNotificationChannel(silent);
        NotificationChannel priority = new NotificationChannel(PRIORITY_CHANNEL, "Exámenes nuevos · prioridad alta",
            NotificationManager.IMPORTANCE_HIGH);
        priority.setSound(android.provider.Settings.System.DEFAULT_NOTIFICATION_URI,
            new android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION).build());
        priority.enableVibration(true);
        notifications.createNotificationChannel(priority);
        try {
            JSONArray stored = new JSONArray(preferences.getString("searches", "[]"));
            for (int i = 0; i < stored.length(); i++) {
                JSONObject item = stored.getJSONObject(i);
                Search search = new Search();
                search.id = item.optString("id", search.id);
                search.name = item.getString("name");
                search.enabled = item.optBoolean("enabled", true);
                search.fromTurn = item.optBoolean("fromTurn");
                search.stopAt = item.optLong("stopAt");
                search.failures = item.optInt("failures");
                search.interruptionSent = item.optBoolean("interruptionSent");
                search.lastOk = item.optLong("lastOk");
                JSONArray history = item.optJSONArray("history");
                if (history != null) search.history = history;
                search.general = item.getBoolean("general");
                search.alerts = item.getBoolean("alerts");
                search.filters = item.getJSONObject("filters");
                readExclusions(search, item);
                search.verified = item.optBoolean("verified");
                search.priority = validPriority(item.optInt("priority"));
                search.pages = item.optInt("pages");
                JSONArray historyKeys = item.optJSONArray("seen");
                if (historyKeys != null) search.seen = stringSet(historyKeys);
                search.minutes = validMinutes(item.optInt("minutes", 5));
                search.preferred = item.optBoolean("preferred");
                search.userAgent = item.optString("userAgent");
                if (!search.verified) search.status = "Vuelve a guardar desde la búsqueda manual";
                searches.add(search);
            }
        } catch (JSONException ignored) {
            // A malformed entry does not prevent opening the official page.
        }
    }

    void attach(MainActivity activity) {
        this.activity = activity;
    }

    void detach(MainActivity activity) {
        if (this.activity != activity) return;
        this.activity = null;
        cards = null;
        turnMode = null;
        finishTurn = null;
        updatesButton = null;
        if (progress != null) progress.dismiss();
        progress = null;
    }

    void resume() {
        foreground = true;
        enqueueDue();
    }

    void pause() {
        foreground = false;
        stopIfInactive();
    }

    void setBackground(boolean enabled) {
        background = enabled;
        if (enabled) {
            backgroundForTurn = searches.stream().anyMatch(search -> search.fromTurn && search.enabled);
            enqueueDue();
        } else {
            backgroundForTurn = false;
            stopIfInactive();
        }
        render();
    }

    private boolean active() {
        return foreground || background;
    }

    private void stopIfInactive() {
        if (active()) return;
        handler.removeCallbacks(tick);
        queue.clear();
        if (worker != null) {
            current.due = now();
            finish("Revisión en pausa");
        }
    }

    void endTurn() {
        for (Search search : searches) {
            if (!search.fromTurn) continue;
            search.enabled = false;
            queue.remove(search);
        }
        if (current != null && !current.enabled) finish("Turno finalizado");
        setBackground(false);
        persist();
        context.stopService(new Intent(context, TurnService.class));
    }

    private void requestBackground() {
        if (background) {
            endTurn();
            return;
        }
        if (Build.VERSION.SDK_INT >= 33
                && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            activity.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 203);
            return;
        }
        startBackground();
    }

    void startBackground() {
        if (activity == null || searches.stream().noneMatch(this::canReview)) {
            toast("Guarda y valida una búsqueda antes de iniciar el turno");
            return;
        }
        if (!notifications.areNotificationsEnabled()) {
            toast("Activa las notificaciones para ver el turno y poder finalizarlo");
            return;
        }
        TurnService.running = this;
        try {
            activity.startForegroundService(new Intent(activity, TurnService.class));
        } catch (RuntimeException e) {
            TurnService.running = null;
            toast("Android no pudo iniciar el monitoreo en segundo plano");
        }
    }

    void capture(WebView visible) {
        String url = visible.getUrl();
        if (!isList(url)) {
            toast("Abre primero uno de los dos listados de Synapse");
            return;
        }
        String userAgent = visible.getSettings().getUserAgentString();
        visible.evaluateJavascript(CAPTURE, raw -> {
            try {
                JSONObject reference = new JSONObject(decode(raw));
                if (reference.optBoolean("patientFilter")) {
                    toast("Quita los filtros de identificación del paciente antes de guardar");
                    return;
                }
                JSONObject filters = reference.getJSONObject("filters");
                JSONObject list = reference.getJSONObject("list");
                reportList("Manual", list);
                if (!readable(list)) {
                    toast("El listado manual no se pudo leer. Revisa Diagnóstico.");
                    return;
                }
                Set<String> manual = ids(list);
                int manualPage = reference.getJSONObject("pager").getInt("page");
                boolean general = general(url);
                EditText name = new EditText(activity);
                name.setSingleLine(true);
                name.setHint("Nombre de la búsqueda");
                name.setText(suggestedName == null
                    ? general ? "Exámenes Generales" : "Mis exámenes por dictar" : suggestedName);
                int interval = suggestedInterval;
                new AlertDialog.Builder(activity).setTitle("Guardar búsqueda")
                    .setMessage("Referencia manual: " + manual.size() + " exámenes. Usa el mismo nombre para actualizar un monitor existente.")
                    .setView(name).setNegativeButton("Cancelar", null)
                    .setPositiveButton("Guardar", (dialog, which) -> {
                        Search search = new Search();
                        search.name = name.getText().toString().trim();
                        if (search.name.isEmpty()) search.name = general ? "Exámenes Generales" : "Mis exámenes por dictar";
                        search.general = general;
                        search.filters = filters;
                        search.minutes = interval;
                        clearTemplateSuggestion();
                        search.manual = manual;
                        search.manualCount = manual.size();
                        search.manualPage = manualPage;
                        search.userAgent = userAgent;
                        for (Search saved : new ArrayList<>(searches)) {
                            if (saved.general == general && saved.name.equalsIgnoreCase(search.name)) {
                                search.id = saved.id;
                                search.fromTurn = saved.fromTurn;
                                search.stopAt = saved.stopAt;
                                search.alerts = saved.alerts;
                                search.excludedProcedures = saved.excludedProcedures;
                                search.excludedPhysicians = saved.excludedPhysicians;
                                search.minutes = saved.minutes;
                                search.priority = saved.priority;
                                search.preferred = saved.preferred;
                                searches.remove(saved);
                                queue.remove(saved);
                                if (current == saved) finish("Búsqueda reemplazada");
                                break;
                            }
                        }
                        searches.add(search);
                        persist();
                        requestReview(search);
                        activity.showPortal(false);
                        render();
                    }).show();
            } catch (JSONException e) {
                toast("Abre el listado con tus filtros antes de guardarlo");
            }
        });
    }

    LinearLayout createPanel() {
        LinearLayout panel = new LinearLayout(activity);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(20), dp(15), dp(20), dp(10));
        TextView heading = new TextView(activity);
        heading.setText("Búsquedas guardadas");
        heading.setTextColor(MainActivity.INK);
        heading.setTextSize(26);
        heading.setTypeface(null, android.graphics.Typeface.BOLD);
        panel.addView(heading);
        TextView hint = new TextView(activity);
        hint.setText("Revisiones individuales mientras la app está abierta.");
        hint.setTextColor(0xFF555555);
        hint.setPadding(0, dp(5), 0, dp(10));
        panel.addView(hint);
        LinearLayout actions = new LinearLayout(activity);
        panel.addView(actions);
        Button configure = activity.action("Perfiles de turno", true);
        actions.addView(configure, new LinearLayout.LayoutParams(0, dp(48), 1));
        configure.setOnClickListener(v -> showProfiles());
        Button refresh = activity.action("Revisar ahora", false);
        LinearLayout.LayoutParams refreshParams = new LinearLayout.LayoutParams(0, dp(48), 1);
        refreshParams.setMarginStart(dp(8));
        actions.addView(refresh, refreshParams);
        refresh.setOnClickListener(v -> {
            if (searches.isEmpty()) toast("Guarda una búsqueda para empezar");
            else for (Search search : searches) requestReview(search);
        });
        LinearLayout turnActions = new LinearLayout(activity);
        turnActions.setPadding(0, dp(8), 0, 0);
        panel.addView(turnActions);
        turnMode = activity.action("Monitorear con pantalla apagada", false);
        turnActions.addView(turnMode, new LinearLayout.LayoutParams(0, dp(48), 1));
        turnMode.setOnClickListener(v -> requestBackground());
        finishTurn = activity.action("Finalizar turno", false);
        LinearLayout.LayoutParams finishParams = new LinearLayout.LayoutParams(0, dp(48), 1);
        finishParams.setMarginStart(dp(8));
        turnActions.addView(finishTurn, finishParams);
        finishTurn.setOnClickListener(v -> endTurn());
        updatesButton = activity.action("Novedades", false);
        LinearLayout.LayoutParams updatesParams = new LinearLayout.LayoutParams(-1, dp(48));
        updatesParams.topMargin = dp(8);
        panel.addView(updatesButton, updatesParams);
        updatesButton.setOnClickListener(v -> showUpdates());
        ScrollView scroll = new ScrollView(activity);
        cards = new LinearLayout(activity);
        cards.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(cards);
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        render();
        return panel;
    }

    private void render() {
        if (cards == null) return;
        cards.removeAllViews();
        updateBadge();
        turnMode.setVisibility(background ? android.view.View.GONE : android.view.View.VISIBLE);
        boolean shiftActive = searches.stream().anyMatch(search -> search.fromTurn && search.enabled);
        finishTurn.setVisibility(background || shiftActive ? android.view.View.VISIBLE : android.view.View.GONE);
        if (searches.isEmpty()) {
            TextView empty = new TextView(activity);
            empty.setPadding(0, dp(20), 0, 0);
            empty.setText("Aplica filtros en Synapse y toca Guardar búsqueda.");
            cards.addView(empty);
        }
        ArrayList<Search> ordered = new ArrayList<>(searches);
        ordered.sort((first, second) -> Boolean.compare(second.preferred, first.preferred));
        for (Search search : ordered) {
            LinearLayout card = new LinearLayout(activity);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setPadding(dp(18), dp(16), dp(18), dp(10));
            GradientDrawable surface = new GradientDrawable();
            surface.setColor(Color.WHITE);
            surface.setStroke(dp(1), 0xFFDCDCDC);
            surface.setCornerRadius(dp(16));
            card.setBackground(surface);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
            params.topMargin = dp(12);
            cards.addView(card, params);
            TextView context = new TextView(activity);
            context.setText((search.general ? "EXÁMENES GENERALES" : "MIS EXÁMENES POR DICTAR")
                + (search.preferred ? "  ·  PREDETERMINADA" : ""));
            context.setTextSize(11);
            context.setLetterSpacing(0.09f);
            context.setTextColor(MainActivity.ACCENT);
            card.addView(context);
            TextView name = new TextView(activity);
            name.setTextColor(MainActivity.INK);
            name.setTextSize(20);
            name.setText(search.name);
            name.setTypeface(null, android.graphics.Typeface.BOLD);
            card.addView(name);
            TextView detail = new TextView(activity);
            String from = search.filters.optString(PREFIX + "txDate");
            String hour = search.filters.optString(PREFIX + "txtTimeStart");
            String state = !search.enabled ? "En pausa" : search.status;
            String timing = (search.lastOk == 0 ? "" : "\nÚltima revisión correcta " + wallTime(search.lastOk))
                + (canReview(search) && search.due > 0 ? "\nPróxima revisión "
                    + wallTime(System.currentTimeMillis() + Math.max(0, search.due - now())) : "");
            if (search.enabled && search.stopAt > 0) timing += "\nFin de turno " + dateTime(search.stopAt);
            if (search.pages > 0) timing += "\nPáginas verificadas en la última revisión correcta: " + search.pages;
            if (search.alerts) timing += "\nPrioridad: " + PRIORITIES[search.priority];
            int exclusions = search.excludedProcedures.length() + search.excludedPhysicians.length();
            if (exclusions > 0) timing += "\nExclusiones guardadas: " + exclusions;
            detail.setText(state + timing + "\n" + (from.isEmpty() ? "Sin fecha inicial" :
                "Desde " + from + (hour.isEmpty() ? "" : "  ·  " + hour))
                + (search.unread == 0 ? "" : "\nNuevos desde el inicio: " + search.unread));
            detail.setTextColor(0xFF505050);
            detail.setPadding(0, dp(5), 0, dp(10));
            card.addView(detail);
            Switch alerts = new Switch(activity);
            alerts.setText("Notificaciones");
            alerts.setChecked(search.alerts);
            card.addView(alerts);
            alerts.setOnCheckedChangeListener((button, checked) -> {
                search.alerts = checked;
                persist();
                if (checked && Build.VERSION.SDK_INT >= 33
                    && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    activity.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 201);
                }
            });
            LinearLayout actions = new LinearLayout(activity);
            actions.setPadding(0, dp(9), 0, dp(4));
            card.addView(actions);
            Button interval = activity.action("Cada " + intervalLabel(search.minutes), false);
            actions.addView(interval, new LinearLayout.LayoutParams(0, dp(48), 1));
            interval.setOnClickListener(v -> chooseInterval(search));
            Button menu = activity.action("Opciones", false);
            LinearLayout.LayoutParams menuParams = new LinearLayout.LayoutParams(dp(88), dp(48));
            menuParams.setMarginStart(dp(8));
            actions.addView(menu, menuParams);
            menu.setOnClickListener(v -> showSearchMenu(search));
        }
    }

    private void chooseInterval(Search search) {
        String[] labels = INTERVAL_LABELS;
        int selected = java.util.Arrays.binarySearch(MINUTES, search.minutes);
        new AlertDialog.Builder(activity).setTitle("Intervalo de revisión")
            .setSingleChoiceItems(labels, selected, (dialog, choice) -> {
                search.minutes = MINUTES[choice];
                search.due = now() + search.minutes * 60_000L;
                persist();
                schedule();
                render();
                dialog.dismiss();
            }).setNegativeButton("Cerrar", null).show();
    }

    private void showSearchMenu(Search search) {
        new AlertDialog.Builder(activity).setTitle(search.name).setItems(new String[]{
            "Usar como plantilla", search.preferred ? "Quitar como predeterminada" : "Usar como predeterminada",
            "Revisar esta búsqueda", "Historial", search.enabled ? "Pausar" : "Reactivar",
            "Cambiar nombre", "Exclusiones", "Editar filtros", "Prioridad de avisos", "Quitar monitor"}, (dialog, choice) -> {
                switch (choice) {
                    case 0: chooseDates(search); break;
                    case 1:
                        boolean preferred = !search.preferred;
                        for (Search item : searches) item.preferred = item == search && preferred;
                        persist();
                        render();
                        toast(preferred ? "Plantilla predeterminada guardada" : "Plantilla predeterminada quitada");
                        break;
                    case 2: requestReview(search); break;
                    case 3: showHistory(search); break;
                    case 4:
                        search.enabled = !search.enabled;
                        if (search.enabled) {
                            if (search.stopAt > 0 && search.stopAt <= System.currentTimeMillis()) search.stopAt = 0;
                            search.due = now();
                            enqueueDue();
                        } else {
                            queue.remove(search);
                            if (current == search) finish("En pausa");
                        }
                        persist();
                        schedule();
                        render();
                        break;
                    case 5: renameSearch(search); break;
                    case 6: editExclusions(search); break;
                    case 7: editFilters(search); break;
                    case 8: choosePriority(search); break;
                    case 9: confirmDelete(search); break;
                }
            }).show();
    }

    private static int validPriority(int priority) {
        return priority >= 0 && priority < PRIORITIES.length ? priority : 0;
    }

    private void choosePriority(Search search) {
        new AlertDialog.Builder(activity).setTitle("Prioridad de avisos")
            .setSingleChoiceItems(PRIORITIES, search.priority, (dialog, which) -> {
                search.priority = which;
                persist();
                render();
                dialog.dismiss();
            }).setNegativeButton("Cerrar", null).show();
    }

    void refreshFilterOptions(WebView view, String url) {
        if (isList(url)) refreshFilterOptions(view, general(url));
    }

    private void refreshFilterOptions(WebView view, boolean general) {
        view.evaluateJavascript(EDITOR_OPTIONS, raw -> {
            try {
                JSONObject choices = new JSONObject(decode(raw));
                if (general) generalChoices = choices;
                else personalChoices = choices;
            } catch (JSONException ignored) {
                // Sign-in and other pages have no list filters.
            }
        });
    }

    private void editFilters(Search search) {
        JSONObject choices = search.general ? generalChoices : personalChoices;
        if (choices == null) {
            new AlertDialog.Builder(activity).setTitle("Cargar los filtros de Synapse")
                .setMessage("Abre el listado oficial para cargar sus modalidades, tipos de paciente y radiólogos.")
                .setNegativeButton("Cancelar", null).setPositiveButton("Abrir listado", (dialog, which) -> {
                    activity.showPortal(true);
                    activity.openSynapseList(search.general);
                }).show();
            return;
        }
        try {
            new MonitorFilterEditor(activity, search.filters, choices, search.excludedPhysicians,
                (filters, procedures, physicians) -> previewFilters(search, filters, procedures, physicians))
                .show(search.name, search.excludedProcedures);
        } catch (JSONException e) {
            toast("No se pudieron abrir los filtros guardados");
        }
    }

    private void previewFilters(Search source, JSONObject filters, JSONArray procedures, JSONArray physicians) {
        Search preview = new Search();
        preview.previewOf = source;
        preview.name = source.name;
        preview.general = source.general;
        preview.userAgent = source.userAgent;
        preview.filters = filters;
        preview.excludedProcedures = procedures;
        preview.excludedPhysicians = physicians;
        progress = new AlertDialog.Builder(activity).setTitle("Probando búsqueda")
            .setMessage("Consultando el listado oficial de Synapse…").setCancelable(false)
            .setNegativeButton("Cancelar", (dialog, which) -> {
                queue.remove(preview);
                if (current == preview) finish("Vista previa cancelada");
                progress = null;
            }).show();
        queue.add(0, preview);
        next();
    }

    private void finishPreview(Search preview) {
        if (progress != null) progress.dismiss();
        progress = null;
        if (!foreground || activity == null || preview.status.endsWith("cancelada")) return;
        Search source = preview.previewOf;
        if (!searches.contains(source)) return;
        if (preview.previewIds == null) {
            new AlertDialog.Builder(activity).setTitle("No se pudo verificar la búsqueda")
                .setMessage(preview.status).setNegativeButton("Cerrar", null)
                .setPositiveButton("Volver a editar", (dialog, which) -> reopenDraft(preview)).show();
            return;
        }
        new AlertDialog.Builder(activity).setTitle("Vista previa")
            .setMessage("Incluidos: " + preview.previewIncluded + "\nExcluidos: " + preview.previewExcluded
                + "\nPáginas verificadas: " + preview.pages
                + "\n\nAl guardar, este resultado será la nueva referencia para los avisos.")
            .setNegativeButton("Cancelar", null).setPositiveButton("Guardar filtros", (dialog, which) -> {
                if (current == source) finish("Filtros actualizados");
                source.filters = preview.filters;
                source.excludedProcedures = preview.excludedProcedures;
                source.excludedPhysicians = preview.excludedPhysicians;
                source.manual = null;
                source.verified = true;
                source.seen = new java.util.LinkedHashSet<>(preview.previewIds);
                source.pages = preview.pages;
                source.lastOk = System.currentTimeMillis();
                source.failures = 0;
                source.interruptionSent = false;
                source.status = "Filtros verificados · " + preview.previewIncluded + " en el monitor";
                source.due = now() + source.minutes * 60_000L;
                queue.remove(source);
                addHistory(source, "Filtros guardados desde la vista previa");
                persist();
                render();
                schedule();
            }).show();
    }

    private void reopenDraft(Search draft) {
        JSONObject choices = draft.general ? generalChoices : personalChoices;
        if (choices == null) return;
        try {
            new MonitorFilterEditor(activity, draft.filters, choices, draft.excludedPhysicians,
                (filters, procedures, physicians) -> previewFilters(draft.previewOf, filters, procedures, physicians))
                .show(draft.name, draft.excludedProcedures);
        } catch (JSONException e) {
            toast("No se pudo abrir el borrador");
        }
    }

    private void editExclusions(Search search) {
        LinearLayout fields = new LinearLayout(activity);
        fields.setOrientation(LinearLayout.VERTICAL);
        fields.setPadding(dp(24), 0, dp(24), 0);
        EditText procedures = exclusionField(fields, "Procedimiento médico", search.excludedProcedures);
        Set<String> physicians = new java.util.LinkedHashSet<>();
        for (int i = 0; i < search.excludedPhysicians.length(); i++) {
            physicians.add(search.excludedPhysicians.optString(i));
        }
        Button physicianPicker = activity.action(physicianPickerLabel(physicians), false);
        fields.addView(physicianPicker, new LinearLayout.LayoutParams(-1, dp(48)));
        physicianPicker.setOnClickListener(v -> chooseExcludedPhysicians(physicians, physicianPicker));
        new AlertDialog.Builder(activity).setTitle("Exclusiones · " + search.name)
            .setMessage("Escribe un procedimiento por línea o elige radiólogos de Synapse. Las exclusiones se aplican a esta búsqueda.")
            .setView(fields).setNegativeButton("Cancelar", null)
            .setPositiveButton("Guardar", (dialog, which) -> {
                search.excludedProcedures = exclusionTerms(procedures);
                search.excludedPhysicians = new JSONArray(physicians);
                if (current == search) finish("Exclusiones actualizadas");
                search.due = now();
                persist();
                enqueueDue();
                render();
            }).show();
    }

    void refreshPhysicians(WebView view) {
        view.evaluateJavascript(PHYSICIAN_OPTIONS, raw -> {
            try {
                JSONArray names = new JSONArray(decode(raw));
                if (names.length() == 0) return;
                physicianOptions.clear();
                for (int i = 0; i < names.length(); i++) physicianOptions.add(names.getString(i));
            } catch (JSONException ignored) {
                // This Synapse page has no physician selector.
            }
        });
    }

    private String physicianPickerLabel(Set<String> selected) {
        return selected.isEmpty() ? "Elegir radiólogos" : "Radiólogos excluidos · " + selected.size();
    }

    private void chooseExcludedPhysicians(Set<String> selected, Button button) {
        if (physicianOptions.isEmpty()) {
            toast("Abre Exámenes Generales en Synapse para cargar el listado de radiólogos");
            return;
        }
        ArrayList<String> choices = new ArrayList<>(physicianOptions);
        for (String existing : selected) if (!choices.contains(existing)) choices.add(existing);
        choices.sort(String.CASE_INSENSITIVE_ORDER);
        boolean[] checked = new boolean[choices.size()];
        for (int i = 0; i < checked.length; i++) checked[i] = selected.contains(choices.get(i));
        new AlertDialog.Builder(activity).setTitle("Excluir radiólogos")
            .setMultiChoiceItems(choices.toArray(new String[0]), checked, (dialog, index, checkedNow) ->
                checked[index] = checkedNow)
            .setNegativeButton("Cancelar", null).setPositiveButton("Listo", (dialog, which) -> {
                selected.clear();
                for (int i = 0; i < checked.length; i++) if (checked[i]) selected.add(choices.get(i));
                button.setText(physicianPickerLabel(selected));
            }).show();
    }

    private EditText exclusionField(LinearLayout fields, String label, JSONArray entries) {
        TextView title = new TextView(activity);
        title.setText(label);
        title.setTextColor(MainActivity.INK);
        fields.addView(title);
        EditText input = new EditText(activity);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setMinLines(2);
        input.setMaxLines(4);
        input.setHint("Una entrada por línea");
        ArrayList<String> lines = new ArrayList<>();
        for (int i = 0; i < entries.length(); i++) lines.add(entries.optString(i));
        input.setText(String.join("\n", lines));
        fields.addView(input);
        return input;
    }

    private static JSONArray exclusionTerms(EditText input) {
        Set<String> terms = new java.util.LinkedHashSet<>();
        for (String line : input.getText().toString().split("\\R")) {
            String term = line.trim();
            if (!term.isEmpty()) terms.add(term);
        }
        return new JSONArray(terms);
    }

    private static void readExclusions(Search search, JSONObject item) {
        JSONArray procedures = item.optJSONArray("excludedProcedures");
        JSONArray physicians = item.optJSONArray("excludedPhysicians");
        if (procedures != null) search.excludedProcedures = procedures;
        if (physicians != null) search.excludedPhysicians = physicians;
    }

    private void renameSearch(Search search) {
        EditText name = new EditText(activity);
        name.setSingleLine(true);
        name.setHint("Nombre de la búsqueda");
        name.setText(search.name);
        name.selectAll();
        LinearLayout field = new LinearLayout(activity);
        field.setPadding(dp(24), 0, dp(24), 0);
        field.addView(name, new LinearLayout.LayoutParams(-1, -2));
        AlertDialog dialog = new AlertDialog.Builder(activity).setTitle("Cambiar nombre")
            .setView(field).setNegativeButton("Cancelar", null)
            .setPositiveButton("Guardar", null).create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String updated = name.getText().toString().trim();
            if (updated.isEmpty()) {
                name.setError("Escribe un nombre");
                return;
            }
            boolean duplicate = searches.stream().anyMatch(other -> other != search
                && other.general == search.general && other.name.equalsIgnoreCase(updated));
            if (duplicate) {
                name.setError("Ya hay una búsqueda con ese nombre en este listado");
                return;
            }
            search.name = updated;
            persist();
            render();
            dialog.dismiss();
        }));
        name.requestFocus();
        dialog.show();
    }

    private void confirmDelete(Search search) {
        new AlertDialog.Builder(activity).setTitle("Quitar búsqueda")
            .setMessage(search.name).setNegativeButton("Cancelar", null)
            .setPositiveButton("Quitar", (dialog, which) -> {
                searches.remove(search);
                queue.remove(search);
                if (current == search) finish("Búsqueda eliminada");
                persist();
                render();
                schedule();
            }).show();
    }

    private static final String[] DATE_MODES = {
        "Desde el inicio del turno", "Desde el día siguiente a la misma hora",
        "Cualquier fecha", "Conservar las fechas guardadas"
    };

    private void showProfiles() {
        String[] actions = new String[profiles.length() + 2];
        actions[0] = "Crear perfil de turno";
        actions[1] = "Reutilizar una búsqueda";
        for (int i = 0; i < profiles.length(); i++) actions[i + 2] = profiles.optJSONObject(i).optString("name");
        new AlertDialog.Builder(activity).setTitle("Perfiles de turno").setItems(actions, (dialog, choice) -> {
            if (choice == 0) chooseProfileMembers();
            else if (choice == 1) chooseTemplate();
            else showProfileOptions(choice - 2);
        }).setNegativeButton("Cerrar", null).show();
    }

    private void chooseProfileMembers() {
        ArrayList<Search> options = new ArrayList<>();
        for (Search search : searches) {
            if (search.verified && !search.fromTurn) options.add(search);
        }
        if (options.isEmpty()) {
            toast("Guarda y valida las búsquedas base en Synapse primero");
            return;
        }
        String[] names = new String[options.size()];
        boolean[] selected = new boolean[options.size()];
        for (int i = 0; i < names.length; i++) names[i] = options.get(i).name;
        new AlertDialog.Builder(activity).setTitle("Búsquedas del perfil")
            .setMultiChoiceItems(names, selected, (dialog, which, checked) -> selected[which] = checked)
            .setNegativeButton("Cancelar", null).setPositiveButton("Siguiente", (dialog, which) -> {
                ArrayList<Search> chosen = new ArrayList<>();
                for (int i = 0; i < selected.length; i++) if (selected[i]) chosen.add(options.get(i));
                if (chosen.isEmpty()) toast("Selecciona al menos una búsqueda");
                else configureMember(chosen, new JSONArray(), 0);
            }).show();
    }

    private void configureMember(ArrayList<Search> chosen, JSONArray members, int index) {
        if (index == chosen.size()) {
            EditText name = new EditText(activity);
            name.setSingleLine(true);
            name.setHint("Nombre del perfil");
            new AlertDialog.Builder(activity).setTitle("Guardar perfil").setView(name)
                .setNegativeButton("Cancelar", null).setPositiveButton("Guardar", (dialog, which) -> {
                    String title = name.getText().toString().trim();
                    if (title.isEmpty()) title = "Turno " + (profiles.length() + 1);
                    try {
                        profiles.put(new JSONObject().put("name", title).put("members", members));
                        saveProfiles();
                        toast("Perfil guardado");
                    } catch (JSONException e) {
                        toast("No se pudo guardar el perfil");
                    }
                }).show();
            return;
        }

        Search search = chosen.get(index);
        boolean[] selected = {true, false, false, false};
        new AlertDialog.Builder(activity).setTitle("Fechas · " + search.name)
            .setMultiChoiceItems(DATE_MODES, selected, (dialog, mode, checked) -> selected[mode] = checked)
            .setNegativeButton("Cancelar", null).setPositiveButton("Continuar", (dialog, which) -> {
                try {
                    for (int mode = 0; mode < selected.length; mode++) {
                        if (!selected[mode]) continue;
                        members.put(profileMember(search, mode));
                    }
                    if (index + 1 == chosen.size() && members.length() == 0) {
                        toast("Selecciona al menos un rango para el perfil");
                        return;
                    }
                    configureMember(chosen, members, index + 1);
                } catch (JSONException e) {
                    toast("No se pudo guardar la configuración del monitor");
                }
            }).show();
    }

    private void showProfileOptions(int index) {
        JSONObject profile = profiles.optJSONObject(index);
        new AlertDialog.Builder(activity).setTitle(profile.optString("name"))
            .setItems(new String[]{"Iniciar con fecha de turno", "Editar perfil", "Duplicar perfil", "Quitar perfil"}, (dialog, choice) -> {
                if (choice == 0) {
                    java.time.LocalDate today = java.time.LocalDate.now();
                    new android.app.DatePickerDialog(activity, (picker, year, month, day) -> {
                        java.time.LocalDate date = java.time.LocalDate.of(year, month + 1, day);
                        new android.app.TimePickerDialog(activity, (clock, hour, minute) ->
                            chooseTurnEnd(profile, date, java.time.LocalTime.of(hour, minute)), 8, 0, true).show();
                    }, today.getYear(), today.getMonthValue() - 1, today.getDayOfMonth()).show();
                } else {
                    if (choice == 1 || choice == 2) {
                        editProfile(index, choice == 2);
                        return;
                    }
                    new AlertDialog.Builder(activity).setTitle("Quitar perfil")
                        .setMessage(profile.optString("name")).setNegativeButton("Cancelar", null)
                        .setPositiveButton("Quitar", (confirm, which) -> {
                            profiles.remove(index);
                            saveProfiles();
                        }).show();
                }
            }).setNegativeButton("Cerrar", null).show();
    }

    private void editProfile(int index, boolean duplicate) {
        try {
            JSONObject draft = new JSONObject(profiles.getJSONObject(index).toString());
            if (duplicate) draft.put("name", draft.getString("name") + " · copia");
            showProfileEditor(draft, duplicate ? -1 : index);
        } catch (JSONException e) {
            toast("No se pudo abrir el perfil");
        }
    }

    private void showProfileEditor(JSONObject draft, int index) {
        JSONArray items = draft.optJSONArray("members");
        String[] options = new String[items.length() + 2];
        options[0] = "Cambiar nombre";
        options[1] = "Agregar búsqueda";
        for (int i = 0; i < items.length(); i++) {
            JSONObject member = items.optJSONObject(i);
            options[i + 2] = member.optString("name") + "\n" + DATE_MODES[member.optInt("mode", 3)];
        }
        new AlertDialog.Builder(activity).setTitle(draft.optString("name"))
            .setItems(options, (dialog, choice) -> {
                if (choice == 0) renameProfile(draft, index);
                else if (choice == 1) addProfileMember(draft, index);
                else editProfileMember(draft, index, choice - 2);
            }).setNegativeButton("Cancelar", null).setPositiveButton("Guardar perfil", (dialog, which) -> {
                if (items.length() == 0) {
                    toast("Agrega al menos una búsqueda");
                    showProfileEditor(draft, index);
                    return;
                }
                try {
                    if (index < 0) profiles.put(draft);
                    else profiles.put(index, draft);
                    saveProfiles();
                    toast("Perfil guardado");
                } catch (JSONException e) {
                    toast("No se pudo guardar el perfil");
                }
            }).show();
    }

    private void renameProfile(JSONObject draft, int index) {
        EditText name = new EditText(activity);
        name.setSingleLine();
        name.setText(draft.optString("name"));
        name.selectAll();
        new AlertDialog.Builder(activity).setTitle("Nombre del perfil").setView(name)
            .setNegativeButton("Volver", (dialog, which) -> showProfileEditor(draft, index))
            .setPositiveButton("Aplicar", (dialog, which) -> {
                try {
                    String title = name.getText().toString().trim();
                    if (!title.isEmpty()) draft.put("name", title);
                } catch (JSONException e) {
                    toast("No se pudo cambiar el nombre");
                }
                showProfileEditor(draft, index);
            }).show();
    }

    private void addProfileMember(JSONObject draft, int index) {
        ArrayList<Search> options = new ArrayList<>();
        for (Search search : searches) if (search.verified && !search.fromTurn) options.add(search);
        if (options.isEmpty()) {
            toast("Guarda una búsqueda validada para añadirla");
            showProfileEditor(draft, index);
            return;
        }
        String[] labels = new String[options.size()];
        for (int i = 0; i < labels.length; i++) labels[i] = options.get(i).name;
        new AlertDialog.Builder(activity).setTitle("Agregar búsqueda")
            .setItems(labels, (dialog, which) -> chooseProfileMemberDates(draft, index, options.get(which)))
            .setNegativeButton("Volver", (dialog, which) -> showProfileEditor(draft, index)).show();
    }

    private void chooseProfileMemberDates(JSONObject draft, int index, Search search) {
        new AlertDialog.Builder(activity).setTitle("Fechas · " + search.name)
            .setItems(DATE_MODES, (dialog, mode) -> {
                try {
                    draft.getJSONArray("members").put(profileMember(search, mode));
                } catch (JSONException e) {
                    toast("No se pudo agregar la búsqueda");
                }
                showProfileEditor(draft, index);
            }).setNegativeButton("Volver", (dialog, which) -> showProfileEditor(draft, index)).show();
    }

    private void editProfileMember(JSONObject draft, int index, int memberIndex) {
        JSONArray members = draft.optJSONArray("members");
        JSONObject member = members.optJSONObject(memberIndex);
        new AlertDialog.Builder(activity).setTitle(member.optString("name"))
            .setItems(new String[]{"Cambiar fechas", "Quitar del perfil"}, (dialog, which) -> {
                if (which == 1) {
                    members.remove(memberIndex);
                    showProfileEditor(draft, index);
                    return;
                }
                new AlertDialog.Builder(activity).setTitle("Fechas")
                    .setSingleChoiceItems(DATE_MODES, member.optInt("mode"), (picker, mode) -> {
                        try {
                            member.put("mode", mode);
                        } catch (JSONException e) {
                            toast("No se pudo cambiar el rango");
                        }
                        picker.dismiss();
                        showProfileEditor(draft, index);
                    }).setNegativeButton("Volver", (picker, mode) -> showProfileEditor(draft, index)).show();
            }).setNegativeButton("Volver", (dialog, which) -> showProfileEditor(draft, index)).show();
    }

    private JSONObject profileMember(Search search, int mode) throws JSONException {
        return new JSONObject().put("name", search.name).put("general", search.general)
            .put("alerts", search.alerts).put("minutes", search.minutes).put("mode", mode).put("priority", search.priority)
            .put("excludedProcedures", search.excludedProcedures).put("excludedPhysicians", search.excludedPhysicians)
            .put("userAgent", search.userAgent).put("filters", new JSONObject(search.filters.toString()));
    }

    private void chooseTurnEnd(JSONObject profile, java.time.LocalDate start, java.time.LocalTime time) {
        java.time.LocalDate tomorrow = start.plusDays(1);
        new AlertDialog.Builder(activity).setTitle("Fin del turno")
            .setItems(new String[]{"Al día siguiente a las " + TIME.format(time), "Elegir fecha y hora", "Finalizar manualmente"},
                (dialog, choice) -> {
                    if (choice == 0) confirmTurnEnd(profile, start, time, tomorrow, time);
                    else if (choice == 2) startProfile(profile, start, time, 0);
                    else new android.app.DatePickerDialog(activity, (picker, year, month, day) -> {
                        java.time.LocalDate end = java.time.LocalDate.of(year, month + 1, day);
                        new android.app.TimePickerDialog(activity, (clock, hour, minute) ->
                            confirmTurnEnd(profile, start, time, end, java.time.LocalTime.of(hour, minute)),
                            time.getHour(), time.getMinute(), true).show();
                    }, tomorrow.getYear(), tomorrow.getMonthValue() - 1, tomorrow.getDayOfMonth()).show();
                }).setNegativeButton("Cancelar", null).show();
    }

    private void confirmTurnEnd(JSONObject profile, java.time.LocalDate start, java.time.LocalTime time,
            java.time.LocalDate end, java.time.LocalTime endTime) {
        java.time.ZoneId zone = java.time.ZoneId.systemDefault();
        long deadline = end.atTime(endTime).atZone(zone).toInstant().toEpochMilli();
        long begins = start.atTime(time).atZone(zone).toInstant().toEpochMilli();
        if (deadline <= Math.max(begins, System.currentTimeMillis())) {
            toast("El fin debe ser posterior al inicio y a la hora actual");
            chooseTurnEnd(profile, start, time);
            return;
        }
        startProfile(profile, start, time, deadline);
    }

    private void startProfile(JSONObject profile, java.time.LocalDate start, java.time.LocalTime time, long stopAt) {
        try {
            ArrayList<Search> shift = new ArrayList<>();
            JSONArray items = profile.getJSONArray("members");
            for (int i = 0; i < items.length(); i++) {
                JSONObject item = items.getJSONObject(i);
                Search search = new Search();
                search.name = item.getString("name");
                search.general = item.getBoolean("general");
                search.alerts = item.getBoolean("alerts");
                search.minutes = validMinutes(item.getInt("minutes"));
                search.priority = validPriority(item.optInt("priority"));
                search.userAgent = item.optString("userAgent");
                search.filters = new JSONObject(item.getJSONObject("filters").toString());
                readExclusions(search, item);
                int mode = item.getInt("mode");
                String range = mode == 2 ? "sin fecha" : mode == 3 ? "fechas guardadas" : DATE.format(start.plusDays(mode));
                search.name += " · " + range;
                search.status = "Preparando referencia del turno";
                if (mode != 3) {
                    search.filters.put(PREFIX + "txDate", mode == 2 ? "" : DATE.format(start.plusDays(mode)))
                        .put(PREFIX + "txtTimeStart", mode == 2 ? "" : TIME.format(time))
                        .put(PREFIX + "txEndDate", "").put(PREFIX + "txtTimeEnd", "");
                }
                search.verified = true;
                search.fromTurn = true;
                search.stopAt = stopAt;
                shift.add(search);
            }
            searches.addAll(shift);
            persist();
            render();
            enqueueDue();
            new AlertDialog.Builder(activity).setTitle("Turno iniciado")
                .setMessage("Se prepararon " + shift.size() + " monitores. La primera revisión toma una referencia para los avisos.")
                .setNegativeButton("Solo con la app abierta", null)
                .setPositiveButton("También con pantalla apagada", (dialog, which) -> {
                    if (!background) requestBackground();
                }).show();
        } catch (JSONException e) {
            toast("No se pudo preparar el perfil de turno");
        }
    }

    private void saveProfiles() {
        preferences.edit().putString("turnProfiles", profiles.toString()).apply();
    }

    private void chooseTemplate() {
        if (searches.isEmpty()) {
            activity.showPortal(true);
            toast("Aplica tus filtros y guarda la primera búsqueda");
            return;
        }
        ArrayList<Search> options = new ArrayList<>(searches);
        options.sort((first, second) -> Boolean.compare(second.preferred, first.preferred));
        String[] labels = new String[options.size()];
        for (int i = 0; i < labels.length; i++) {
            Search search = options.get(i);
            labels[i] = search.name + (search.preferred ? " · Predeterminada" : "");
        }
        new AlertDialog.Builder(activity).setTitle("Preparar turno")
            .setItems(labels, (dialog, which) -> chooseDates(options.get(which)))
            .setNegativeButton("Cerrar", null).show();
    }

    private void chooseDates(Search search) {
        new AlertDialog.Builder(activity).setTitle(search.name).setItems(new String[]{
            "Desde una fecha y hora", "Cualquier fecha", "Conservar fechas de la plantilla"}, (dialog, choice) -> {
                if (choice == 0) {
                    java.time.LocalDate initial = java.time.LocalDate.now();
                    new android.app.DatePickerDialog(activity, (view, year, month, day) -> {
                        java.time.LocalDate date = java.time.LocalDate.of(year, month + 1, day);
                        new android.app.TimePickerDialog(activity, (picker, hour, minute) ->
                            openTemplate(search, DATE.format(date), TIME.format(java.time.LocalTime.of(hour, minute))),
                            8, 0, true).show();
                    }, initial.getYear(), initial.getMonthValue() - 1, initial.getDayOfMonth()).show();
                } else {
                    openTemplate(search, choice == 1 ? "" : null, "");
                }
            }).setNegativeButton("Cancelar", null).show();
    }

    private void openTemplate(Search search, String date, String time) {
        try {
            JSONObject filters = new JSONObject(search.filters.toString());
            if (date != null) {
                filters.put(PREFIX + "txDate", date).put(PREFIX + "txtTimeStart", time)
                    .put(PREFIX + "txEndDate", "").put(PREFIX + "txtTimeEnd", "");
            }
            String suffix = date == null ? " · copia" : date.isEmpty() ? " · sin fecha" : " · " + date + " " + time;
            suggestedName = search.name + suffix;
            suggestedInterval = search.minutes;
            activity.openTemplate(search.general, applyScript(filters));
        } catch (JSONException e) {
            toast("No se pudieron leer los filtros de la plantilla");
        }
    }

    void clearTemplateSuggestion() {
        suggestedName = null;
        suggestedInterval = MINUTES[0];
    }

    private static int validMinutes(int minutes) {
        return java.util.Arrays.binarySearch(MINUTES, minutes) >= 0 ? minutes : MINUTES[0];
    }

    private static String intervalLabel(int minutes) {
        return INTERVAL_LABELS[java.util.Arrays.binarySearch(MINUTES, minutes)];
    }

    private static long now() {
        return android.os.SystemClock.elapsedRealtime();
    }

    private boolean canReview(Search search) {
        return search.enabled && (search.verified || search.manual != null);
    }

    private void requestReview(Search search) {
        if (!canReview(search)) {
            toast("Vuelve a guardar la búsqueda desde Synapse para validarla");
            return;
        }
        if (search != current && !queue.contains(search)) queue.add(search);
        next();
        schedule();
    }

    private void enqueueDue() {
        if (!active()) return;
        expireTurns();
        if (!active()) return;
        long now = now();
        for (Search search : searches) {
            if (canReview(search) && search.due <= now && search != current && !queue.contains(search)) {
                queue.add(search);
            }
        }
        next();
        schedule();
    }

    private void schedule() {
        handler.removeCallbacks(tick);
        if (!active()) return;
        long earliest = Long.MAX_VALUE;
        for (Search search : searches) {
            if (search.enabled && search.stopAt > 0) {
                earliest = Math.min(earliest, now() + Math.max(0, search.stopAt - System.currentTimeMillis()));
            }
            if (canReview(search) && search != current && !queue.contains(search)) {
                earliest = Math.min(earliest, search.due);
            }
        }
        if (earliest != Long.MAX_VALUE) handler.postDelayed(tick, Math.max(0, earliest - now()));
    }

    private void expireTurns() {
        long time = System.currentTimeMillis();
        boolean changed = false;
        for (Search search : searches) {
            if (!search.enabled || search.stopAt == 0 || search.stopAt > time) continue;
            search.enabled = false;
            queue.remove(search);
            addHistory(search, "Turno finalizado a la hora programada");
            changed = true;
        }
        if (!changed) return;
        if (current != null && !current.enabled) finish("Turno finalizado");
        if (backgroundForTurn && searches.stream().noneMatch(search -> search.fromTurn && search.enabled)) {
            setBackground(false);
            context.stopService(new Intent(context, TurnService.class));
        }
        persist();
        render();
    }

    private void next() {
        if (!active() || worker != null || queue.isEmpty()) return;
        current = queue.remove(0);
        pageScan = new MonitorPageScan();
        matchedManualPage = false;
        current.due = now() + current.minutes * 60_000L;
        current.status = "Revisando…";
        render();
        submitted = false;
        worker = new WebView(context);
        worker.getSettings().setJavaScriptEnabled(true);
        int width = context.getResources().getDisplayMetrics().widthPixels;
        int height = context.getResources().getDisplayMetrics().heightPixels;
        worker.measure(android.view.View.MeasureSpec.makeMeasureSpec(width, android.view.View.MeasureSpec.EXACTLY),
            android.view.View.MeasureSpec.makeMeasureSpec(height, android.view.View.MeasureSpec.EXACTLY));
        worker.layout(0, 0, width, height);
        if (!current.userAgent.isEmpty()) worker.getSettings().setUserAgentString(current.userAgent);
        worker.getSettings().setDomStorageEnabled(true);
        worker.getSettings().setAllowFileAccess(false);
        worker.getSettings().setAllowContentAccess(false);
        worker.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return !MainActivity.allowed(request.getUrl().toString());
            }

            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                if (request.isForMainFrame() && MainActivity.allowed(request.getUrl().toString())) {
                    String method = request.getMethod();
                    record("Monitor · solicitud " + ("POST".equals(method) ? "POST" : "GET".equals(method) ? "GET" : "otro método"));
                }
                return MainActivity.intercept(request);
            }

            @Override public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse response) {
                if (view == worker && request.isForMainFrame()) {
                    int code = response.getStatusCode();
                    reviewFailure("Error HTTP " + code, code == 401 || code == 403);
                }
            }

            @Override public void onReceivedError(WebView view, WebResourceRequest request,
                    android.webkit.WebResourceError error) {
                if (view == worker && request.isForMainFrame()) reviewFailure("Error de conexión · " + error.getErrorCode(), false);
            }

            @Override public void onPageFinished(WebView view, String url) {
                if (view != worker) return;
                if (!isList(url)) {
                    reviewFailure("Sesión vencida o listado no disponible. Abre Synapse.", true);
                    return;
                }
                if (general(url) != current.general) {
                    finish("Synapse devolvió otro listado");
                    return;
                }
                refreshFilterOptions(view, current.general);
                if (current.general) refreshPhysicians(view);
                if (submitted) {
                    String verified = "(() => {" + FILTERS + "const saved = " + current.filters + ";"
                        + "const actual = snapshot();"
                        + "const differences = Object.keys(saved).filter(id => "
                        + "JSON.stringify(saved[id]) !== JSON.stringify(actual[id]));"
                        + "return JSON.stringify({differences, list: " + READ_LIST + "("
                        + current.excludedProcedures + "," + current.excludedPhysicians + ","
                        + columnsFor(current.general) + "), pager: " + PAGER + "});})()";
                    view.evaluateJavascript(verified, raw -> {
                        if (view == worker) readResults(raw);
                    });
                } else {
                    apply(view);
                }
            }
        });
        handler.postDelayed(timeout, 45_000);
        worker.loadUrl(LIST + (current.general ? "?tab=0" : ""));
    }

    private static String applyScript(JSONObject filters) {
        return "(() => {" + FILTERS + "const saved = " + filters + ";" + """
            if (!search || !document.getElementById('tblExams')) return false;
            for (const [id, value] of Object.entries(saved)) {
              const el = document.getElementById(id);
              if (!el) return false;
              if (el.tagName === 'SELECT') {
                const available = [...el.options].map(o => o.value);
                if (value.some(v => !available.includes(v))) return false;
              }
            }
            for (const [id, value] of Object.entries(saved)) {
              const el = document.getElementById(id);
              if (el.tagName === 'SELECT') {
                for (const option of el.options) option.selected = value.includes(option.value);
              } else if (el.type === 'checkbox') {
                el.checked = value;
              } else {
                el.value = value;
              }
            }
            search.click();
            return true;
            })()
            """;
    }

    private void apply(WebView view) {
        submitted = true;
        view.evaluateJavascript(applyScript(current.filters), raw -> {
            if (view == worker && !"true".equals(raw)) finish("No se pudieron aplicar los filtros o la sesión expiró");
        });
    }

    private void readResults(String raw) {
        try {
            JSONObject result = new JSONObject(decode(raw));
            JSONObject list = result.getJSONObject("list");
            reportList("Automática", list);
            JSONArray differences = result.getJSONArray("differences");
            if (differences.length() > 0) {
                ArrayList<String> fields = new ArrayList<>();
                for (int i = 0; i < differences.length(); i++) {
                    fields.add(differences.getString(i).replace("ctl00_MainContent_", ""));
                }
                record("Filtros distintos · " + String.join(", ", fields));
                finish("Synapse devolvió filtros distintos. Revisa Diagnóstico.");
                return;
            }
            if (!readable(list)) {
                finish("Listado automático no verificable. Revisa Diagnóstico.");
                return;
            }
            Set<String> currentIds = ids(list);
            JSONArray missing = list.getJSONArray("missing");
            if (missing.length() > 0) {
                ArrayList<String> columns = new ArrayList<>();
                for (int i = 0; i < missing.length(); i++) columns.add(missing.getString(i));
                JSONArray layouts = list.getJSONArray("layouts");
                for (int i = 0; i < layouts.length(); i++) record("Estructura · " + layouts.getString(i));
                finish("Avisos en pausa · calibra " + String.join(", ", columns) + " en Synapse → Más.");
                return;
            }
            Set<String> excluded = hashedIds(list.getJSONArray("excluded"));
            JSONObject pager = result.getJSONObject("pager");
            int page = pager.getInt("page");
            int total = pager.getInt("total");
            boolean hasNext = pager.getBoolean("next");
            String pageError = pageScan.accept(page, total, hasNext, currentIds, excluded);
            if (pageError != null) {
                finish("Revisión incompleta · " + pageError);
                return;
            }
            if (current.manual != null && page == current.manualPage) {
                Set<String> overlap = new HashSet<>(currentIds);
                overlap.retainAll(current.manual);
                record("Comparación · página " + page + " · manual " + current.manualCount
                    + " · automática " + currentIds.size() + " · coincidencias " + overlap.size());
                if (!current.manual.equals(currentIds)) {
                    finish("Avisos en pausa · manual " + current.manualCount + " / automática " + currentIds.size());
                    return;
                }
                matchedManualPage = true;
            }
            if (hasNext) {
                current.status = "Revisando · " + pageScan.pages + " páginas verificadas";
                render();
                loadNextPage();
                return;
            }
            if (current.manual != null && !matchedManualPage) {
                finish("La página guardada ya no está disponible. Vuelve a guardar la búsqueda.");
                return;
            }
            current.pages = pageScan.pages;
            currentIds = pageScan.exams;
            excluded = pageScan.excluded;
            int count = currentIds.size();
            if (current.previewOf != null) {
                current.previewIds = currentIds;
                current.previewIncluded = count - excluded.size();
                current.previewExcluded = excluded.size();
                finish("Vista previa lista");
                return;
            }
            if (current.manual != null) {
                current.manual = null;
                current.verified = true;
            }
            if (current.seen == null) {
                current.seen = new java.util.LinkedHashSet<>(currentIds);
            } else {
                Set<String> newIds = new HashSet<>(currentIds);
                newIds.removeAll(current.seen);
                current.seen.addAll(newIds);
                if (current.seen.size() > MAX_SEEN) {
                    java.util.Iterator<String> old = current.seen.iterator();
                    while (current.seen.size() > MAX_SEEN && old.hasNext()) {
                        if (!currentIds.contains(old.next())) old.remove();
                    }
                }
                newIds.removeAll(excluded);
                int added = newIds.size();
                current.unread += added;
                if (added > 0) {
                    int sent = current.alerts ? notifyNew(current, newIds) : 0;
                    addUpdate(current, added, sent, null);
                    addHistory(current, added + " nuevos · " + (sent > 0 ? sent + " incluidos en un aviso"
                        : current.alerts ? "aviso agrupado o bloqueado por Android" : "avisos desactivados"));
                }
            }
            current.lastOk = System.currentTimeMillis();
            current.failures = 0;
            current.interruptionSent = false;
            finish("Activo · " + (count - excluded.size()) + " en el monitor"
                + (excluded.isEmpty() ? "" : " · " + excluded.size() + " excluidos")
                + " · " + current.pages + (current.pages == 1 ? " página" : " páginas"));
        } catch (JSONException e) {
            finish("La página no devolvió datos legibles");
        }
    }

    private static boolean readable(JSONObject list) {
        String kind = list.optString("kind");
        return "ready".equals(kind) || "empty".equals(kind);
    }

    private void loadNextPage() {
        WebView view = worker;
        handler.removeCallbacks(timeout);
        handler.postDelayed(timeout, 45_000);
        handler.postDelayed(() -> {
            if (view != worker) return;
            view.evaluateJavascript(NEXT_PAGE, raw -> {
                if (view == worker && !"true".equals(raw)) finish("Revisión incompleta · Siguiente no disponible");
            });
        }, 350);
    }

    private Set<String> ids(JSONObject list) throws JSONException {
        return hashedIds(list.getJSONArray("ids"));
    }

    private static Set<String> stringSet(JSONArray entries) throws JSONException {
        Set<String> values = new java.util.LinkedHashSet<>();
        for (int i = 0; i < entries.length(); i++) values.add(entries.getString(i));
        return values;
    }

    private Set<String> hashedIds(JSONArray entries) throws JSONException {
        Set<String> values = new HashSet<>();
        try {
            java.security.MessageDigest digest = java.security.MessageDigest.getInstance("SHA-256");
            for (int i = 0; i < entries.length(); i++) {
                digest.update(identitySalt);
                byte[] hash = digest.digest(entries.getString(i).getBytes(java.nio.charset.StandardCharsets.UTF_8));
                values.add(android.util.Base64.encodeToString(hash, android.util.Base64.NO_WRAP));
            }
            return values;
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private void reportList(String source, JSONObject list) throws JSONException {
        String state;
        switch (list.getString("kind")) {
            case "ready": state = "listado leído"; break;
            case "empty": state = "listado vacío confirmado"; break;
            case "missing-id": state = "faltan identificadores"; break;
            case "missing-controls": state = "sin controles reconocibles"; break;
            default: state = "tabla ausente"; break;
        }
        record(source + " · " + state + " · controles " + list.getInt("controls")
            + " · exámenes " + list.getJSONArray("ids").length());
    }

    void testNotification() {
        NotificationChannel channel = notifications.getNotificationChannel(CHANNEL);
        if (!notifications.areNotificationsEnabled() || channel == null
                || channel.getImportance() == NotificationManager.IMPORTANCE_NONE) {
            toast("Activa el canal Exámenes nuevos en los ajustes de Android");
            return;
        }
        notifications.notify(-202, buildNotification("Notificación de prueba",
            "Los avisos de Synapse Monitor están habilitados", null));
        toast("Prueba enviada. Revisa las notificaciones de Android.");
    }

    private int notifyNew(Search search, Set<String> ids) {
        String channelId = search.priority == 1 ? SILENT_CHANNEL : search.priority == 2 ? PRIORITY_CHANNEL : CHANNEL;
        NotificationChannel channel = notifications.getNotificationChannel(channelId);
        if (!notifications.areNotificationsEnabled() || channel == null
                || channel.getImportance() == NotificationManager.IMPORTANCE_NONE) return 0;
        long now = now();
        delivered.entrySet().removeIf(item -> now - item.getValue() >= 24 * 60 * 60_000L);
        Set<String> fresh = new HashSet<>(ids);
        fresh.removeAll(delivered.keySet());
        if (fresh.isEmpty()) return 0;
        int count = fresh.size();
        notifications.notify("monitor:" + search.id, 1,
            buildNotification(count == 1 ? "Nuevo examen" : count + " exámenes nuevos", search.name, search.id, channelId));
        for (String id : fresh) delivered.put(id, now);
        return count;
    }

    void showHealthOptions() {
        new AlertDialog.Builder(activity).setTitle("Avisos de interrupción")
            .setMessage("Avisa al vencer la sesión o después de tres revisiones consecutivas con problemas de conexión.")
            .setNegativeButton("Cerrar", null)
            .setPositiveButton(healthAlerts ? "Desactivar" : "Activar", (dialog, which) -> {
                healthAlerts = !healthAlerts;
                preferences.edit().putBoolean("monitorHealthAlerts", healthAlerts).apply();
                if (healthAlerts && Build.VERSION.SDK_INT >= 33
                    && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    activity.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 204);
                }
                toast(healthAlerts ? "Avisos de interrupción activados" : "Avisos de interrupción desactivados");
            }).show();
    }

    void notificationPermissionDenied() {
        healthAlerts = false;
        preferences.edit().putBoolean("monitorHealthAlerts", false).apply();
        toast("Android no autorizó las notificaciones");
    }

    private void reviewFailure(String reason, boolean session) {
        if (current.previewOf == null) {
            current.failures++;
            if ((session || current.failures >= 3) && !current.interruptionSent) {
                current.interruptionSent = true;
                int delivered = 0;
                NotificationChannel channel = notifications.getNotificationChannel(HEALTH_CHANNEL);
                if (healthAlerts && notifications.areNotificationsEnabled() && channel != null
                    && channel.getImportance() != NotificationManager.IMPORTANCE_NONE) {
                    notifications.notify("health:" + current.id, 2, buildNotification(
                        "Monitoreo interrumpido", current.name, null, HEALTH_CHANNEL));
                    delivered = 1;
                }
                addUpdate(current, 0, delivered, reason);
            }
        }
        finish(reason);
    }

    private void addUpdate(Search search, int count, int sent, String issue) {
        try {
            if (updates.length() >= 100) updates.remove(0);
            JSONObject entry = new JSONObject().put("monitor", search.id).put("name", search.name)
                .put("at", System.currentTimeMillis()).put("count", count).put("sent", sent).put("read", false);
            if (issue != null) entry.put("issue", issue);
            updates.put(entry);
            saveUpdates();
        } catch (JSONException e) {
            record("No se pudo guardar una novedad");
        }
    }

    private void saveUpdates() {
        preferences.edit().putString("monitorUpdates", updates.toString()).apply();
        updateBadge();
    }

    private void updateBadge() {
        if (updatesButton == null) return;
        int unread = 0;
        for (int i = 0; i < updates.length(); i++) {
            JSONObject entry = updates.optJSONObject(i);
            if (entry != null && !entry.optBoolean("read")) unread++;
        }
        updatesButton.setText(unread == 0 ? "Novedades" : "Novedades · " + unread + " sin revisar");
    }

    void showUpdates() {
        if (updates.length() == 0) {
            new AlertDialog.Builder(activity).setTitle("Novedades").setMessage("Aún no hay novedades.")
                .setPositiveButton("Cerrar", null).show();
            return;
        }
        ArrayList<JSONObject> entries = new ArrayList<>();
        ArrayList<String> names = new ArrayList<>();
        for (int i = updates.length() - 1; i >= 0; i--) {
            JSONObject entry = updates.optJSONObject(i);
            if (entry == null) continue;
            entries.add(entry);
            String title = entry.has("issue") ? "Interrupción" : entry.optInt("count") + " nuevos";
            names.add((entry.optBoolean("read") ? "" : "●  ") + title + " · " + entry.optString("name")
                + "\n" + dateTime(entry.optLong("at")));
        }
        new AlertDialog.Builder(activity).setTitle("Novedades")
            .setItems(names.toArray(new String[0]), (dialog, which) -> showUpdate(entries.get(which)))
            .setNegativeButton("Cerrar", null).setNeutralButton("Marcar todo revisado", (dialog, which) -> {
                for (JSONObject entry : entries) setUpdateRead(entry);
                saveUpdates();
                showUpdates();
            }).show();
    }

    private void showUpdate(JSONObject entry) {
        String description = entry.has("issue") ? entry.optString("issue") : entry.optInt("count") + " exámenes nuevos";
        description += entry.optInt("sent") > 0 ? "\nAviso enviado a Android" : "\nSin aviso de Android";
        new AlertDialog.Builder(activity).setTitle(entry.optString("name")).setMessage(description)
            .setNegativeButton("Volver", (dialog, which) -> showUpdates())
            .setNeutralButton("Marcar revisado", (dialog, which) -> {
                markUpdate(entry);
                showUpdates();
            }).setPositiveButton("Abrir búsqueda", (dialog, which) -> {
                markUpdate(entry);
                openFromNotification(entry.optString("monitor"));
            }).show();
    }

    private void markUpdate(JSONObject entry) {
        setUpdateRead(entry);
        saveUpdates();
    }

    private void setUpdateRead(JSONObject entry) {
        try {
            entry.put("read", true);
        } catch (JSONException e) {
            record("No se pudo marcar la novedad");
        }
    }

    private Notification buildNotification(String title, String text, String searchId) {
        return buildNotification(title, text, searchId, CHANNEL);
    }

    private Notification buildNotification(String title, String text, String searchId, String channel) {
        Intent open = new Intent(context, MainActivity.class)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (searchId != null) open.setData(Uri.parse("synapse-monitor://search/" + searchId));
        PendingIntent action = PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_stat_synapse)
            .setContentTitle(title).setContentText(text)
            .setContentIntent(action).setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true).build();
    }

    void openFromNotification(String id) {
        for (Search search : searches) {
            if (search.id.equals(id)) {
                openTemplate(search, null, "");
                clearTemplateSuggestion();
                return;
            }
        }
        toast("La búsqueda de ese aviso ya no está guardada");
    }

    private void finish(String status) {
        handler.removeCallbacks(timeout);
        Search completed = current;
        completed.status = status;
        if (completed.previewOf == null) {
            if (completed.due <= now() && active()) completed.due = now() + completed.minutes * 60_000L;
            addHistory(completed, status);
            persist();
        }
        record((completed.previewOf == null ? "Monitor · " : "Vista previa · ") + status);
        current = null;
        pageScan = null;
        WebView old = worker;
        worker = null;
        old.stopLoading();
        old.destroy();
        if (completed.previewOf != null) finishPreview(completed);
        render();
        handler.post(() -> {
            next();
            schedule();
        });
    }

    private void persist() {
        JSONArray stored = new JSONArray();
        try {
            for (Search search : searches) {
                stored.put(new JSONObject().put("id", search.id).put("name", search.name).put("general", search.general)
                    .put("alerts", search.alerts).put("filters", search.filters)
                    .put("verified", search.verified).put("userAgent", search.userAgent)
                    .put("minutes", search.minutes).put("preferred", search.preferred)
                    .put("enabled", search.enabled).put("fromTurn", search.fromTurn).put("stopAt", search.stopAt)
                    .put("lastOk", search.lastOk).put("history", search.history)
                    .put("pages", search.pages).put("priority", search.priority)
                    .put("seen", search.seen == null ? null : new JSONArray(search.seen))
                    .put("failures", search.failures).put("interruptionSent", search.interruptionSent)
                    .put("excludedProcedures", search.excludedProcedures)
                    .put("excludedPhysicians", search.excludedPhysicians));
            }
            preferences.edit().putString("searches", stored.toString()).apply();
        } catch (JSONException e) {
            toast("No se pudieron guardar las búsquedas");
        }
    }

    JSONObject exportConfiguration() throws JSONException {
        JSONArray configs = new JSONArray();
        for (Search search : searches) configs.put(profileMember(search, 3).put("preferred", search.preferred));
        return MonitorBackup.validate(new JSONObject().put("format", "synapse-monitor").put("version", 1)
            .put("searches", configs).put("profiles", profiles));
    }

    void offerImport(JSONObject backup) {
        JSONArray configs = backup.optJSONArray("searches");
        JSONArray savedProfiles = backup.optJSONArray("profiles");
        new AlertDialog.Builder(activity).setTitle("Importar configuración")
            .setMessage("Se agregarán " + configs.length() + " búsquedas en pausa y "
                + savedProfiles.length() + " perfiles. Los elementos actuales se conservan.")
            .setNegativeButton("Cancelar", null).setPositiveButton("Importar", (dialog, which) -> {
                try {
                    for (int i = 0; i < configs.length(); i++) {
                        JSONObject item = configs.getJSONObject(i);
                        Search search = new Search();
                        search.general = item.getBoolean("general");
                        search.name = uniqueSearchName(item.getString("name"), search.general);
                        search.filters = item.getJSONObject("filters");
                        search.alerts = item.optBoolean("alerts");
                        search.minutes = validMinutes(item.optInt("minutes", 5));
                        search.priority = validPriority(item.optInt("priority"));
                        search.userAgent = "";
                        search.verified = true;
                        search.enabled = false;
                        if (item.optBoolean("preferred") && searches.stream().noneMatch(existing -> existing.preferred)) {
                            search.preferred = true;
                        }
                        readExclusions(search, item);
                        searches.add(search);
                    }
                    for (int i = 0; i < savedProfiles.length(); i++) {
                        JSONObject profile = savedProfiles.getJSONObject(i);
                        profile.put("name", uniqueProfileName(profile.getString("name")));
                        profiles.put(profile);
                    }
                    persist();
                    saveProfiles();
                    activity.showPortal(false);
                    render();
                    toast("Configuración importada");
                } catch (JSONException e) {
                    toast("No se pudo importar la configuración");
                }
            }).show();
    }

    private String uniqueSearchName(String name, boolean general) {
        String candidate = name;
        int number = 2;
        while (searchNameTaken(candidate, general)) candidate = name + " (" + number++ + ")";
        return candidate;
    }

    private boolean searchNameTaken(String name, boolean general) {
        for (Search item : searches) if (item.general == general && item.name.equalsIgnoreCase(name)) return true;
        return false;
    }

    private String uniqueProfileName(String name) {
        Set<String> used = new HashSet<>();
        for (int i = 0; i < profiles.length(); i++) {
            JSONObject profile = profiles.optJSONObject(i);
            if (profile != null) used.add(profile.optString("name").toLowerCase(java.util.Locale.ROOT));
        }
        String candidate = name;
        int number = 2;
        while (used.contains(candidate.toLowerCase(java.util.Locale.ROOT))) candidate = name + " (" + number++ + ")";
        return candidate;
    }

    private JSONObject columnsFor(boolean general) {
        JSONObject columns = calibratedColumns.optJSONObject(general ? "general" : "personal");
        return columns == null ? new JSONObject() : columns;
    }

    void saveColumnCalibration(String url, String field, String result) {
        if (!isList(url)) return;
        try {
            JSONObject position = new JSONObject(result);
            String shape = position.getString("shape");
            int index = position.getInt("index");
            if (index < 0 || index > 100 || shape.length() > 1600
                || !shape.matches("[0-9:;,|]+") || !shape.contains("|")) {
                toast("No se pudo reconocer esa celda");
                return;
            }
            new AlertDialog.Builder(activity).setTitle("Confirmar columna")
                .setMessage("¿La celda que tocaste corresponde a " + field
                    + "? Se guardará su posición para el formato de este listado.")
                .setNegativeButton("Cancelar", null).setPositiveButton("Confirmar", (dialog, which) ->
                    storeColumn(general(url), field, shape, index)).show();
        } catch (JSONException e) {
            toast("No se pudo reconocer esa celda");
        }
    }

    private void storeColumn(boolean general, String field, String shape, int index) {
        try {
            JSONObject columns = columnsFor(general);
            String otherField = "procedimiento".equals(field) ? "radiólogo" : "procedimiento";
            JSONObject other = columns.optJSONObject(otherField);
            if (other != null && other.optInt(shape, -1) == index) {
                toast("Esa celda ya está marcada para el otro campo");
                return;
            }
            JSONObject fieldPositions = columns.optJSONObject(field);
            if (fieldPositions == null) fieldPositions = new JSONObject();
            fieldPositions.put(shape, index);
            columns.put(field, fieldPositions);
            calibratedColumns.put(general ? "general" : "personal", columns);
            preferences.edit().putString("exclusionColumns", calibratedColumns.toString()).apply();
            record("Calibración · " + field + " guardado");
            toast("Columna guardada. Puedes revisar el monitor otra vez.");
        } catch (JSONException e) {
            toast("No se pudo guardar la columna");
        }
    }

    private void record(String text) {
        MainActivity visible = activity;
        if (visible != null) visible.record(text);
    }

    private static String dateTime(long time) {
        return java.time.format.DateTimeFormatter.ofPattern("dd/MM HH:mm").format(
            java.time.Instant.ofEpochMilli(time).atZone(java.time.ZoneId.systemDefault()));
    }

    private static String wallTime(long time) {
        return TIME.format(java.time.Instant.ofEpochMilli(time).atZone(java.time.ZoneId.systemDefault()));
    }

    private static void addHistory(Search search, String event) {
        if (search.history.length() >= 20) search.history.remove(0);
        String time = java.time.LocalDateTime.now().format(java.time.format.DateTimeFormatter.ofPattern("dd/MM HH:mm"));
        search.history.put(time + " · " + event);
    }

    private void showHistory(Search search) {
        StringBuilder text = new StringBuilder();
        for (int i = search.history.length() - 1; i >= 0; i--) {
            if (text.length() > 0) text.append("\n");
            text.append(search.history.optString(i));
        }
        new AlertDialog.Builder(activity).setTitle("Historial · " + search.name)
            .setMessage(text.length() == 0 ? "Aún no hay revisiones" : text)
            .setPositiveButton("Cerrar", null).show();
    }

    private boolean isList(String url) {
        return MainActivity.allowed(url) && "/M_Relatorios/ReportsList.aspx".equalsIgnoreCase(Uri.parse(url).getPath())
            && (Uri.parse(url).getQueryParameter("tab") == null || general(url));
    }

    private static boolean general(String url) {
        return "0".equals(Uri.parse(url).getQueryParameter("tab"));
    }

    private static String decode(String raw) throws JSONException {
        return new JSONArray("[" + raw + "]").getString(0);
    }

    private int dp(int size) {
        return Math.round(size * activity.getResources().getDisplayMetrics().density);
    }

    private void toast(String text) {
        if (activity != null && foreground) Toast.makeText(activity, text, Toast.LENGTH_SHORT).show();
    }
}
