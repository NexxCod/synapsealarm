package cl.local.synapse;

import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.app.TimePickerDialog;
import android.text.InputType;
import android.widget.*;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

final class MonitorFilterEditor {
    private static final String PREFIX = "ctl00_MainContent_";
    private static final String[] SELECTS = {"mddModality", "mddPatientType", "ddlPhysician", "mddPriorities",
        "mddEquipment", "mddPools"};
    private static final String[] LABELS = {"Modalidad", "Tipo de paciente", "Radiólogo", "Prioridad",
        "Equipo", "Pool o grupo"};
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd-MM-uuuu", Locale.ROOT);
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("H:mm", Locale.ROOT);

    interface Submit {
        void preview(JSONObject filters, JSONArray procedures, JSONArray physicians);
    }

    private final MainActivity screen;
    private final JSONObject filters;
    private final JSONObject choices;
    private final JSONArray physicians;
    private final Submit submit;

    MonitorFilterEditor(MainActivity screen, JSONObject filters, JSONObject choices, JSONArray physicians, Submit submit)
            throws JSONException {
        this.screen = screen;
        this.filters = new JSONObject(filters.toString());
        this.choices = choices;
        this.physicians = physicians;
        this.submit = submit;
    }

    void show(String title, JSONArray procedures) {
        ScrollView scroll = new ScrollView(screen);
        LinearLayout form = new LinearLayout(screen);
        form.setOrientation(LinearLayout.VERTICAL);
        form.setPadding(screen.dp(20), screen.dp(4), screen.dp(20), screen.dp(12));
        scroll.addView(form);
        for (int i = 0; i < SELECTS.length; i++) {
            String id = PREFIX + SELECTS[i];
            JSONObject field = choices.optJSONObject(id);
            if (field != null && filters.has(id)) addSelect(form, LABELS[i], id, field);
        }
        EditText location = addText(form, "Ubicación del paciente", filters.optString(PREFIX + "txtPatientLocation"), false);
        EditText procedure = addText(form, "Procedimiento médico", filters.optString(PREFIX + "txMedicalProcedure"), false);
        addDate(form, "Fecha inicial", "txDate", false);
        addDate(form, "Hora inicial", "txtTimeStart", true);
        addDate(form, "Fecha final", "txEndDate", false);
        addDate(form, "Hora final", "txtTimeEnd", true);
        EditText excludeProcedure = addText(form, "Excluir procedimientos · uno por línea", join(procedures), true);
        JSONObject physician = choices.optJSONObject(PREFIX + "ddlPhysician");
        Set<String> excludedPhysicians = entries(physicians);
        if (physician != null) {
            ArrayList<String> names = new ArrayList<>();
            JSONArray options = physician.optJSONArray("options");
            for (int i = 0; options != null && i < options.length(); i++) {
                JSONObject opt = options.optJSONObject(i);
                if (opt == null) continue;
                String value = opt.optString("value");
                if (value.isEmpty() || "0".equals(value) || "-1".equals(value)) continue;
                String label = opt.optString("label");
                if (!label.isEmpty() && !names.contains(label)) names.add(label);
            }
            names.sort(String.CASE_INSENSITIVE_ORDER);
            for (String old : excludedPhysicians) if (!names.contains(old)) names.add(old);
            Button exclusions = button(form, "Radiólogos excluidos · " + excludedPhysicians.size());
            exclusions.setOnClickListener(v -> choose("Excluir radiólogos", names, names,
                excludedPhysicians, true, () -> exclusions.setText("Radiólogos excluidos · " + excludedPhysicians.size())));
        }

        new AlertDialog.Builder(screen).setTitle("Editar · " + title).setView(scroll)
            .setNegativeButton("Cancelar", null).setPositiveButton("Probar búsqueda", (dialog, which) -> {
                try {
                    if (filters.has(PREFIX + "txtPatientLocation")) {
                        filters.put(PREFIX + "txtPatientLocation", location.getText().toString().trim());
                    }
                    if (filters.has(PREFIX + "txMedicalProcedure")) {
                        filters.put(PREFIX + "txMedicalProcedure", procedure.getText().toString().trim());
                    }
                    Set<String> terms = new LinkedHashSet<>();
                    for (String line : excludeProcedure.getText().toString().split("\\R")) {
                        if (!line.trim().isEmpty()) terms.add(line.trim());
                    }
                    submit.preview(filters, new JSONArray(terms), new JSONArray(excludedPhysicians));
                } catch (JSONException e) {
                    toast("No se pudieron preparar los filtros");
                }
            }).show();
    }

