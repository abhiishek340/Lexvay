package com.lexvay.common;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicLong;
import javax.sql.DataSource;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.datasource.DelegatingDataSource;

/**
 * Counts connection checkouts so a test can state how many connections a request used, and the statements prepared on
 * them, so a test can state that a feature added no query. Import {@link Config} on a test class to wrap the application's
 * data source.
 */
public class CountingDataSource extends DelegatingDataSource {

    private final AtomicLong checkouts = new AtomicLong();
    private final AtomicLong statements = new AtomicLong();

    CountingDataSource(DataSource target) {
        super(target);
    }

    public long checkouts() {
        return checkouts.get();
    }

    /** Statements prepared or created on connections this data source handed out, including the application's own session setup. */
    public long statements() {
        return statements.get();
    }

    @Override
    public Connection getConnection() throws SQLException {
        checkouts.incrementAndGet();
        Connection connection = super.getConnection();
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[] {Connection.class},
                (proxy, method, args) -> {
                    if (method.getName().startsWith("prepare") || method.getName().equals("createStatement")) {
                        statements.incrementAndGet();
                    }
                    try {
                        return method.invoke(connection, args);
                    } catch (InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    @TestConfiguration
    public static class Config {
        @Bean
        static BeanPostProcessor countingDataSource() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String beanName) {
                    return beanName.equals("dataSource") ? new CountingDataSource((DataSource) bean) : bean;
                }
            };
        }
    }
}
