package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.context.connections.TestTool;
import de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceCleanupDispatcher;
import de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceCleanupMetrics;
import de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceCleanups;
import de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceOperationOwnerRepository;
import de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceOperationRepository;
import de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceOperations;
import de.tum.cit.aet.hephaestus.context.connections.cleanup.ProviderResourceOwners;
import de.tum.cit.aet.hephaestus.context.connections.cleanup.RequestingConnection;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectedRepositories;
import de.tum.cit.aet.hephaestus.context.connections.integrations.HeldResourcesFixture;
import de.tum.cit.aet.hephaestus.context.connections.integrations.InstanceWebhooks;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderResourceAdapter;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceProviderAccounts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.platform.jobs.locks.ClusterLock;
import de.tum.cit.aet.hephaestus.platform.runtime.RestoreHold;
import de.tum.cit.aet.hephaestus.platform.security.PublicApiUrls;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.StoredGauges;
import de.tum.cit.aet.hephaestus.testconfig.GaugeFixtures;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.persistence.EntityManager;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import org.springframework.aop.framework.ProxyFactory;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.context.ApplicationContext;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.AnnotationTransactionAttributeSource;
import org.springframework.transaction.interceptor.TransactionInterceptor;

/**
 * The services that request and run a provider removal, on the database of the test but with its own adapter and clock.
 * Their events only go to {@link #published}, so a removal runs only when the test dispatches it.
 */
public final class ProviderResourceCleanupServices {
    public final ConnectionResources resources;
    public final ProviderResourceOperations operations;
    public final ProviderResourceAdoption adoption;
    public final ProviderResourceRegistrations registrations;
    public final ProviderResourceCleanups cleanups;
    public final List<Object> published = new CopyOnWriteArrayList<>();
    private final ApplicationContext beans;
    private final EntityManager entities;
    private final Clock clock;

    public ProviderResourceCleanupServices(
            ApplicationContext beans,
            EntityManager entities,
            PublicApiUrls urls,
            Function<ConnectionResources, ProviderResourceAdapter> adapter,
            InstanceWebhooks providerChanges,
            Clock clock) {
        this.beans = beans;
        this.entities = entities;
        this.clock = clock;
        var connections = beans.getBean(ConnectionRepository.class);
        var webhooks = beans.getBean(ConnectionWebhooks.class);
        var rows = beans.getBean(ProviderResourceOperationRepository.class);
        var references = beans.getBean(ProviderResourceOperationOwnerRepository.class);
        var owners = beans.getBean(ProviderResourceOwners.class);
        var organization = beans.getBean(ConnectionsOfOrganization.class);
        resources = ConnectionResourcesFixture.resources(
                connections,
                organization,
                webhooks,
                beans.getBean(CredentialReader.class),
                HeldResourcesFixture.ofEachKind(urls));
        var adapters = new StaticListableBeanFactory();
        adapters.addBean("adapter", adapter.apply(resources));
        operations = transactional(withEntities(new ProviderResourceOperations(
                rows,
                references,
                owners,
                adapters.getBeanProvider(ProviderResourceAdapter.class),
                published::add,
                clock)));
        cleanups = transactional(withEntities(
                new ProviderResourceCleanups(rows, references, owners, operations, published::add, clock)));
        adoption = transactional(new ProviderResourceAdoption(
                connections, organization, resources, operations, beans.getBean(WorkspaceSummaryQuery.class)));
        registrations = transactional(withEntities(new ProviderResourceRegistrations(
                connections,
                webhooks,
                resources,
                adoption,
                operations,
                new ConnectionCleanupRequests(
                        connections, organization, resources, operations, cleanups, beans.getBean(EndingTokens.class)),
                providerChanges)));
    }

    public ProviderResourceCleanupDispatcher dispatcher(InstanceWebhooks providerChanges, MeterRegistry metrics) {
        return dispatcher(providerChanges, beans.getBean(RestoreHold.class), metrics);
    }

    public ProviderResourceCleanupDispatcher dispatcher(
            InstanceWebhooks providerChanges, RestoreHold restoreHold, MeterRegistry metrics) {
        return withEntities(new ProviderResourceCleanupDispatcher(
                beans.getBean(ProviderResourceOperationRepository.class),
                beans.getBean(ProviderResourceOwners.class),
                operations,
                cleanups,
                providerChanges,
                restoreHold,
                beans.getBean(EndingTokens.class),
                beans.getBean(PlatformTransactionManager.class),
                clock,
                new ProviderResourceCleanupMetrics(
                        beans.getBean(ProviderResourceOperationRepository.class),
                        new StoredGauges(metrics, clock, GaugeFixtures.organizations()),
                        metrics,
                        TestTool.tools())));
    }

    /** The registrar of the application publishes its removals, and then the application sends them before the test does. */
    public WebhookRegistrar registrar() {
        return new WebhookRegistrar(
                beans.getBean(ConnectionService.class),
                resources,
                registrations,
                beans.getBean(ConnectionWebhooks.class),
                beans.getBean(WorkspaceProviderAccounts.class),
                beans.getBean(Workspaces.class),
                beans.getBean(ConnectedRepositories.class),
                beans.getBean(ConnectionProblemService.class),
                beans.getBean(ClusterLock.class),
                clock);
    }

    public static RequestingConnection requesting(Connection connection) {
        return ConnectionCleanupRequests.requesting(connection);
    }

    /** The application does not build these services, so the transactions that their methods declare open here. */
    @SuppressWarnings("unchecked") // A class proxy of T is a T.
    private <T> T transactional(T target) {
        var transactions = new TransactionInterceptor();
        transactions.setTransactionManager(beans.getBean(PlatformTransactionManager.class));
        transactions.setTransactionAttributeSource(new AnnotationTransactionAttributeSource());
        var proxy = new ProxyFactory(target);
        proxy.addAdvice(transactions);
        return (T) proxy.getProxy();
    }

    private <T> T withEntities(T service) {
        ReflectionTestUtils.setField(service, "entityManager", entities);
        return service;
    }
}
