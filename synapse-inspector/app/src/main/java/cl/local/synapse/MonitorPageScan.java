package cl.local.synapse;

import java.util.HashSet;
import java.util.Set;

final class MonitorPageScan {
    static final int MAX_PAGES = 100;
    final Set<String> exams = new HashSet<>();
    final Set<String> excluded = new HashSet<>();
    int pages;
    int expectedTotal = -1;

    String accept(int page, int total, boolean hasNext, Set<String> examsOnPage, Set<String> excludedOnPage) {
        if (page != pages + 1 || (total < 0 && (pages > 0 || hasNext))) {
            return "No se pudo comprobar el avance entre páginas";
        }
        if (pages == 0) expectedTotal = total;
        if (expectedTotal != total) return "El total de Synapse cambió durante la revisión";
        if (examsOnPage.stream().anyMatch(exams::contains)) return "Synapse repitió exámenes entre páginas";

        exams.addAll(examsOnPage);
        excluded.addAll(excludedOnPage);
        pages++;
        if (hasNext && pages >= MAX_PAGES) return "El listado supera " + MAX_PAGES + " páginas. Acota los filtros";
        if (total >= 0 && (hasNext ? exams.size() >= total : exams.size() != total)) {
            return "El conteo de páginas no coincide con el total de Synapse";
        }
        return null;
    }
}
