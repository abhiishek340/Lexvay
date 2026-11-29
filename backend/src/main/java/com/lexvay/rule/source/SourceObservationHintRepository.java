package com.lexvay.rule.source;

import com.lexvay.rule.LegalStatus;
import com.lexvay.rule.source.DatesProposed.ProposedDate;
import com.lexvay.rule.source.profile.DateHint;
import com.lexvay.rule.source.profile.HintKind;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** The dates observed pages state, appended with the check that observed them and never changed (RG-3, D-578). */
@Repository
public class SourceObservationHintRepository {

    /**
     * The hints of every observation that made one of the rule versions, or waits behind it, in one statement. Public so
     * that a test can run {@code EXPLAIN} on exactly what the application runs.
     */
    public static final String FOR_RULE_VERSIONS = """
            SELECT c.rule_version_id, c.id AS check_id, c.outcome, c.checked_at, rv.source_url, h.version_key,
                   h.suggested_status, h.kind, h.hint_date, h.quote, h.start_offset, h.end_offset
            FROM rule_source_check c
            JOIN source_observation_hint h ON h.rule_source_check_id = c.id
            JOIN rule_version rv ON rv.id = c.rule_version_id
            WHERE c.rule_version_id IN (:ids)
            ORDER BY c.checked_at, c.id, h.start_offset, h.id""";

    /** The basis a reviewer records is capped by the database; a quote and address that would not fit leave the quote alone. */
    private static final int MAX_BASIS_CHARS = 1000;

    private record Row(UUID ruleVersionId, UUID checkId, boolean queued, OffsetDateTime observedAt, String sourceUrl,
                       String versionKey, LegalStatus suggestedStatus, HintKind kind, LocalDate date, String quote,
                       int startOffset, int endOffset) {

        ProposedDate proposed() {
            String basis = "\"" + quote + "\" (" + sourceUrl + ")";
            return new ProposedDate(kind, date, kind.label(), quote, startOffset, endOffset,
                    !kind.isLegalDate() ? null : basis.length() <= MAX_BASIS_CHARS ? basis : quote);
        }
    }

    private final JdbcClient jdbc;

    public SourceObservationHintRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Appends the hints of an observation, each with the version label and the suggested status of the whole observation. */
    public void insert(UUID tenantId, UUID checkId, ObservedDates dates) {
        for (DateHint hint : dates.hints()) {
            jdbc.sql("INSERT INTO source_observation_hint (tenant_id, rule_source_check_id, kind, hint_date, quote, start_offset, "
                            + "end_offset, suggested_status, version_key) "
                            + "VALUES (:tenantId, :checkId, :kind, :date, :quote, :start, :end, :status, :versionKey)")
                    .param("tenantId", tenantId).param("checkId", checkId).param("kind", hint.kind().name())
                    .param("date", hint.date()).param("quote", hint.quote()).param("start", hint.startOffset())
                    .param("end", hint.endOffset()).param("status", dates.suggestedStatus() == null ? null : dates.suggestedStatus().name())
                    .param("versionKey", dates.versionKey()).update();
        }
    }

    /**
     * The dates proposed for each of the given rule versions: one entry per observation that stated any, the one that
     * made the draft and each change queued behind it, oldest first. One statement however many versions there are,
     * through the indexes on {@code rule_source_check.rule_version_id} and {@code source_observation_hint.rule_source_check_id}.
     * A version none of whose observations stated a date is absent.
     */
    public Map<UUID, List<DatesProposed>> forRuleVersions(Collection<UUID> ruleVersionIds) {
        if (ruleVersionIds.isEmpty()) {
            return Map.of();
        }
        List<Row> rows = jdbc.sql(FOR_RULE_VERSIONS).param("ids", ruleVersionIds)
                .query((rs, i) -> new Row(rs.getObject("rule_version_id", UUID.class), rs.getObject("check_id", UUID.class),
                        rs.getString("outcome").equals(CheckOutcome.CHANGED_QUEUED.name()),
                        rs.getObject("checked_at", OffsetDateTime.class), rs.getString("source_url"), rs.getString("version_key"),
                        rs.getString("suggested_status") == null ? null : LegalStatus.valueOf(rs.getString("suggested_status")),
                        HintKind.valueOf(rs.getString("kind")), rs.getObject("hint_date", LocalDate.class), rs.getString("quote"),
                        rs.getInt("start_offset"), rs.getInt("end_offset"))).list();
        return rows.stream().collect(Collectors.groupingBy(Row::ruleVersionId, LinkedHashMap::new,
                Collectors.collectingAndThen(Collectors.groupingBy(Row::checkId, LinkedHashMap::new, Collectors.toList()),
                        byCheck -> byCheck.values().stream().map(SourceObservationHintRepository::observation).toList())));
    }

    private static DatesProposed observation(List<Row> rowsOfOneCheck) {
        Row first = rowsOfOneCheck.get(0);
        return new DatesProposed(first.checkId(), first.queued(), first.observedAt(), first.versionKey(), first.suggestedStatus(),
                rowsOfOneCheck.stream().map(Row::proposed).toList());
    }
}
