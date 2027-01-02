package de.tum.cit.aet.hephaestus.context.connections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ScmIdentityLookup;
import de.tum.cit.aet.hephaestus.context.connections.connection.CheckedConnect;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionAdminService;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionDataErasure;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionDataErasure.Rows;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionStrategies;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionSummaryDTO;
import de.tum.cit.aet.hephaestus.context.connections.connection.ErasureProgress;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectedRepositories;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionProgress;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectableTool;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.ProviderStep;
import de.tum.cit.aet.hephaestus.context.connections.integrations.OpenProviderEvents;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipSearch;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.instance.PublicUsageLink;
import de.tum.cit.aet.hephaestus.organizations.workspaces.instance.WebAppRelease;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MemberAiReadiness;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.MemberReviewScope;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceActivity;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceAiAvailability;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceRoots;
import de.tum.cit.aet.hephaestus.platform.egress.RestoreBarrierHistory;
import de.tum.cit.aet.hephaestus.platform.egress.RestoreHold;
import de.tum.cit.aet.hephaestus.platform.privacy.TestDataOwner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.CommandPublication;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.DataOwner.Owner;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ErasureReplyRemovals;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCatalog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataStores;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PurgedWorkspaceObjects;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.RunningActions;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.SlackDeliveries;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.DatabaseTestUtils;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.TestAsyncConfiguration;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.ConfigurableListableBeanFactory;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.beans.factory.support.BeanDefinitionRegistryPostProcessor;
import org.springframework.beans.factory.support.RootBeanDefinition;
import org.springframework.boot.context.TypeExcludeFilter;
import org.springframework.boot.persistence.autoconfigure.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.context.filter.annotation.TypeExcludeFilters;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.core.type.classreading.MetadataReader;
import org.springframework.core.type.classreading.MetadataReaderFactory;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.ClassUtils;

/**
 * Connections starts with the modules below it, connects a tool and ends that connection, while no module above it and
 * no other folder of Context exists, except the one that exports and erases the rows of Connections.
 *
 * <p>Each stand-in is a question that a module above answers in the server. The start fails when a bean needs exactly
 * one answer and there is none, and also when a module below begins to answer it itself. A bean that takes a list or an
 * optional answer starts without one, so this test does not show that question. {@code ModulithVerificationTest}
 * verifies the declarations. The test profile turns background work off, so what only a background job asks is not here.
 *
 * <p>The test names the packages itself. Connections is a folder of the module Context, so no declaration names the
 * modules of Connections alone, and {@code @ApplicationModuleTest} would start all of Context.
 */
@SpringBootTest
@TypeExcludeFilters(ConnectionsStartsAloneIntegrationTest.OtherModules.class)
@ActiveProfiles("test")
@Import({TestAsyncConfiguration.class, DatabaseTestUtils.class, TestTool.Stored.class})
@Tag("integration")
@ExtendWith(RealAuthIntegrationTest.FirstOrganization.class)
class ConnectionsStartsAloneIntegrationTest {
    private static final String ROOT = "de.tum.cit.aet.hephaestus";
    /** Connections and the modules below it, by their packages. */
    private static final Set<String> STARTED =
            Set.of("accounts", "context.connections", "context.privacy.connections", "organizations", "platform");

    private static final List<Class<?>> ASKED_BY_CONNECTIONS = List.of(
            ConnectedRepositories.class,
            ConnectionProgress.class,
            ConversationContextLocks.class,
            OpenProviderEvents.class,
            RestoreBarrierHistory.class,
            RestoreHold.class);

    private static final List<Class<?>> ASKED_BY_WORKSPACES = List.of(
            MemberAiReadiness.class,
            MembershipSearch.class,
            MemberReviewScope.class,
            WorkspaceActivity.class,
            WorkspaceAiAvailability.class,
            WorkspaceRoots.ToolOrganizations.class);

    private static final List<Class<?>> ASKED_BY_ACCOUNTS = List.of(
            ErasureReplyRemovals.class,
            PurgedWorkspaceObjects.class,
            RunningActions.class,
            ScmIdentityLookup.class,
            SlackDeliveries.class,
            TextErasure.class);

    private static final List<Owner> OWNERS_ASKED_BY_ACCOUNTS = List.of(
            Owner.MENTORING,
            Owner.PLANS,
            Owner.REVIEWS,
            Owner.PRACTICES,
            Owner.WORK,
            Owner.DELIVERY,
            Owner.AI,
            Owner.EVALUATION);

    /** The root package starts too: it holds the security of each request. */
    private static final List<Class<?>> ASKED_BY_THE_ROOT_PACKAGE = List.of(PublicUsageLink.class, WebAppRelease.class);

