package de.tum.cit.aet.hephaestus.testconfig;

import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import org.aopalliance.intercept.MethodInterceptor;
import org.jspecify.annotations.Nullable;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcOperations;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.simple.JdbcClient;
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
        this.jdbc = jdbc;
        this.transactions = transactions;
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
