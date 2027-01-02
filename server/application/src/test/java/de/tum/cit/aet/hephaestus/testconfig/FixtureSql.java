package de.tum.cit.aet.hephaestus.testconfig;

import com.zaxxer.hikari.HikariDataSource;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.tenancy.TenancyBypass;
import jakarta.annotation.PreDestroy;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.Statement;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.aopalliance.intercept.MethodInterceptor;
import org.aopalliance.intercept.MethodInvocation;
import org.jspecify.annotations.Nullable;
import org.springframework.aop.ProxyMethodInvocation;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.aop.support.AopUtils;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.data.repository.Repository;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.TransactionAwareDataSourceProxy;
import org.springframework.jdbc.support.JdbcTransactionManager;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.ReflectionUtils;

/**
 * Only prepare or inspect fixture rows here. The entry point under test must select its own organization.
 *
 * <p>A statement of a {@link Rows} client with no transaction and no workspace bound runs as the owner of the schema,
 * which no row policy limits: a fixture prepares rows of any workspace and account. In a transaction, and with a
 * workspace bound, it runs as the application, and the row policies apply. To prove that a policy refuses a statement
 * without an owner, send it through {@link #read} or {@link #write}, which always run as the application.
 */
@TestConfiguration(proxyBeanMethods = false)
public class FixtureSql {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate transactions;
    private @Nullable HikariDataSource ownerPool;

    public FixtureSql(JdbcTemplate jdbc, TransactionTemplate transactions) {
        this.jdbc = uninspected(Objects.requireNonNull(jdbc.getDataSource()));
        this.transactions = transactions;
    }

