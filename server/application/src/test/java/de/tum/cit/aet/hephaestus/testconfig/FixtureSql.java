package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.tenancy.TenancyBypass;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.Statement;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import javax.sql.DataSource;
import org.aopalliance.intercept.MethodInterceptor;
import org.jspecify.annotations.Nullable;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.TransactionAwareDataSourceProxy;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.ReflectionUtils;

/** Only prepare or inspect fixture rows here. The entry point under test must select its own organization. */
@TestConfiguration(proxyBeanMethods = false)
public class FixtureSql {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;

    public FixtureSql(JdbcTemplate jdbc, TransactionTemplate transactions) {
        this.jdbc = uninspected(Objects.requireNonNull(jdbc.getDataSource()));
        this.transactions = transactions;
    }

    /**
     * The workspace inspector checks the SQL of the application. A fixture reads and writes rows by their own keys, so
     * the inspector skips the text of its statements and nothing else. It still checks a statement that the application
     * sends while a fixture reads its rows. PostgreSQL applies the row policies to both.
     */
    private static JdbcTemplate uninspected(DataSource pool) {
        var proxy = new ProxyFactory(new JdbcTemplate(new TransactionAwareDataSourceProxy(pool) {
            @Override
            protected Connection getTransactionAwareConnectionProxy(DataSource target) {
                return uninspected(Connection.class, super.getTransactionAwareConnectionProxy(target));
            }
        }));
        proxy.setProxyTargetClass(true);
        // A test builds clients for application code from this source, so it is the inspected one.
        proxy.addAdvice(
                (MethodInterceptor) call -> call.getMethod().getName().equals("getDataSource") ? pool : call.proceed());
        return (JdbcTemplate) proxy.getProxy();
    }

