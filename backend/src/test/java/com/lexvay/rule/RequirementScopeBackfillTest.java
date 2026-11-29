package com.lexvay.rule;

import static org.assertj.core.api.Assertions.assertThat;

import com.lexvay.common.AbstractDatabaseTest;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;

/**
 * Flyway applies every migration before the application starts, so no test can load rows and then migrate. This test runs the backfill
 * statement of V042 itself, read from the migration file, against a temporary table named {@code requirement} (which shadows the real
 * one for this connection only), as {@link RequirementOrdinalBackfillTest} does for V012.
 */
class RequirementScopeBackfillTest extends AbstractDatabaseTest {

    private static final String MIGRATION = "db/migration/V042__requirement_scope.sql";

    @Autowired DataSource dataSource;

    private static String backfillStatement() throws Exception {
        String sql = new String(new ClassPathResource(MIGRATION).getInputStream().readAllBytes(), StandardCharsets.UTF_8);
        int start = sql.indexOf("UPDATE requirement");
        assertThat(start).as("backfill statement in " + MIGRATION).isNotNegative();
        return sql.substring(start, sql.indexOf(';', start));
    }

    @Test
    void everyRequirementBeforeLaw3BecomesProgramEducationWithTheMigrationAsItsBasis() throws Exception {
        List<String> rows = new ArrayList<>();
        try (Connection connection = dataSource.getConnection(); Statement st = connection.createStatement()) {
            st.execute("CREATE TEMPORARY TABLE requirement (ref text PRIMARY KEY, scope text, scope_basis text)");
            try {
                // Rows of an approved rule version and of an unapproved one look the same to the migration; a person's setting is kept.
                st.execute("INSERT INTO requirement (ref) VALUES ('UT-1'), ('UT-2'), ('CO-1')");
                st.execute("INSERT INTO requirement (ref, scope, scope_basis) VALUES ('NV-1', 'POST_DEGREE', 'Set by a person')");

                assertThat(st.executeUpdate(backfillStatement())).isEqualTo(3);

                try (ResultSet rs = st.executeQuery("SELECT ref || ' ' || scope || ' ' || scope_basis FROM requirement ORDER BY ref")) {
                    while (rs.next()) {
                        rows.add(rs.getString(1));
                    }
                }
            } finally {
                // The connection goes back to the pool: leave no table that shadows the real one.
                st.execute("DROP TABLE pg_temp.requirement");
            }
        }
        String basis = "Set by migration: every requirement before LAW-3 was treated as program education";
        assertThat(rows).containsExactly("CO-1 PROGRAM_EDUCATION " + basis, "NV-1 POST_DEGREE Set by a person",
                "UT-1 PROGRAM_EDUCATION " + basis, "UT-2 PROGRAM_EDUCATION " + basis);
    }

    @Test
    void theColumnsAcceptOnlyTheFourScopesAndANonBlankCitation() throws Exception {
        try (Connection connection = dataSource.getConnection(); Statement st = connection.createStatement()) {
            try (ResultSet rs = st.executeQuery("SELECT pg_get_constraintdef(oid) FROM pg_constraint "
                    + "WHERE conrelid = 'requirement'::regclass AND contype = 'c' AND pg_get_constraintdef(oid) LIKE '%scope%' ORDER BY 1")) {
                List<String> definitions = new ArrayList<>();
                while (rs.next()) {
                    definitions.add(rs.getString(1));
                }
                assertThat(definitions).hasSize(2);
                assertThat(String.join(" ", definitions)).contains("PROGRAM_EDUCATION", "APPLICANT_CONDITION", "POST_DEGREE", "OUTSIDE_EVIDENCE_SCOPE",
                        "btrim(scope_basis)");
            }
        }
    }
}