    /**
     * The workspace inspector checks the SQL of the application. A fixture reads and writes rows by their own keys, so
     * the inspector skips the text of its statements and nothing else. It still checks a statement that the application
     * sends while a fixture reads its rows.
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

    public <T> T read(Function<JdbcTemplate, @Nullable T> query) {
        return selected().bind().call(() -> transactions.execute(status -> Objects.requireNonNull(query.apply(jdbc))));
    }

    public void write(Consumer<JdbcTemplate> change) {
        selected().bind().run(() -> transactions.executeWithoutResult(status -> change.accept(jdbc)));
    }

    private synchronized HikariDataSource ownerPool() {
        var pool = ownerPool;
        if (pool == null) {
            // A context can have a database of its own.
            String url = Objects.requireNonNull(jdbc.execute((ConnectionCallback<String>)
                    connection -> connection.getMetaData().getURL()));
            var owner = PostgreSQLTestContainer.asOwner(new PostgreSQLTestContainer.TestDatabase(url, "", ""));
            pool = new HikariDataSource();
            pool.setJdbcUrl(owner.jdbcUrl());
            pool.setUsername(owner.username());
            pool.setPassword(owner.password());
            pool.setMaximumPoolSize(4);
            pool.setMinimumIdle(0);
            pool.setIdleTimeout(10_000);
            pool.addDataSourceProperty("options", "-c lock_timeout=5s -c idle_in_transaction_session_timeout=60s");
            ownerPool = pool;
        }
        return pool;
    }

    @PreDestroy
    synchronized void closeOwnerPool() {
        if (ownerPool != null) ownerPool.close();
    }

    /** The setting gives a new row the organization of the test, as a transaction of the application does. */
    private <T> @Nullable T asOwner(Function<JdbcTemplate, @Nullable T> statement) {
        long organization = selected().id();
        var pool = ownerPool();
        var rows = new JdbcTemplate(pool);
        return new TransactionTemplate(new JdbcTransactionManager(pool)).execute(status -> {
            rows.queryForList(
                    "SELECT pg_catalog.set_config('hephaestus.organization_id', ?, true)", Long.toString(organization));
            return statement.apply(rows);
        });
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
     * Transactions of a caller in {@code workspace}, as the request or job of that workspace opens them. Nothing may
     * change the workspace of a transaction, so a test with two workspaces has one of these for each.
     */
    public TransactionTemplate transactionsOf(long workspace) {
        return new TransactionTemplate(Objects.requireNonNull(transactions.getTransactionManager())) {
            @Override
            public <T extends @Nullable Object> T execute(TransactionCallback<T> action) {
                return selected()
                        .bind()
                        .call(() -> OrganizationJobs.workspace(workspace).call(() -> super.execute(action)));
            }
        };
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
     * The same service for a test with more than one workspace. Each call runs in the workspace that its
     * {@code workspaceId} names, or else its first argument by id, slug, item or entity, as the request of that address
     * or the job of that workspace runs. A repository looks for a row that only its own id names in each workspace. A
     * call inside a transaction keeps the workspace of that transaction. If the transaction has none, the call has its
     * own. Never pass the result to the code under test.
     */
    @SuppressWarnings("unchecked") // The proxy has the class of the service.
    public <T> T asWorkspaceCaller(T service) {
        var proxy = new ProxyFactory(service);
        proxy.setProxyTargetClass(true);
        proxy.addAdvice((MethodInterceptor) call -> {
            if (call.getMethod().getDeclaringClass() == Object.class
                    || (TransactionSynchronizationManager.isActualTransactionActive()
                            && OrganizationJobs.bound().isPresent())) return call.proceed();
            if (service instanceof Repository<?, ?>) {
                if (call.getMethod().getName().equals("existsById"))
                    return inEachWorkspace(call).anyMatch(Boolean.TRUE::equals);
                if (call.getMethod().getName().equals("findById"))
                    return inEachWorkspace(call)
                            .filter(found -> ((Optional<?>) found).isPresent())
                            .findFirst()
                            .orElse(Optional.empty());
                if (call.getMethod().getName().equals("findAll") && call.getArguments().length == 0)
                    return inEachWorkspace(call)
                            .flatMap(found -> ((List<?>) found).stream())
                            .toList();
            }
            if (call.getArguments().length == 0) return call.proceed(); // It names no workspace, such as getOrder().
            if (service instanceof Repository<?, ?> && namesNoWorkspace(call)) return call.proceed();
            long workspace = workspaceOf(call);
            return in(workspace, call).orElse(null);
        });
        return (T) proxy.getProxy();
    }

    private Stream<Object> inEachWorkspace(MethodInvocation call) {
        return read(rows -> rows.queryForList("SELECT id FROM workspace ORDER BY id", Long.class)).stream()
                .map(Objects::requireNonNull)
                // A second call of proceed() needs its own copy of the invocation.
                .map(workspace -> in(workspace, ((ProxyMethodInvocation) call).invocableClone())
                        .orElseThrow());
    }

    private Optional<Object> in(long workspace, MethodInvocation call) {
        return selected()
                .bind()
                .call(() -> WorkFixtures.inWorkspace(workspace, () -> {
                    try {
                        return Optional.ofNullable(call.proceed());
                    } catch (RuntimeException | Error failure) {
                        throw failure;
                    } catch (Throwable failure) {
                        throw new IllegalStateException(failure);
                    }
                }));
    }

    /** A query over the organization, such as the workspaces that have a connection of one kind. */
    private static boolean namesNoWorkspace(MethodInvocation call) {
        Object first = call.getArguments()[0];
        return (first instanceof String || first instanceof Number)
                && Arrays.stream(call.getMethod().getParameters())
                        .noneMatch(parameter ->
                                parameter.getName().toLowerCase(Locale.ROOT).contains("workspace"));
    }

    private long workspaceOf(MethodInvocation call) {
        var parameters = call.getMethod().getParameters();
        int named = IntStream.range(0, parameters.length)
                .filter(index -> parameters[index].getName().equals("workspaceId"))
                .findFirst()
                .orElse(0);
        return workspaceOf(call.getArguments()[named]);
    }

    private long workspaceOf(@Nullable Object named) {
        return switch (Objects.requireNonNull(named)) {
            case Long id -> id;
            case ItemRef item -> item.workspaceId();
            case Workspace workspace -> Objects.requireNonNull(workspace.getId());
            case WorkspaceContext context -> Objects.requireNonNull(context.id());
            case Collection<?> batch
            when !batch.isEmpty() -> workspaceOf(batch.iterator().next());
            case String slug ->
                read(rows -> Objects.requireNonNull(
                        rows.queryForObject("SELECT id FROM workspace WHERE slug = ?", Long.class, slug)));
            case Object entity -> {
                var owner = ReflectionUtils.findMethod(entity.getClass(), "getWorkspaceId");
                if (owner == null) owner = ReflectionUtils.findMethod(entity.getClass(), "workspaceId");
                if (owner == null) throw new IllegalArgumentException("Name the workspace first: " + entity);
                yield (Long) Objects.requireNonNull(ReflectionUtils.invokeMethod(owner, entity));
            }
        };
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

    @Bean
    static TestCallers testCallers(ObjectProvider<FixtureSql> fixtures) {
        return new TestCallers(fixtures);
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
            if (OrganizationJobs.bound().isPresent())
                return read(rows ->
                                Optional.ofNullable(ReflectionUtils.invokeMethod(method, rows, call.getArguments())))
                        .orElse(null);
            return asOwner(rows -> ReflectionUtils.invokeMethod(method, rows, call.getArguments()));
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
