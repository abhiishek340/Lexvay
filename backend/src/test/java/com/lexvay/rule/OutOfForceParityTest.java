package com.lexvay.rule;

import static org.assertj.core.api.Assertions.assertThat;

import com.lexvay.common.AbstractDatabaseTest;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * "Out of force" is one rule in two forms, the SQL the reopening runs ({@link RuleVersionRepository#OUT_OF_FORCE}, the negation of
 * what the selection of the rule in force asks) and {@link LegalPosition#outOfForce} that decides whether to run it. Every status
 * with an end date before, on, after the day and without one gives the same answer in both, and the end is exclusive.
 */
class OutOfForceParityTest extends AbstractDatabaseTest {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 28);

    @Autowired JdbcClient jdbc;

    @Test
    void theSqlAndJavaFormsAgreeForEveryStatusAndEndDate() {
        List<LocalDate> ends = new ArrayList<>();
        ends.add(null);
        ends.add(TODAY.minusDays(1));
        ends.add(TODAY);
        ends.add(TODAY.plusDays(1));
        StringBuilder values = new StringBuilder();
        for (LegalStatus status : LegalStatus.values()) {
            for (LocalDate end : ends) {
                values.append(values.isEmpty() ? "" : ", ").append("('").append(status.name()).append("', ")
                        .append(end == null ? "CAST(NULL AS date)" : "DATE '" + end + "'").append(")");
            }
        }

        List<Map<String, Object>> rows = jdbc.sql("SELECT rv.legal_status, rv.effective_to, " + RuleVersionRepository.OUT_OF_FORCE
                + " AS out_of_force FROM (VALUES " + values + ") AS rv(legal_status, effective_to)").param("asOf", TODAY).query().listOfRows();

        assertThat(rows).hasSize(LegalStatus.values().length * ends.size());
        for (Map<String, Object> row : rows) {
            java.sql.Date end = (java.sql.Date) row.get("effective_to");
            LegalPosition position = new LegalPosition(LegalStatus.valueOf((String) row.get("legal_status")), null, end == null ? null : end.toLocalDate(),
                    null, null, end == null ? null : "A basis");
            assertThat(position.outOfForce(TODAY)).as(position.toString()).isEqualTo(row.get("out_of_force"));
        }
        assertThat(new LegalPosition(LegalStatus.IN_FORCE, null, TODAY, null, null, "A basis").outOfForce(TODAY)).as("the end date is exclusive").isTrue();
        assertThat(new LegalPosition(LegalStatus.IN_FORCE, null, TODAY.plusDays(1), null, null, "A basis").outOfForce(TODAY)).isFalse();
        assertThat(new LegalPosition(LegalStatus.FINAL_NOT_EFFECTIVE, null, null, null, null, null).outOfForce(TODAY)).isFalse();
        assertThat(new LegalPosition(LegalStatus.UNKNOWN, null, null, null, null, null).outOfForce(TODAY)).isTrue();
    }
}
