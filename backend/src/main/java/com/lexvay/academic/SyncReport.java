package com.lexvay.academic;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * What one sync did, as it is stored and returned: counts, the ids a full export no longer lists, the withdrawals and the
 * warnings. It holds ids and sentences, never the text of a document. A list stops at {@link #LIST_LIMIT} entries and says
 * how many there were.
 */
final class SyncReport {

    static final int LIST_LIMIT = 200;

    enum Count {
        PROGRAMS_CREATED, PROGRAMS_UNCHANGED, COURSES_CREATED, COURSE_VERSIONS_ADDED, COURSES_UNCHANGED, GROUPS_CREATED,
        GROUPS_REPLACED, GROUPS_UNCHANGED, DOCUMENTS_STORED, DOCUMENTS_ALREADY_HELD, DOCUMENTS_UNCHANGED, WITHDRAWN, OUT_OF_SCOPE;

        /** {@code COURSE_VERSIONS_ADDED} as {@code courseVersionsAdded}. */
        String key() {
            StringBuilder key = new StringBuilder();
            for (String word : name().toLowerCase(Locale.ROOT).split("_")) {
                key.append(key.isEmpty() ? word : Character.toUpperCase(word.charAt(0)) + word.substring(1));
            }
            return key.toString();
        }
    }

    private final Map<Count, Integer> counts = new EnumMap<>(Count.class);
    private final List<Map<String, String>> notInLastFull = new ArrayList<>();
    private final List<Map<String, String>> withdrawn = new ArrayList<>();
    private final List<String> warnings = new ArrayList<>();
    private int notInLastFullTotal;
    private int warningTotal;

    void count(Count count) {
        counts.merge(count, 1, Integer::sum);
    }

    int get(Count count) {
        return counts.getOrDefault(count, 0);
    }

    void withdrawn(RefKind kind, String externalId) {
        count(Count.WITHDRAWN);
        add(withdrawn, kind, externalId, "WITHDRAWN");
    }

    /** A record of this source that a full export no longer lists. Nothing is deleted or withdrawn for it (D-602). */
    void notInLastFull(RefKind kind, String externalId) {
        notInLastFullTotal++;
        add(notInLastFull, kind, externalId, "NOT_IN_LAST_FULL");
    }

    void warn(String warning) {
        warningTotal++;
        if (warnings.size() < LIST_LIMIT) {
            warnings.add(warning);
        }
    }

    private static void add(List<Map<String, String>> list, RefKind kind, String externalId, String state) {
        if (list.size() < LIST_LIMIT) {
            list.add(Map.of("kind", kind.name(), "id", externalId, "state", state));
        }
    }

    Map<String, Object> counts() {
        Map<String, Object> flat = new LinkedHashMap<>();
        for (Count count : Count.values()) {
            flat.put(count.key(), get(count));
        }
        flat.put("notInLastFull", notInLastFullTotal);
        flat.put("warnings", warningTotal);
        return flat;
    }

    Map<String, Object> toMap() {
        Map<String, Object> report = new LinkedHashMap<>();
        report.put("counts", counts());
        report.put("notInLastFull", notInLastFull);
        report.put("withdrawn", withdrawn);
        report.put("warnings", warnings);
        return report;
    }
}
