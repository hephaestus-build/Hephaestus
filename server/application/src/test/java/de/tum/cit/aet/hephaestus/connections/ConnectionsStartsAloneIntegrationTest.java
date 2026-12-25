package de.tum.cit.aet.hephaestus.connections;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountCapturedWorkExport;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountConversationExport;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountFeedbackExport;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountMentoringPlanExport;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountPersonalContextExport;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountPersonalGoalExport;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountPrivateReviewExport;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountTeamMessageExport;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.NotificationPreferencesExportQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.ScmIdentityLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasureReplyRemovals;
import de.tum.cit.aet.hephaestus.connections.connection.CheckedConnect;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectedRepositories;
import de.tum.cit.aet.hephaestus.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionAdminService;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionDataErasure;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionDataErasure.Rows;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionStrategies;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionSummaryDTO;
import de.tum.cit.aet.hephaestus.connections.inbox.ProcessedEventListener;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectableTool;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.connections.provider.DisconnectEffects.ProviderStep;
import de.tum.cit.aet.hephaestus.connections.provider.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.connections.provider.github.GitHubGraphQlModel;
import de.tum.cit.aet.hephaestus.connections.provider.github.WorkspaceSetup;
import de.tum.cit.aet.hephaestus.connections.provider.gitlab.GitLabGraphQlModel;
import de.tum.cit.aet.hephaestus.platform.egress.InstanceWebhooks;
import de.tum.cit.aet.hephaestus.platform.egress.ProviderChangesQuery;
import de.tum.cit.aet.hephaestus.platform.egress.RestoreBarrierHistory;
import de.tum.cit.aet.hephaestus.platform.egress.SilentModeQuery;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.testconfig.AccountFixtures;
import de.tum.cit.aet.hephaestus.testconfig.DatabaseTestUtils;
import de.tum.cit.aet.hephaestus.testconfig.IsolatedTests;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.TestAsyncConfiguration;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.MembershipSearch;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.instance.OperatorStatementQuery;
import de.tum.cit.aet.hephaestus.workspaces.instance.PublicActivityPolicy;
import de.tum.cit.aet.hephaestus.workspaces.instance.PublicUsageLink;
import de.tum.cit.aet.hephaestus.workspaces.instance.WebAppRelease;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.CitedTeamVersions;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.TeamStandingItems;
import de.tum.cit.aet.hephaestus.workspaces.project.spi.TeamWorkReads;
import de.tum.cit.aet.hephaestus.workspaces.spi.ContentAudienceGuard;
import de.tum.cit.aet.hephaestus.workspaces.spi.MemberAiReadiness;
import de.tum.cit.aet.hephaestus.workspaces.spi.NewWorkspaceBudgets;
import de.tum.cit.aet.hephaestus.workspaces.spi.RepositoryReadersProvider;
import de.tum.cit.aet.hephaestus.workspaces.spi.ReviewRepositoryScope;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamDecisionReferences;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamReviewSetupPractices;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceAiAvailability;
import java.util.ArrayDeque;
import java.util.Arrays;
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
import org.junit.jupiter.api.parallel.ResourceLock;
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
import org.springframework.modulith.ApplicationModule;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.util.ClassUtils;
import reactor.core.publisher.Mono;
import tools.jackson.databind.json.JsonMapper;

/**
 * Connections starts with the modules that it declares, connects a tool and ends that connection, while no module above
 * it exists.
 *
 * <p>Each stand-in is a question that a module above answers in the server. The start fails when a bean needs exactly
 * one answer and there is none, and also when a module below begins to answer it itself. A bean that takes a list or an
 * optional answer starts without one, so this test does not show that question. {@code ModulithVerificationTest}
 * verifies the declarations. The test profile turns background work off, so what only a background job asks is not here.
 *
 * <p>The test reads the declarations itself. {@code @ApplicationModuleTest} would first build a model of every class of
 * the server and keep it until the JVM ends.
 */
@SpringBootTest
@TypeExcludeFilters(ConnectionsStartsAloneIntegrationTest.OtherModules.class)
@ActiveProfiles("test")
@Import({TestAsyncConfiguration.class, DatabaseTestUtils.class, TestTool.Stored.class})
@Tag("integration")
@ResourceLock(providers = IsolatedTests.class)
class ConnectionsStartsAloneIntegrationTest {
    private static final String ROOT = "de.tum.cit.aet.hephaestus";
    private static final Set<String> MODULES = withItsDeclaredModules("connections");

    private static final List<Class<?>> ASKED_BY_CONNECTIONS = List.of(
            ConnectedRepositories.class,
            ConversationContextLocks.class,
            GitHubGraphQlModel.class,
            GitLabGraphQlModel.class,
            WorkspaceSetup.class,
            InstanceWebhooks.class,
            ProcessedEventListener.class,
            ProviderChangesQuery.class,
            RestoreBarrierHistory.class,
            SilentModeQuery.class);

    private static final List<Class<?>> ASKED_BY_WORKSPACES = List.of(
            CitedTeamVersions.class,
            ContentAudienceGuard.class,
            MemberAiReadiness.class,
            MembershipSearch.class,
            NewWorkspaceBudgets.class,
            OperatorStatementQuery.class,
            PublicActivityPolicy.class,
            RepositoryReadersProvider.Observations.class,
            ReviewRepositoryScope.class,
            TeamDecisionReferences.class,
            TeamReviewSetupPractices.class,
            TeamStandingItems.class,
            TeamWorkReads.class,
            WorkspaceAiAvailability.class);