    private void addSelect(LinearLayout form, String label, String id, JSONObject field) {
        JSONArray options = field.optJSONArray("options");
        if (options == null || options.length() == 0) return;
        ArrayList<String> names = new ArrayList<>();
        ArrayList<String> keys = new ArrayList<>();
        for (int i = 0; i < options.length(); i++) {
            JSONObject option = options.optJSONObject(i);
            if (option == null) continue;
            names.add(option.optString("label", "Sin filtro"));
            keys.add(option.optString("value"));
        }
        Set<String> selected = entries(filters.optJSONArray(id));
        Button button = button(form, selectedLabel(label, names, keys, selected));
        button.setOnClickListener(v -> choose(label, names, keys, selected, field.optBoolean("multiple"), () -> {
            put(id, new JSONArray(selected));
            button.setText(selectedLabel(label, names, keys, selected));
        }));
    }

    private void choose(String title, ArrayList<String> names, ArrayList<String> keys,
            Set<String> selection, boolean multiple, Runnable update) {
        AlertDialog.Builder dialog = new AlertDialog.Builder(screen).setTitle(title).setNegativeButton("Cancelar", null);
        if (multiple) {
            boolean[] checked = new boolean[keys.size()];
            for (int i = 0; i < checked.length; i++) checked[i] = selection.contains(keys.get(i));
            dialog.setMultiChoiceItems(names.toArray(new String[0]), checked, (view, which, value) -> checked[which] = value)
                .setPositiveButton("Aplicar", (view, which) -> {
                    selection.clear();
                    for (int i = 0; i < checked.length; i++) if (checked[i]) selection.add(keys.get(i));
                    update.run();
                });
        } else {
            int checked = selection.isEmpty() ? -1 : keys.indexOf(selection.iterator().next());
            dialog.setSingleChoiceItems(names.toArray(new String[0]), checked, (view, which) -> {
                selection.clear();
                selection.add(keys.get(which));
                update.run();
                view.dismiss();
            });
        }
        dialog.show();
    }

    private String selectedLabel(String label, ArrayList<String> names, ArrayList<String> keys, Set<String> selected) {
        ArrayList<String> values = new ArrayList<>();
        for (int i = 0; i < keys.size(); i++) if (selected.contains(keys.get(i))) values.add(names.get(i));
        return label + " · " + (values.isEmpty() ? "Sin filtro" : values.size() == 1 ? values.get(0) : values.size() + " opciones");
    }

    private void addDate(LinearLayout form, String title, String key, boolean time) {
        String id = PREFIX + key;
        if (!filters.has(id)) return;
        Button button = button(form, dateLabel(title, id));
        button.setOnClickListener(v -> new AlertDialog.Builder(screen).setTitle(title)
            .setItems(new String[]{"Elegir", "Quitar valor"}, (dialog, choice) -> {
                if (choice == 1) setDate(button, title, id, "");
                else if (time) {
                    LocalTime initial = LocalTime.of(8, 0);
                    try { initial = LocalTime.parse(filters.optString(id), TIME); } catch (java.time.DateTimeException ignored) {}
                    new TimePickerDialog(screen, (picker, hour, minute) ->
                        setDate(button, title, id, TIME.format(LocalTime.of(hour, minute))),
                        initial.getHour(), initial.getMinute(), true).show();
                } else {
                    LocalDate initial = LocalDate.now();
                    try { initial = LocalDate.parse(filters.optString(id), DATE); } catch (java.time.DateTimeException ignored) {}
                    new DatePickerDialog(screen, (picker, year, month, day) ->
                        setDate(button, title, id, DATE.format(LocalDate.of(year, month + 1, day))),
                        initial.getYear(), initial.getMonthValue() - 1, initial.getDayOfMonth()).show();
                }
            }).setNegativeButton("Cancelar", null).show());
    }

    private void setDate(Button button, String title, String id, String value) {
        put(id, value);
        button.setText(dateLabel(title, id));
    }

    private String dateLabel(String title, String id) {
        String value = filters.optString(id);
        return title + " · " + (value.isEmpty() ? "Sin límite" : value);
    }

    private void put(String id, Object value) {
        try { filters.put(id, value); } catch (JSONException e) { toast("No se pudo cambiar el filtro"); }
    }

    private Button button(LinearLayout form, String title) {
        Button button = screen.action(title, false);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = screen.dp(6);
        form.addView(button, params);
        return button;
    }

    private EditText addText(LinearLayout form, String label, String value, boolean multiline) {
        TextView title = new TextView(screen);
        title.setText(label);
        title.setTextColor(MainActivity.INK);
        title.setPadding(0, screen.dp(12), 0, 0);
        form.addView(title);
        EditText edit = new EditText(screen);
        edit.setInputType(InputType.TYPE_CLASS_TEXT | (multiline ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
        edit.setText(value);
        if (multiline) edit.setMaxLines(4);
        form.addView(edit);
        return edit;
    }

    private static Set<String> entries(JSONArray values) {
        Set<String> entries = new LinkedHashSet<>();
        for (int i = 0; values != null && i < values.length(); i++) entries.add(values.optString(i));
        return entries;
    }

    private static String join(JSONArray values) {
        return String.join("\n", entries(values));
    }

    private void toast(String text) {
        Toast.makeText(screen, text, Toast.LENGTH_SHORT).show();
    }
}