    private static final List<Class<?>> STAND_INS = Stream.of(
                    ASKED_BY_CONNECTIONS, ASKED_BY_WORKSPACES, ASKED_BY_ACCOUNTS, ASKED_BY_THE_ROOT_PACKAGE)
            .<Class<?>>flatMap(List::stream)
            .toList();

    @Autowired
    private ConfigurableListableBeanFactory beans;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private MembershipService memberships;

    @Autowired
    private ConnectionAdminService admin;

    @Autowired
    private ConnectionStrategies strategies;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private DatabaseTestUtils database;

    @Autowired
    private Erasures erasures;

    @DynamicPropertySource
    static void configureProperties(DynamicPropertyRegistry registry) {
        var application = PostgreSQLTestContainer.application();
        var owner = PostgreSQLTestContainer.owner();
        registry.add("spring.datasource.url", application::jdbcUrl);
        registry.add("spring.datasource.username", application::username);
        registry.add("spring.datasource.password", application::password);
        registry.add("spring.liquibase.user", owner::username);
        registry.add("spring.liquibase.password", owner::password);
        // The test profile turns on every other tool, and a tool that is off asks nothing.
        registry.add("hephaestus.integration.outline.enabled", () -> "true");
    }

    /** The database is shared, and a server without the test tool cannot read the settings of its connection. */
    @AfterEach
    void removeTheConnectionOfTheTestTool() {
        database.cleanDatabase();
    }

    /** Shows a listed package that has no bean here, and a bean of another package that an import brings in. */
    @Test
    void shouldStartExactlyConnectionsAndTheModulesBelowIt() {
        String root = ROOT + ".";
        var started = new TreeSet<String>();
        for (String name : beans.getBeanDefinitionNames()) {
            var type = beans.getType(name, false);
            if (type != null && type.getPackageName().startsWith(root)) {
                String packageName = type.getPackageName().substring(root.length());
                started.add(STARTED.stream()
                        .filter(listed -> within(packageName, listed))
                        .findFirst()
                        .orElse(packageName.split("\\.", 2)[0]));
            }
        }
        started.remove("testconfig");

        assertThat(started).isEqualTo(STARTED);
    }

    @Test
    void shouldScanTheEntitiesAndRepositoriesOfEachModuleThatStarts() {
        var packages = STARTED.stream().map(listed -> ROOT + "." + listed).toList();

        assertThat(ModulesAbove.class.getAnnotation(EntityScan.class).value())
                .containsExactlyInAnyOrderElementsOf(packages);
        assertThat(ModulesAbove.class.getAnnotation(EnableJpaRepositories.class).value())
                .containsExactlyInAnyOrderElementsOf(packages);
    }

    @Test
    void shouldHaveNoStandInThatNoBeanAsksFor() {
        assertThat(Stream.concat(
                        STAND_INS.stream().map(Class::getName),
                        OWNERS_ASKED_BY_ACCOUNTS.stream().map(Owner::name)))
                .filteredOn(name -> beans.getDependentBeans(name).length == 0)
                .isEmpty();
    }

    @Test
    void shouldConnectAToolAndEraseItsDataWhenTheConnectionEnds() {
        long accountId = Objects.requireNonNull(
                accounts.save(AccountFixtures.instanceAdmin("Admin")).getId());
        var workspace = workspaces.save(WorkspaceTestFixtures.activeWorkspace("starts-alone"));
        long workspaceId = Objects.requireNonNull(workspace.getId());
        OrganizationJobs.workspace(workspaceId)
                .run(() -> memberships.createMembership(workspace, accountId, WorkspaceRole.ADMIN));

        var connection = admin.createInlineConnection(
                        workspaceId,
                        TestTool.KIND,
                        new CheckedConnect.Install(
                                new BearerToken("token-of-team-a", null), new TestTool.Settings("team-a")),
                        accountId)
                .connection();

        assertThat(stateOf(connection)).isEqualTo(ConnectionState.ACTIVE);

        admin.disconnect(
                connection,
                accountId,
                Cause.byAccount("DISCONNECT", "ADMIN", accountId, "starts-alone", null),
                strategies.require(TestTool.KIND),
                EntityTagPrecondition.parse(
                        ConnectionSummaryDTO.from(connection).etag()));

        assertThat(stateOf(connection)).isEqualTo(ConnectionState.DISCONNECTED);
        assertThat(erasures.calls())
                .extracting(Erasure::rows, call -> call.connection().connectionId())
                .containsExactly(tuple(Rows.DERIVED, connection.getId()), tuple(Rows.SOURCE, connection.getId()));
    }

    private ConnectionState stateOf(Connection connection) {
        return connections
                .findById(Objects.requireNonNull(connection.getId()))
                .orElseThrow()
                .getState();
    }

    private static boolean within(String packageName, String listed) {
        return packageName.equals(listed) || packageName.startsWith(listed + ".");
    }

    record Erasure(Rows rows, WorkspaceConnectionRef connection) {}

