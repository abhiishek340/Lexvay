package com.lexvay.rules;

import static org.assertj.core.api.Assertions.assertThat;

import com.lexvay.common.AbstractDatabaseTest;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * Product rule 5 after SEC-5 (D-793): the service's database role holds no privilege to change what the triggers keep
 * append-only, so a compromised service cannot even reach the trigger, let alone switch it off. The tables are read from
 * the catalogue, never listed here: every table with a row trigger of {@code forbid_change()} or
 * {@code restrict_update_to_columns()}. A migration that adds an immutable table and forgets to call
 * {@code seal_append_only_tables} fails this test.
 */
class Rule5_AppendOnlyPrivilegesTest extends AbstractDatabaseTest {

    private static final String UPDATE = "UPDATE";

    @Autowired JdbcClient jdbc;

    /** What the triggers of one table say: which commands they forbid and which columns an UPDATE may still change. */
    record AppendOnly(String table, boolean updateForbidden, boolean deleteForbidden, Set<String> updatableColumns) {
        @Override
        public String toString() {
            return table;
        }
    }

    private static final String TRIGGERS = """
            SELECT c.relname AS tbl, p.proname AS fn, tg.tgtype AS type, encode(tg.tgargs, 'escape') AS args
            FROM pg_trigger tg
            JOIN pg_proc p ON p.oid = tg.tgfoid
            JOIN pg_class c ON c.oid = tg.tgrelid
            WHERE NOT tg.tgisinternal AND tg.tgenabled <> 'D' AND c.relnamespace = 'public'::regnamespace
              AND p.proname IN ('forbid_change', 'restrict_update_to_columns')
            ORDER BY c.relname""";

    static List<AppendOnly> appendOnlyTables() {
        var jdbc = JdbcClient.create(new DriverManagerDataSource(jdbcUrl(), OWNER_USER, OWNER_PASSWORD));
        var byTable = new TreeMap<String, boolean[]>();
        var columns = new TreeMap<String, Set<String>>();
        for (var row : jdbc.sql(TRIGGERS).query().listOfRows()) {
            String table = (String) row.get("tbl");
            int type = (Integer) row.get("type");
            boolean[] flags = byTable.computeIfAbsent(table, t -> new boolean[2]);
            boolean updates = (type & 16) != 0;
            boolean deletes = (type & 8) != 0;
            if (row.get("fn").equals("forbid_change")) {
                flags[0] |= updates;
                flags[1] |= deletes;
            } else if (updates) {
                columns.computeIfAbsent(table, t -> new TreeSet<>())
                        .addAll(Arrays.stream(((String) row.get("args")).split("\\\\000")).filter(c -> !c.isEmpty()).toList());
            }
        }
        var tables = new TreeSet<>(byTable.keySet());
        tables.addAll(columns.keySet());
        return tables.stream().map(t -> new AppendOnly(t, byTable.containsKey(t) && byTable.get(t)[0], byTable.containsKey(t) && byTable.get(t)[1],
                columns.getOrDefault(t, Set.of()))).toList();
    }

    static Stream<AppendOnly> tables() {
        return appendOnlyTables().stream();
    }

    private boolean tablePrivilege(String table, String privilege) {
        return jdbc.sql("SELECT has_table_privilege(:role, :table, :privilege)").param("role", APP_USER).param("table", "public." + table)
                .param("privilege", privilege).query(Boolean.class).single();
    }

    private boolean columnPrivilege(String table, String column) {
        return jdbc.sql("SELECT has_column_privilege(:role, :table, :column, 'UPDATE')").param("role", APP_USER).param("table", "public." + table)
                .param("column", column).query(Boolean.class).single();
    }

    @Test
    void theCatalogueListsTheAppendOnlyTables() {
        assertThat(appendOnlyTables()).extracting(AppendOnly::table).contains("audit_log", "audit_seal", "document", "document_page", "llm_call",
                "determination", "rule_version", "academic_proposal", "user_setup_token", "rule_source_check");
        assertThat(appendOnlyTables()).hasSizeGreaterThan(30);
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("tables")
    void theServiceCannotUpdateDeleteOrTruncate(AppendOnly t) {
        assertThat(tablePrivilege(t.table(), "SELECT")).as("it still reads").isTrue();
        assertThat(tablePrivilege(t.table(), "INSERT")).as("it still appends").isTrue();
        assertThat(tablePrivilege(t.table(), "TRUNCATE")).as("TRUNCATE").isFalse();
        if (t.deleteForbidden()) {
            assertThat(tablePrivilege(t.table(), "DELETE")).as("DELETE").isFalse();
        }
        if (t.updateForbidden() || !t.updatableColumns().isEmpty()) {
            assertThat(tablePrivilege(t.table(), UPDATE)).as("UPDATE on the whole table").isFalse();
            for (String column : jdbc.sql("SELECT column_name FROM information_schema.columns WHERE table_schema = 'public' AND table_name = :t")
                    .param("t", t.table()).query(String.class).list()) {
                boolean allowed = !t.updateForbidden() && t.updatableColumns().contains(column);
                assertThat(columnPrivilege(t.table(), column)).as("UPDATE of %s.%s", t.table(), column).isEqualTo(allowed);
            }
        }
    }

    @Test
    void theHistoryOfMigrationsIsReadOnlyToTheService() {
        assertThat(tablePrivilege("flyway_schema_history", "SELECT")).isTrue();
        for (String privilege : List.of("INSERT", UPDATE, "DELETE", "TRUNCATE")) {
            assertThat(tablePrivilege("flyway_schema_history", privilege)).as(privilege).isFalse();
        }
    }

    @Test
    void theHelperThatSealsTablesIsNotTheServicesToCall() {
        assertThat(jdbc.sql("SELECT has_function_privilege(:role, 'seal_append_only_tables(name)', 'EXECUTE')").param("role", APP_USER)
                .query(Boolean.class).single()).isFalse();
    }
}
