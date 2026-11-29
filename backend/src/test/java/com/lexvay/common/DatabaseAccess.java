package com.lexvay.common;

import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import javax.sql.DataSource;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DelegatingDataSource;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * Database access that the service's own role does not have since SEC-5, for the tests that must prove what a trigger or a
 * policy does, or arrange rows no endpoint can write. Both clients bind the current tenant as the service does, so row-level
 * security applies to them as it does to the service. (They are not {@code JdbcClient} beans: a second one would switch off
 * Spring Boot's own.)
 *
 * <ul>
 *   <li>{@link #owner()}: the schema owner, which holds every privilege, so the immutability triggers are all that stands in
 *       the way of an UPDATE or DELETE.</li>
 *   <li>{@link #definer()}: the owner acting as {@code lexvay_definer}, the role that owns the SECURITY DEFINER functions: what
 *       those functions may read and write, and nothing more.</li>
 * </ul>
 */
public class DatabaseAccess {

    private final JdbcClient owner = JdbcClient.create(new TenantAwareDataSource(ownerDataSource()));
    private final JdbcClient definer = JdbcClient.create(new TenantAwareDataSource(new DelegatingDataSource(ownerDataSource()) {
        @Override
        public Connection getConnection() throws SQLException {
            Connection connection = super.getConnection();
            try (Statement statement = connection.createStatement()) {
                statement.execute("SET ROLE lexvay_definer");
            } catch (SQLException e) {
                connection.close();
                throw e;
            }
            return connection;
        }
    }));

    public JdbcClient owner() {
        return owner;
    }

    public JdbcClient definer() {
        return definer;
    }

    private static DataSource ownerDataSource() {
        return new DriverManagerDataSource(AbstractDatabaseTest.jdbcUrl(), AbstractDatabaseTest.OWNER_USER, AbstractDatabaseTest.OWNER_PASSWORD);
    }
}