    @SuppressWarnings("ReferenceEquality") // Calling equals on the proxy would enter this handler again.
    private static <T> T uninspected(Class<T> type, T delegate) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxy, method, args) -> {
            if (method.getName().equals("equals")) return proxy == args[0];
            if (method.getName().equals("hashCode")) return System.identityHashCode(proxy);
            try {
                if (args != null && args.length > 0 && args[0] instanceof String) {
                    try (TenancyBypass.Scope _ = TenancyBypass.open("text of a fixture statement")) {
                        return method.invoke(delegate, args);
                    }
                }
                Object result = method.invoke(delegate, args);
                return method.getName().equals("createStatement") && result instanceof Statement statement
                        ? uninspected(Statement.class, statement)
                        : result;
            } catch (InvocationTargetException failure) {
                throw failure.getCause();
            }
        }));
    }

    /** Explicit field injection for fixture statements. Never pass this client to application code. */
    @Target({ElementType.FIELD, ElementType.METHOD, ElementType.PARAMETER})
    @Retention(RetentionPolicy.RUNTIME)
    @Qualifier
    public @interface Rows {}

    public OrganizationContext first() {
        return TestUserConfig.firstOrganization(jdbc);
    }

    private OrganizationContext selected() {
        return OrganizationContext.current().orElseGet(this::first);
    }

    public <T> T read(Function<JdbcTemplate, T> query) {
        return selected().bind().call(() -> Objects.requireNonNull(transactions.execute(status -> query.apply(jdbc))));
    }

    public void write(Consumer<JdbcTemplate> change) {
        selected().bind().run(() -> transactions.executeWithoutResult(status -> change.accept(jdbc)));
    }

    /**
     * Prepares a second workspace in a test that runs in the first one. Nothing may change the workspace of a caller, so
     * this work has a caller of its own: another thread, in the organization and in no workspace.
     */
    public <T> T anotherCaller(Supplier<T> setup) {
        var organization = selected();
        return CompletableFuture.supplyAsync(() -> organization.bind().call(setup::get), Thread::startVirtualThread)
                .join();
    }

    /**
     * The same service for a test of an unbound entry point that also calls it directly, in place of a caller. Each call
     * runs in the organization. A scheduled method is an entry point, so it runs without one. Never pass the result to
     * the code under test.
     */
    @SuppressWarnings("unchecked") // The proxy has the class or the interfaces of the service.
    public <T> T asCaller(T service) {
        var proxy = new ProxyFactory(service);
        proxy.setProxyTargetClass(!Proxy.isProxyClass(service.getClass()));
        proxy.addAdvice((MethodInterceptor) call -> AnnotatedElementUtils.hasAnnotation(
                        AopUtils.getMostSpecificMethod(call.getMethod(), AopUtils.getTargetClass(service)),
                        Scheduled.class)
                ? call.proceed()
                : selected().bind().call(call::proceed));
        return (T) proxy.getProxy();
    }

    /**
     * The same service for a test with more than one workspace. Each call runs in the workspace that its first argument
     * names by id, slug or item, as the request of that address or the job of that workspace runs. A call inside a
     * transaction keeps the workspace of that transaction. Never pass the result to the code under test.
     */
    @SuppressWarnings("unchecked") // The proxy has the class of the service.
    public <T> T asWorkspaceCaller(T service) {
        var proxy = new ProxyFactory(service);
        proxy.setProxyTargetClass(true);
        proxy.addAdvice((MethodInterceptor) call -> {
            if (call.getMethod().getDeclaringClass() == Object.class
                    || call.getArguments().length == 0 // It names no workspace, such as getOrder().
                    || TransactionSynchronizationManager.isActualTransactionActive()) return call.proceed();
            long workspace = switch (Objects.requireNonNull(call.getArguments()[0])) {
                case Long id -> id;
                case ItemRef item -> item.workspaceId();
                case List<?> batch
                when !batch.isEmpty() && batch.getFirst() instanceof ItemRef item -> item.workspaceId();
                case String slug ->
                    read(rows -> Objects.requireNonNull(
                            rows.queryForObject("SELECT id FROM workspace WHERE slug = ?", Long.class, slug)));
                default -> throw new IllegalArgumentException("Name the workspace first: " + call.getMethod());
            };
            return OrganizationJobs.workspace(workspace).call(call::proceed);
        });
        return (T) proxy.getProxy();
    }

    /** Spring starts a test transaction before JUnit invokes the service caller under FirstOrganization. */
    @Bean(defaultCandidate = false)
    PlatformTransactionManager fixtureTransactionManager(PlatformTransactionManager manager) {
        return new PlatformTransactionManager() {
            @Override
            public TransactionStatus getTransaction(@Nullable TransactionDefinition definition) {
                return selected().bind().call(() -> manager.getTransaction(definition));
            }

            @Override
            public void commit(TransactionStatus status) {
                manager.commit(status);
            }

            @Override
            public void rollback(TransactionStatus status) {
                manager.rollback(status);
            }
        };
    }

    // Only the explicit qualifier selects these clients. The application keeps its own Spring JDBC beans.
    @Bean(defaultCandidate = false)
    @Rows
    JdbcTemplate fixtureJdbc() {
        var proxy = new ProxyFactory(jdbc);
        proxy.setProxyTargetClass(true);
        proxy.addAdvice((MethodInterceptor) call -> {
            // Spring initializes the bean before setup creates the first host.
            var method = call.getMethod();
            if (ReflectionUtils.findMethod(JdbcOperations.class, method.getName(), method.getParameterTypes()) == null
                    || TransactionSynchronizationManager.isActualTransactionActive()) return call.proceed();
            return read(connection -> Optional.ofNullable(
                            ReflectionUtils.invokeMethod(call.getMethod(), connection, call.getArguments())))
                    .orElse(null);
        });
        return (JdbcTemplate) proxy.getProxy();
    }

    @Bean(defaultCandidate = false)
    @Rows
    NamedParameterJdbcTemplate fixtureNamed(@Rows JdbcTemplate rows) {
        return new NamedParameterJdbcTemplate(rows);
    }

    @Bean(defaultCandidate = false)
    @Rows
    JdbcClient fixtureClient(@Rows NamedParameterJdbcTemplate rows) {
        return JdbcClient.create(rows);
    }
}