    private static final List<Class<?>> ASKED_BY_ACCOUNTS = List.of(
            AccountCapturedWorkExport.class,
            AccountConversationExport.class,
            AccountFeedbackExport.class,
            AccountMentoringPlanExport.class,
            AccountPersonalContextExport.class,
            AccountPersonalGoalExport.class,
            AccountPrivateReviewExport.class,
            AccountTeamMessageExport.class,
            ErasureReplyRemovals.class,
            NotificationPreferencesExportQuery.class,
            ScmIdentityLookup.class);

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

    /** Shows a declared module that has no bean here, and a bean of another module that an import brings in. */
    @Test
    void shouldStartExactlyTheModulesThatConnectionsDeclares() {
        String root = ROOT + ".";
        var started = new TreeSet<String>();
        for (String name : beans.getBeanDefinitionNames()) {
            var type = beans.getType(name, false);
            if (type != null && type.getPackageName().startsWith(root)) {
                started.add(type.getPackageName().substring(root.length()).split("\\.", 2)[0]);
            }
        }
        started.remove("testconfig");

        assertThat(started).isEqualTo(MODULES);
    }

    @Test
    void shouldScanTheEntitiesAndRepositoriesOfEachModuleThatStarts() {
        var packages = MODULES.stream().map(module -> ROOT + "." + module).toList();

        assertThat(ModulesAbove.class.getAnnotation(EntityScan.class).value())
                .containsExactlyInAnyOrderElementsOf(packages);
        assertThat(ModulesAbove.class.getAnnotation(EnableJpaRepositories.class).value())
                .containsExactlyInAnyOrderElementsOf(packages);
    }

    @Test
    void shouldHaveNoStandInThatNoBeanAsksFor() {
        assertThat(STAND_INS)
                .filteredOn(type -> beans.getDependentBeans(type.getName()).length == 0)
                .isEmpty();
    }

    @Test
    void shouldConnectAToolAndEraseItsDataWhenTheConnectionEnds() {
        long accountId = Objects.requireNonNull(
                accounts.save(AccountFixtures.instanceAdmin("Admin")).getId());
        long workspaceId = Objects.requireNonNull(workspaces
                .save(WorkspaceTestFixtures.activeWorkspace("starts-alone"))
                .getId());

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

    /** The module and each module that its {@code package-info} names, and those that they name in turn. */
    private static Set<String> withItsDeclaredModules(String module) {
        var found = new TreeSet<String>();
        var open = new ArrayDeque<>(List.of(module));
        while (!open.isEmpty()) {
            String next = open.remove();
            if (found.add(next)) {
                Arrays.stream(declarationOf(next).allowedDependencies())
                        .map(dependency -> dependency.split("::", 2)[0])
                        .forEach(open::add);
            }
        }
        return found;
    }

    private static ApplicationModule declarationOf(String module) {
        try {
            return Objects.requireNonNull(
                    Class.forName(ROOT + "." + module + ".package-info").getAnnotation(ApplicationModule.class));
        } catch (ClassNotFoundException missing) {
            throw new AssertionError("The module " + module + " declares nothing", missing);
        }
    }

    record Erasure(Rows rows, WorkspaceConnectionRef connection) {}

    record Erasures(List<Erasure> calls) {}

    /** Keeps the classes of every module that Connections does not declare out of the scan. */
    static final class OtherModules extends TypeExcludeFilter {
        @Override
        public boolean match(MetadataReader type, MetadataReaderFactory types) {
            String packageName =
                    ClassUtils.getPackageName(type.getClassMetadata().getClassName());
            return !packageName.equals(ROOT)
                    && !MODULES.contains(
                            packageName.substring(ROOT.length() + 1).split("\\.", 2)[0]);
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
    @EntityScan({ROOT + ".connections", ROOT + ".accounts", ROOT + ".platform", ROOT + ".workspaces"})
    @EnableJpaRepositories({ROOT + ".connections", ROOT + ".accounts", ROOT + ".platform", ROOT + ".workspaces"})
    static class ModulesAbove {
        /**
         * Ordinary beans instead of bean overrides: when a module that starts here answers the question itself, two
         * beans answer it and the start fails.
         */
        @Bean
        static BeanDefinitionRegistryPostProcessor standIns() {
            return registry -> STAND_INS.forEach(type -> register(registry, type));
        }

        private static <T> void register(BeanDefinitionRegistry registry, Class<T> type) {
            registry.registerBeanDefinition(type.getName(), new RootBeanDefinition(type, () -> standIn(type)));
        }

        private static <T> T standIn(Class<T> type) {
            T standIn = Mockito.mock(type);
            // Each GraphQL client is built from the answers of its model, so these cannot be empty.
            if (standIn instanceof GitHubGraphQlModel model) {
                Mockito.when(model.documents()).thenReturn(name -> Mono.empty());
                Mockito.when(model.mapper()).thenReturn(new JsonMapper());
            }
            if (standIn instanceof GitLabGraphQlModel model)
                Mockito.when(model.documents()).thenReturn(name -> Mono.empty());
            return standIn;
        }

        @Bean
        Erasures erasures() {
            return new Erasures(new CopyOnWriteArrayList<>());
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
        public void erase(WorkspaceConnectionRef connection) {
            erasures.calls().add(new Erasure(rows, connection));
        }
    }
}