    record Erasures(List<Erasure> calls) {}

    /** Keeps the classes of every other package out of the scan. */
    static final class OtherModules extends TypeExcludeFilter {
        @Override
        public boolean match(MetadataReader type, MetadataReaderFactory types) {
            String packageName =
                    ClassUtils.getPackageName(type.getClassMetadata().getClassName());
            return !packageName.equals(ROOT)
                    && STARTED.stream().noneMatch(listed -> within(packageName.substring(ROOT.length() + 1), listed));
        }

        // Spring's tests compare the filters of two applications, and the base class refuses that.
        @Override
        public boolean equals(@Nullable Object other) {
            return other instanceof OtherModules;
        }

        @Override
        public int hashCode() {
            return OtherModules.class.hashCode();
        }
    }

    /** The filter does not reach entities and repositories, so their packages are named here. */
    @TestConfiguration(proxyBeanMethods = false)
    @EntityScan({
        ROOT + ".context.connections",
        ROOT + ".context.privacy.connections",
        ROOT + ".accounts",
        ROOT + ".platform",
        ROOT + ".organizations"
    })
    @EnableJpaRepositories({
        ROOT + ".context.connections",
        ROOT + ".context.privacy.connections",
        ROOT + ".accounts",
        ROOT + ".platform",
        ROOT + ".organizations"
    })
    static class ModulesAbove {
        /**
         * Ordinary beans instead of bean overrides: when a module that starts here answers the question itself, two
         * beans answer it and the start fails.
         */
        @Bean
        static BeanDefinitionRegistryPostProcessor standIns() {
            return registry -> {
                STAND_INS.forEach(type -> register(registry, type));
                OWNERS_ASKED_BY_ACCOUNTS.forEach(owner -> registry.registerBeanDefinition(
                        owner.name(), new RootBeanDefinition(TestDataOwner.class, () -> TestDataOwner.standIn(owner))));
            };
        }

        private static <T> void register(BeanDefinitionRegistry registry, Class<T> type) {
            registry.registerBeanDefinition(type.getName(), new RootBeanDefinition(type, () -> standIn(type)));
        }

        private static <T> T standIn(Class<T> type) {
            return Mockito.mock(type);
        }

        @Bean
        Erasures erasures() {
            return new Erasures(new CopyOnWriteArrayList<>());
        }

        /** Reviews names the event of its stored commands, and it does not start here. */
        @Bean
        CommandPublication reviewCommand() {
            return new CommandPublication(Object.class);
        }

        /** The folder of the inbox registers these stores as rows of Connections, and it does not start here. */
        @Bean
        PersonDataCatalog.ConnectionStores inboxStores() {
            return new InboxStores();
        }

        /** Connections refuses to start with a tool whose data nobody erases, so this answers for every tool. */
        @Bean
        ConnectionDataErasure derivedRows(Erasures erasures) {
            return new RecordedErasure(Rows.DERIVED, erasures);
        }

        @Bean
        ConnectionDataErasure sourceRows(Erasures erasures) {
            return new RecordedErasure(Rows.SOURCE, erasures);
        }

        @Bean
        ConnectableTool testTool() {
            return new ConnectableTool(TestTool.KIND, true);
        }

        @Bean
        ConnectionStrategy testToolStrategy() {
            return new ConnectionStrategy() {
                @Override
                public IntegrationKind kind() {
                    return TestTool.KIND;
                }

                @Override
                public ConnectInitiation initiate(InitiateRequest request) {
                    throw new UnsupportedOperationException("This test connects with a token that it checked itself");
                }

                @Override
                public Set<ProviderStep> stepsAfterDisconnect(boolean appInstallation) {
                    return Set.of();
                }
            };
        }
    }

    @PersonDataStores({"provider_event", "provider_event_replay", "provider_event_closure"})
    private static final class InboxStores implements PersonDataCatalog.ConnectionStores {
        @Override
        public List<PersonDataContributor> contributors() {
            return List.of(store("provider_event"), store("provider_event_replay"), store("provider_event_closure"));
        }

        private static PersonDataContributor store(String name) {
            var store = Mockito.mock(PersonDataCatalog.Store.class);
            Mockito.when(store.store()).thenReturn(name);
            return store;
        }
    }

    private record RecordedErasure(Rows rows, Erasures erasures) implements ConnectionDataErasure {
        @Override
        public boolean covers(IntegrationKind kind) {
            return true;
        }

        @Override
        public Set<Erased> erases(IntegrationKind kind) {
            return Set.of();
        }

        @Override
        public Set<Kept> keeps(IntegrationKind kind) {
            return Set.of();
        }

        @Override
        public ErasureProgress erase(WorkspaceConnectionRef connection) {
            erasures.calls().add(new Erasure(rows, connection));
            return ErasureProgress.DONE;
        }
    }
}
