package de.tum.cit.aet.hephaestus.platform.tenancy;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.sql.Statement;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.jdbc.datasource.DelegatingDataSource;

/** Inspect SQL where the application pool receives it, including JDBC outside the persistence context. */
final class WorkspaceConnections implements BeanPostProcessor {
    private volatile @Nullable WorkspaceStatementInspector inspector;

    @Override
    public Object postProcessAfterInitialization(Object bean, String name) {
        // The pool starts before Hibernate can supply the table mappings. Liquibase has a separate pool.
        if (bean instanceof WorkspaceStatementInspector check) inspector = check;
        if (bean instanceof DataSource pool && name.equals("dataSource")) return new CheckedPool(pool);
        return bean;
    }

    private final class CheckedPool extends DelegatingDataSource {
        CheckedPool(DataSource pool) {
            super(pool);
        }

        @Override
        public Connection getConnection() throws SQLException {
            return checked(Connection.class, super.getConnection());
        }

        @Override
        public Connection getConnection(String username, String password) throws SQLException {
            return checked(Connection.class, super.getConnection(username, password));
        }
    }

    @SuppressWarnings("ReferenceEquality") // Calling equals on the proxy would enter this handler again.
    private <T> T checked(Class<T> type, T delegate) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxy, method, args) -> {
            String name = method.getName();
            if (name.equals("equals")) return proxy == args[0];
            if (name.equals("hashCode")) return System.identityHashCode(proxy);
            if (args != null
                    && args.length > 0
                    && args[0] instanceof String sql
                    && (name.startsWith("prepare") || name.startsWith("execute") || name.equals("addBatch"))) {
                var check = inspector;
                if (check != null && check.ready() && !configuresLockWait(sql)) check.inspect(sql);
            }
            Object result = invoke(delegate, method, args);
            // Prepared statements carry their SQL at preparation. Plain statements supply it per execution.
            if (name.equals("createStatement") && result instanceof Statement statement)
                return checked(Statement.class, statement);
            return result;
        }));
    }

    // These pool operations touch no table. Match the entire command so a second statement cannot follow.
    private static boolean configuresLockWait(String sql) {
        return switch (sql) {
            case "SET lock_timeout = 0",
                    "SET LOCAL lock_timeout TO DEFAULT",
                    "SET LOCAL lock_timeout = 0",
                    "SET LOCAL lock_timeout = '30s'",
                    "RESET lock_timeout" -> true;
            default -> false;
        };
    }

    private static @Nullable Object invoke(Object target, Method method, Object @Nullable [] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException failure) {
            throw failure.getCause();
        }
    }
}
