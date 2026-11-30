package cl.local.synapse;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Iterator;
import java.util.List;

final class MonitorBackup {
    private static final int MAX_BYTES = 1024 * 1024;
    private static final List<String> SELECTS = Arrays.asList("mddPatientType", "mddModality", "mddPriorities",
        "ddlPhysician", "mddEquipment", "mddPools");
    private static final List<String> TEXTS = Arrays.asList("txtPatientAgeFrom", "txDate", "txtTimeStart",
        "txtPatientAgeTo", "txtPatientLocation", "txEndDate", "txtTimeEnd", "txMedicalProcedure");

    static byte[] encode(JSONObject configuration) throws IOException {
        byte[] bytes = configuration.toString().getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES) throw new IOException("Respaldo demasiado grande");
        return bytes;
    }

    static JSONObject parse(InputStream stream) throws IOException, JSONException {
        java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        int count;
        while ((count = stream.read(buffer)) != -1) {
            if (bytes.size() + count > MAX_BYTES) throw new IOException("Respaldo demasiado grande");
            bytes.write(buffer, 0, count);
        }
        return validate(new JSONObject(new String(bytes.toByteArray(), StandardCharsets.UTF_8)));
    }

    static JSONObject validate(JSONObject root) throws JSONException {
        if (root.getInt("version") != 1 || !"synapse-monitor".equals(root.getString("format"))) {
            throw new JSONException("Formato de respaldo desconocido");
        }
        JSONArray searches = root.getJSONArray("searches");
        JSONArray profiles = root.getJSONArray("profiles");
        if (searches.length() > 250 || profiles.length() > 100) throw new JSONException("Demasiados elementos");
        JSONArray cleanSearches = new JSONArray();
        JSONArray cleanProfiles = new JSONArray();
        for (int i = 0; i < searches.length(); i++) cleanSearches.put(cleanConfig(searches.getJSONObject(i), false));
        for (int i = 0; i < profiles.length(); i++) {
            JSONObject profile = profiles.getJSONObject(i);
            JSONArray members = profile.getJSONArray("members");
            if (members.length() == 0 || members.length() > 100) throw new JSONException("Perfil inválido");
            JSONArray cleanMembers = new JSONArray();
            for (int j = 0; j < members.length(); j++) cleanMembers.put(cleanConfig(members.getJSONObject(j), true));
            cleanProfiles.put(new JSONObject().put("name", name(profile)).put("members", cleanMembers));
        }
        return new JSONObject().put("format", "synapse-monitor").put("version", 1)
            .put("searches", cleanSearches).put("profiles", cleanProfiles);
    }

    private static JSONObject cleanConfig(JSONObject input, boolean member) throws JSONException {
        JSONObject filters = new JSONObject();
        JSONObject source = input.getJSONObject("filters");
        String prefix = "ctl00_MainContent_";
        for (Iterator<String> it = source.keys(); it.hasNext();) {
            String id = it.next();
            if (!id.startsWith(prefix)) throw new JSONException("Filtro desconocido");
            String key = id.substring(prefix.length());
            if (SELECTS.contains(key)) filters.put(id, strings(source.getJSONArray(id), 300));
            else if (TEXTS.contains(key)) filters.put(id, string(source.get(id)));
            else if (key.matches("cblSites_[0-9]{1,3}") && source.get(id) instanceof Boolean) {
                filters.put(id, source.getBoolean(id));
            } else throw new JSONException("Filtro no admitido");
        }
        if (filters.length() == 0) throw new JSONException("Búsqueda sin filtros");
        JSONObject clean = new JSONObject().put("name", name(input)).put("general", input.getBoolean("general"))
            .put("alerts", input.optBoolean("alerts")).put("minutes", input.optInt("minutes", 5))
            .put("priority", Math.max(0, Math.min(2, input.optInt("priority"))))
            .put("filters", filters).put("preferred", input.optBoolean("preferred"))
            .put("excludedProcedures", strings(input.optJSONArray("excludedProcedures"), 300))
            .put("excludedPhysicians", strings(input.optJSONArray("excludedPhysicians"), 300));
        if (member) {
            int mode = input.getInt("mode");
            if (mode < 0 || mode > 3) throw new JSONException("Rango de turno inválido");
            clean.put("mode", mode);
        }
        return clean;
    }

    private static String name(JSONObject object) throws JSONException {
        String value = string(object.get("name")).trim();
        if (value.isEmpty()) throw new JSONException("Falta un nombre");
        return value;
    }

    private static String string(Object value) throws JSONException {
        if (!(value instanceof String) || ((String) value).length() > 1000) throw new JSONException("Texto inválido");
        return (String) value;
    }

    private static JSONArray strings(JSONArray array, int limit) throws JSONException {
        JSONArray clean = new JSONArray();
        if (array == null) return clean;
        if (array.length() > limit) throw new JSONException("Demasiadas opciones");
        for (int i = 0; i < array.length(); i++) clean.put(string(array.get(i)));
        return clean;
    }
}
