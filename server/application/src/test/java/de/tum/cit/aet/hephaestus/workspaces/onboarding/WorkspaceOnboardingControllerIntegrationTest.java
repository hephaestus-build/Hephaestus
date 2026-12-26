package de.tum.cit.aet.hephaestus.workspaces.onboarding;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.aimodels.catalog.DataHandlingFacts;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmConnectionRepository;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmDataOperator;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModel;
import de.tum.cit.aet.hephaestus.aimodels.catalog.LlmModelRepository;
import de.tum.cit.aet.hephaestus.aimodels.config.WorkspaceModelAssignment;
import de.tum.cit.aet.hephaestus.aimodels.config.WorkspaceModelAssignmentRepository;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewSettingsFixtures;
import de.tum.cit.aet.hephaestus.testconfig.LlmCatalogTestFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.item.Item;
import de.tum.cit.aet.hephaestus.work.item.ItemRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.workspaces.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeMode;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeRepository;
import de.tum.cit.aet.hephaestus.workspaces.settings.ReviewScopeRepositoryRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.AiRefusalReason;
import de.tum.cit.aet.hephaestus.workspaces.spi.DataHandlingTier;
import de.tum.cit.aet.hephaestus.workspaces.spi.MemberAiPreferences;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.awaitility.Awaitility;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class WorkspaceOnboardingControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String MEMBER = "mock-jwt-token-for-test-user";
    private static final String OWNER = "mock-jwt-token-for-admin-user";

    @Autowired
    private WebTestClient client;

    @Autowired
    private MembershipRepository members;

    @Autowired
    private AccountRepository choices;

    @Autowired
    private WorkspaceOnboardingSettingsRepository settings;

    @Autowired
    private MemberAiPreferences preferences;

    @Autowired
    private LlmConnectionRepository connections;

    @Autowired
    private LlmModelRepository models;

    @Autowired
    private WorkspaceModelAssignmentRepository bindings;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private ReviewScopeRepositoryRepository reviewTargets;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private ItemRepository items;

    @Autowired
    private ConnectionRepository sourceConnections;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private PlatformTransactionManager transactionManager;

    @Autowired
    private JdbcTemplate jdbc;

    private Workspace workspace(String slug, User member) {
        var workspace = createWorkspace(slug, "Engineering", slug, AccountType.ORG, persistUser("owner-" + slug));
        ensureOwnerMembership(workspace);
        ensureMembership(workspace, member, Membership.WorkspaceRole.MEMBER);
        return workspace;
    }

    private WorkspaceOnboardingDTO choose(String slug, String value) {
        return Objects.requireNonNull(client.put()
                .uri("/workspaces/{slug}/onboarding/me/ai-choice", slug)
                .headers(headers -> headers.setBearerAuth(MEMBER))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("choice", value, "wordingVersion", "2026-12-23"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(WorkspaceOnboardingDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private Workspace workspaceWithReaderRole(String slug, Membership.WorkspaceRole role) {
        var workspace = createWorkspace(slug, "Engineering", slug, AccountType.ORG, persistUser("owner-" + slug));
        ensureMembership(workspace, persistUser("testuser"), role);
        return workspace;
    }

    private WebTestClient.ResponseSpec readOnboarding(Workspace workspace) {
        return client.get()
                .uri("/workspaces/{slug}/onboarding/me", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(MEMBER))
                .exchange();
    }

    @Test
    void shouldReportSetupOpenWhenWorkspaceHasNoActiveSourceControl() {
        var workspace = workspaceWithReaderRole("onboarding-empty", Membership.WorkspaceRole.ADMIN);
        workspace.setAdminPasskeyRequired(true);
        workspaces.saveAndFlush(workspace);

        readOnboarding(workspace)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.needsSetup")
                .isEqualTo(false)
                .jsonPath("$.workspaceSetupOpen")
                .isEqualTo(true);
    }

    @Test
    void shouldReportSetupOpenWhenActiveProviderHasNoMonitoredRepository() {
        var workspace = workspaceWithReaderRole("onboarding-gitlab", Membership.WorkspaceRole.ADMIN);
        connectActivitySource(workspace, ensureGitLabProvider());

        readOnboarding(workspace)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.workspaceSetupOpen")
                .isEqualTo(true);
    }

    @Test
    void shouldFollowSelectedRepositoryScopeWhenMonitoringAlreadyExists() {
        var workspace = workspaceWithReaderRole("onboarding-selected", Membership.WorkspaceRole.ADMIN);
        var provider = ensureGitHubProvider();
        connectActivitySource(workspace, provider);
        ReviewSettingsFixtures.select(workspace.getId(), ReviewScopeMode.SELECTED, ReviewScopeMode.ALL);
        var repository = new Repository();
        var now = Instant.now();
        repository.setNativeId(workspace.getId());
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repository.setName("example");
        repository.setNameWithOwner(workspace.getAccountLogin() + "/example");
        repository.setHtmlUrl(provider.getServerUrl() + "/" + repository.getNameWithOwner());
        repository.setPushedAt(now);
        repository.setCreatedAt(now);
        repository.setUpdatedAt(now);
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository = repositories.saveAndFlush(repository);
        var monitor = monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                workspace, repository.getNameWithOwner(), repository.getNativeId()));
        var item = new Item();
        item.setWorkspaceId(workspace.getId());
        item.setKind(ScmItemEvents.REPOSITORY);
        item.setSourceId(repository.getId());
        item.setCreatedAt(now);
        items.saveAndFlush(item);

        readOnboarding(workspace)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.workspaceSetupOpen")
                .isEqualTo(true);

        reviewTargets.saveAndFlush(new ReviewScopeRepository(workspace.getId(), monitor.getId(), List.of("main")));

        readOnboarding(workspace)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.workspaceSetupOpen")
                .isEqualTo(false);
    }

    @Test
    void shouldReportSetupOpenWhenTheConnectionEndedAndItsRepositoriesRemain() {
        var workspace = workspaceWithReaderRole("onboarding-disconnected", Membership.WorkspaceRole.ADMIN);
        connectActivitySource(workspace, ensureGitHubProvider());
        monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                workspace, workspace.getAccountLogin() + "/example", workspace.getId()));
        readOnboarding(workspace)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.workspaceSetupOpen")
                .isEqualTo(false);

        var connection = sourceConnections
                .findActive(workspace.getId(), IntegrationKind.GITHUB)
                .orElseThrow();
        ConnectionFixtures.end(connectionLifecycle, connection);

        // This transition erases no monitored repository, so only the connection decides here.
        assertThat(sourceConnections.findActive(workspace.getId(), IntegrationKind.GITHUB))
                .isEmpty();
        assertThat(monitors.findByWorkspaceId(workspace.getId())).hasSize(1);
        readOnboarding(workspace)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.workspaceSetupOpen")
                .isEqualTo(true);
    }

    @Test
    void shouldOmitWorkspaceSetupWhenReaderIsMember() {
        var workspace = workspaceWithReaderRole("onboarding-member", Membership.WorkspaceRole.MEMBER);

        readOnboarding(workspace)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.workspaceSetupOpen")
                .doesNotHaveJsonPath();
    }

    @Test
    void shouldReturnNotFoundWhenWorkspaceAdminReadsAnotherWorkspace() {
        workspaceWithReaderRole("onboarding-admin-owns", Membership.WorkspaceRole.ADMIN);
        var other = createWorkspace(
                "onboarding-other", "Other", "onboarding-other", AccountType.ORG, persistUser("unrelated-owner"));

        readOnboarding(other).expectStatus().isNotFound().expectBody(Void.class);
    }

    @Test
    void shouldReportSetupClosedWhenActiveProviderHasARepositoryInScope() {
        var workspace = workspaceWithReaderRole("onboarding-complete", Membership.WorkspaceRole.OWNER);
        connectActivitySource(workspace, ensureGitHubProvider());
        monitors.saveAndFlush(WorkspaceTestFixtures.repositoryMonitor(
                workspace, workspace.getAccountLogin() + "/example", workspace.getId()));

        readOnboarding(workspace)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.workspaceSetupOpen")
                .isEqualTo(false);
    }

    @Test
    void shouldSaveTheChoiceOnceForEveryWorkspaceOfTheAuthenticatedMember() {
        var user = persistUser("testuser");
        var first = workspace("onboarding-one", user);
        var second = workspace("onboarding-two", user);
        var result = choose(first.getWorkspaceSlug(), "NO_AI");
        assertThat(result.aiChoice()).isEqualTo(AiChoice.NO_AI);
        assertThat(result.needsSetup()).isFalse();
        assertThat(choices.findById(accountId(user)))
                .get()
                .extracting(Account::getAiChoice, Account::getAiChoiceWording)
                .containsExactly(AiChoice.NO_AI, "2026-12-23");
        // Answering is not finishing a workspace's setup; neither workspace gets a setup row.
        assertThat(members.findByWorkspace_IdAndId_AccountId(first.getId(), accountId(user)))
                .get()
                .extracting(Membership::getOnboardingSeenRevision)
                .isNull();
        assertThat(members.findByWorkspace_IdAndId_AccountId(second.getId(), accountId(user)))
                .get()
                .extracting(Membership::getOnboardingSeenRevision)
                .isNull();
        assertThat(preferences.forDeveloper(accountId(user)).permitsAi()).isFalse();
        assertThat(workspaceMembershipRepository.findByWorkspace_IdAndId_AccountId(first.getId(), accountId(user)))
                .isPresent();

        // The account endpoint reads and writes the same answer without a workspace.
        client.get()
                .uri("/user/ai-choice")
                .headers(headers -> headers.setBearerAuth(MEMBER))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.choice")
                .isEqualTo("NO_AI")
                .jsonPath("$.updatedAt")
                .exists();
        client.put()
                .uri("/user/ai-choice")
                .headers(headers -> headers.setBearerAuth(MEMBER))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("choice", "IN_HOUSE_ONLY", "wordingVersion", "2026-12-24"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.choice")
                .isEqualTo("IN_HOUSE_ONLY");
        assertThat(choices.findById(accountId(user)))
                .get()
                .extracting(Account::getAiChoiceWording)
                .as("the settings page showed another version of the wording")
                .isEqualTo("2026-12-24");
        client.get()
                .uri("/workspaces/{slug}/onboarding/me", second.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(MEMBER))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.aiChoice")
                .isEqualTo("IN_HOUSE_ONLY");
        assertThat(preferences.forDeveloper(accountId(user)).permitsAi()).isTrue();
    }

    /** #7445: a page from before the version can still save No AI, and the account then holds no version. */
    @Test
    void shouldKeepNoWordingVersionWhenThePageNamesNone() {
        var user = persistUser("testuser");
        for (Map<String, String> body :
                List.of(Map.of("choice", "CLOUD", "wordingVersion", "2026-12-23"), Map.of("choice", "NO_AI"))) {
            client.put()
                    .uri("/user/ai-choice")
                    .headers(headers -> headers.setBearerAuth(MEMBER))
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(body)
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody(Void.class);
        }
        assertThat(choices.findById(accountId(user)))
                .get()
                .extracting(Account::getAiChoice, Account::getAiChoiceWording)
                .containsExactly(AiChoice.NO_AI, null);
    }

    @Test
    void shouldRefuseAWordingVersionThatIsNoDate() {
        var user = persistUser("testuser");
        String slug = workspace("onboarding-wording", user).getWorkspaceSlug();
        for (String uri : List.of("/user/ai-choice", "/workspaces/" + slug + "/onboarding/me/ai-choice")) {
            for (Map<String, String> body : List.of(
                    Map.of("choice", "CLOUD", "wordingVersion", ""),
                    Map.of("choice", "CLOUD", "wordingVersion", "latest"),
                    Map.of("choice", "CLOUD", "wordingVersion", "2026-12-23".repeat(4)))) {
                client.put()
                        .uri(uri)
                        .headers(headers -> headers.setBearerAuth(MEMBER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .bodyValue(body)
                        .exchange()
                        .expectStatus()
                        .isBadRequest()
                        .expectBody(Void.class);
            }
        }
        assertThat(choices.findById(accountId(user)))
                .get()
                .extracting(Account::getAiChoice)
                .isNull();
    }

    @Test
    void shouldAnswerNotFoundToAnAuthenticatedNonMemberReaderOfAPublicWorkspace() {
        persistUser("testuser");
        var workspace = createWorkspace(
                "onboarding-public", "Public", "public", AccountType.ORG, persistUser("unrelated-owner"));
        client.get()
                .uri("/workspaces/{slug}/onboarding/me", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(MEMBER))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        client.put()
                .uri("/workspaces/{slug}/onboarding/me/ai-choice", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(MEMBER))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("choice", "NO_AI", "wordingVersion", "2026-12-23"))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void shouldReservePolicyChangesForWorkspaceOwners() {
        var workspace = workspace("onboarding-owner-only", persistUser("testuser"));
        client.put()
                .uri("/workspaces/{slug}/onboarding/settings", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(MEMBER))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new WorkspaceOnboardingSettingsDTO(true, 0, List.of()))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        assertThat(settings.findByWorkspaceId(workspace.getId())).isEmpty();
    }

    @Test
    void shouldLetAWorkspaceAdminReadButNotChangeTheSettings() {
        var admin = persistUser("testuser");
        var workspace = createWorkspace(
                "onboarding-admin-reads",
                "Engineering",
                "onboarding-admin-reads",
                AccountType.ORG,
                persistUser("owner-onboarding-admin-reads"));
        ensureOwnerMembership(workspace);
        ensureMembership(workspace, admin, Membership.WorkspaceRole.ADMIN);
        client.get()
                .uri("/workspaces/{slug}/onboarding/settings", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(MEMBER))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.enabled")
                .isEqualTo(false);
        client.put()
                .uri("/workspaces/{slug}/onboarding/settings", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(MEMBER))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new WorkspaceOnboardingSettingsDTO(true, 0, List.of()))
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    @Test
    void shouldStoreEnablingAndHidingTheSetupPage() {
        var user = persistUser("testuser");
        var workspace = workspace("onboarding-policy", user);
        var policy = configure(workspace, new WorkspaceOnboardingSettingsDTO(true, 0, List.of()));
        assertThat(settings.findByWorkspaceId(workspace.getId()))
                .get()
                .extracting(WorkspaceOnboardingSettings::isEnabled)
                .isEqualTo(true);
        client.get()
                .uri("/workspaces/{slug}/onboarding/me", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(MEMBER))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.needsSetup")
                .isEqualTo(true);

        configure(workspace, new WorkspaceOnboardingSettingsDTO(false, policy.revision(), List.of()));

        assertThat(settings.findByWorkspaceId(workspace.getId()))
                .get()
                .extracting(WorkspaceOnboardingSettings::isEnabled)
                .isEqualTo(false);
        client.get()
                .uri("/workspaces/{slug}/onboarding/settings", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(OWNER))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.enabled")
                .isEqualTo(false);
    }

    private WorkspaceOnboardingSettingsDTO configure(Workspace workspace, WorkspaceOnboardingSettingsDTO change) {
        return Objects.requireNonNull(client.put()
                .uri("/workspaces/{slug}/onboarding/settings", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(OWNER))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(change)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(WorkspaceOnboardingSettingsDTO.class)
                .returnResult()
                .getResponseBody());
    }

    @Test
    void shouldNotShowSetupWhenAMemberDismissesAPageThatIsOff() {
        var user = persistUser("testuser");
        var workspace = workspace("onboarding-off-dismiss", user);

        client.put()
                .uri("/workspaces/{slug}/onboarding/me/dismissal", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(MEMBER))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.needsSetup")
                .isEqualTo(false);

        assertThat(members.findByWorkspace_IdAndId_AccountId(workspace.getId(), accountId(user)))
                .get()
                .extracting(Membership::getOnboardingSeenRevision)
                .isNull();
    }

    @Test
    void shouldNotCompleteSetupWithoutSavingAChoice() {
        var user = persistUser("testuser");
        var workspace = workspace("onboarding-dismiss", user);
        var policy = new WorkspaceOnboardingSettings();
        policy.setWorkspace(workspace);
        policy.setEnabled(true);
        settings.saveAndFlush(policy);
        client.put()
                .uri("/workspaces/{slug}/onboarding/me/dismissal", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(MEMBER))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.needsSetup")
                .isEqualTo(false)
                .jsonPath("$.aiChoice")
                .doesNotExist();
        var member = members.findByWorkspace_IdAndId_AccountId(workspace.getId(), accountId(user))
                .orElseThrow();
        assertThat(member.getOnboardingSeenRevision()).isEqualTo(policy.getRevision());
        assertThat(choices.findById(accountId(user)))
                .get()
                .extracting(Account::getAiChoice)
                .isNull();
    }

    @Test
    void shouldKeepGetStartedHiddenForOneMemberInOneWorkspace() {
        var user = persistUser("testuser");
        var first = workspace("get-started-one", user);
        var second = workspace("get-started-two", user);
        var other = persistUser("get-started-other");
        ensureMembership(first, other, Membership.WorkspaceRole.MEMBER);

        updateGetStarted(first, true);
        var hiddenAt = getStartedHiddenAt(first, user);
        updateGetStarted(first, true);

        assertThat(hiddenAt).isNotNull();
        assertThat(getStartedHiddenAt(first, user)).isEqualTo(hiddenAt);
        assertThat(getStartedHiddenAt(first, other)).isNull();
        assertThat(state(second.getWorkspaceSlug()).getStartedHidden()).isFalse();

        updateGetStarted(first, false);
        updateGetStarted(first, false);

        assertThat(getStartedHiddenAt(first, user)).isNull();
    }

    @Test
    void shouldHideGetStartedAfterAnotherDeviceShowedItAtTheSameTime() throws Exception {
        var user = persistUser("testuser");
        var workspace = workspace("get-started-race", user);
        updateGetStarted(workspace, true);

        assertThat(hideWhileTheRowChanges(workspace, user, member -> member.setGetStartedHidden(false)))
                .isEqualTo(200);
        assertThat(getStartedHiddenAt(workspace, user)).isNotNull();
    }

    @Test
    void shouldRefuseToHideGetStartedWhenTheMembershipEndsAtTheSameTime() throws Exception {
        var user = persistUser("testuser");
        var workspace = workspace("get-started-ended", user);

        assertThat(hideWhileTheRowChanges(workspace, user, member -> member.setLeftAt(Instant.now())))
                .isEqualTo(403);
        assertThat(getStartedHiddenAt(workspace, user)).isNull();
    }

    /** The status of a hide that waits for the row while {@code change} commits. */
    private int hideWhileTheRowChanges(Workspace workspace, User user, Consumer<Membership> change) throws Exception {
        long accountId = accountId(user);
        try (var executor = Executors.newVirtualThreadPerTaskExecutor()) {
            var hiding = Objects.requireNonNull(new TransactionTemplate(transactionManager).execute(status -> {
                var member =
                        members.lockMembership(workspace.getId(), accountId).orElseThrow();
                int holder = Objects.requireNonNull(jdbc.queryForObject("SELECT pg_backend_pid()", Integer.class));
                var waiting = executor.submit(() -> client.put()
                        .uri("/workspaces/{slug}/onboarding/me/get-started", workspace.getWorkspaceSlug())
                        .headers(headers -> headers.setBearerAuth(MEMBER))
                        .contentType(MediaType.APPLICATION_JSON)
                        .bodyValue(Map.of("hidden", true))
                        .exchange()
                        .expectBody(Void.class)
                        .returnResult()
                        .getStatus()
                        .value());
                Awaitility.await().atMost(20, TimeUnit.SECONDS).until(() -> {
                    jdbc.execute("SELECT pg_stat_clear_snapshot()");
                    return Boolean.TRUE.equals(jdbc.queryForObject(
                            "SELECT EXISTS (SELECT FROM pg_stat_activity WHERE ? = ANY(pg_blocking_pids(pid)))",
                            Boolean.class,
                            holder));
                });
                change.accept(member);
                return waiting;
            }));
            return hiding.get(30, TimeUnit.SECONDS);
        }
    }

    /** Hides or shows Get started, and reads the same answer back, as another device does. */
    private void updateGetStarted(Workspace workspace, boolean hidden) {
        client.put()
                .uri("/workspaces/{slug}/onboarding/me/get-started", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(MEMBER))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("hidden", hidden))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.getStartedHidden")
                .isEqualTo(hidden);
        assertThat(state(workspace.getWorkspaceSlug()).getStartedHidden()).isEqualTo(hidden);
    }

    private @Nullable Instant getStartedHiddenAt(Workspace workspace, User user) {
        return members.findByWorkspace_IdAndId_AccountId(workspace.getId(), accountId(user))
                .orElseThrow()
                .getGetStartedHiddenAt();
    }

    @Test
    void shouldRefuseToHideGetStartedWithoutAnAnswerOrAMembership() {
        var user = persistUser("testuser");
        var workspace = workspace("get-started-refused", user);
        client.put()
                .uri("/workspaces/{slug}/onboarding/me/get-started", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(MEMBER))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of())
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        assertThat(getStartedHiddenAt(workspace, user)).isNull();

        var foreign = createWorkspace(
                "get-started-foreign", "Public", "public", AccountType.ORG, persistUser("get-started-owner"));
        client.put()
                .uri("/workspaces/{slug}/onboarding/me/get-started", foreign.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(MEMBER))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("hidden", true))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    private WorkspaceOnboardingDTO state(String slug) {
        return Objects.requireNonNull(client.get()
                .uri("/workspaces/{slug}/onboarding/me", slug)
                .headers(headers -> headers.setBearerAuth(MEMBER))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(WorkspaceOnboardingDTO.class)
                .returnResult()
                .getResponseBody());
    }

    /** An enabled Hephaestus binding of a fresh model in {@code tier}; an in-house model declares its own operator. */
    private WorkspaceModelAssignment bindConversation(Workspace workspace, DataHandlingTier tier) {
        String slug = workspace.getWorkspaceSlug() + "-" + tier.name().toLowerCase(Locale.ROOT);
        var connection = connections.save(LlmCatalogTestFixtures.connection(slug));
        LlmModel model = LlmCatalogTestFixtures.model(connection, slug, "ask-model");
        if (tier == DataHandlingTier.IN_HOUSE) {
            model.setDataHandling(DataHandlingFacts.of(LlmDataOperator.OWN_ORGANISATION, null));
        } else if (tier == DataHandlingTier.CLOUD) {
            model.setDataHandling(DataHandlingFacts.of(LlmDataOperator.PROVIDER, null));
        }
        WorkspaceModelAssignment binding = LlmCatalogTestFixtures.conversationBinding(workspace, models.save(model));
        binding.setDataHandlingTier(tier);
        return bindings.saveAndFlush(binding);
    }

    @ParameterizedTest
    @EnumSource(
            value = DataHandlingTier.class,
            names = {"IN_HOUSE", "CLOUD"})
    void shouldFollowBindingAndModelAvailabilityInEveryChosenTier(DataHandlingTier tier) {
        var workspace = workspace(
                "onboarding-ask-states-" + tier.name().toLowerCase(Locale.ROOT).replace('_', '-'),
                persistUser("testuser"));
        var binding = bindConversation(workspace, tier);
        assertThat(state(workspace.getWorkspaceSlug()).conversationRefusal())
                .isEqualTo(AiRefusalReason.CHOICE_REQUIRED);
        var initial =
                choose(workspace.getWorkspaceSlug(), tier == DataHandlingTier.IN_HOUSE ? "IN_HOUSE_ONLY" : "CLOUD");
        assertThat(initial.conversationRefusal()).isNull();

        binding.setEnabled(false);
        bindings.saveAndFlush(binding);
        assertThat(state(workspace.getWorkspaceSlug()).conversationRefusal()).isEqualTo(AiRefusalReason.UNAVAILABLE);

        binding.setEnabled(true);
        bindings.saveAndFlush(binding);
        assertThat(state(workspace.getWorkspaceSlug()).conversationRefusal()).isNull();

        var model = Objects.requireNonNull(binding.getInstanceModel());
        model.setEnabled(false);
        models.saveAndFlush(model);
        assertThat(state(workspace.getWorkspaceSlug()).conversationRefusal()).isEqualTo(AiRefusalReason.UNAVAILABLE);

        model.setEnabled(true);
        models.saveAndFlush(model);
        assertThat(state(workspace.getWorkspaceSlug()).conversationRefusal()).isNull();

        bindings.delete(binding);
        bindings.flush();
        assertThat(state(workspace.getWorkspaceSlug()).conversationRefusal()).isEqualTo(AiRefusalReason.UNAVAILABLE);
    }

    @Test
    void shouldNotAskForAChoiceWhenTheOnlyConversationModelHasNoDeclaredTier() {
        var workspace = workspace("onboarding-ask-undeclared", persistUser("testuser"));
        bindConversation(workspace, DataHandlingTier.UNDECLARED);

        assertThat(state(workspace.getWorkspaceSlug()).conversationRefusal()).isEqualTo(AiRefusalReason.UNAVAILABLE);
        assertThat(choose(workspace.getWorkspaceSlug(), "NO_AI").conversationRefusal())
                .isEqualTo(AiRefusalReason.NO_AI);
        assertThat(choose(workspace.getWorkspaceSlug(), "CLOUD").conversationRefusal())
                .isEqualTo(AiRefusalReason.UNAVAILABLE);
    }

    @Test
    void shouldReportThatHephaestusAnswersWhenAModelFitsTheMembersAiChoice() {
        var workspace = workspace("onboarding-ask-ready", persistUser("testuser"));
        bindConversation(workspace, DataHandlingTier.IN_HOUSE);

        assertThat(choose(workspace.getWorkspaceSlug(), "IN_HOUSE_ONLY").conversationRefusal())
                .isNull();
    }

    @Test
    void shouldReportThatHephaestusIsUnavailableWhenTheWorkspaceHasNoHephaestusModel() {
        var workspace = workspace("onboarding-ask-none", persistUser("testuser"));

        assertThat(state(workspace.getWorkspaceSlug()).conversationRefusal()).isEqualTo(AiRefusalReason.UNAVAILABLE);
        assertThat(choose(workspace.getWorkspaceSlug(), "NO_AI").conversationRefusal())
                .isEqualTo(AiRefusalReason.NO_AI);
    }

    @Test
    void shouldReportThatHephaestusIsUnavailableWhenNoModelFitsTheMembersAiChoice() {
        var workspace = workspace("onboarding-ask-mismatch", persistUser("testuser"));
        bindConversation(workspace, DataHandlingTier.UNDECLARED);

        assertThat(choose(workspace.getWorkspaceSlug(), "IN_HOUSE_ONLY").conversationRefusal())
                .isEqualTo(AiRefusalReason.UNAVAILABLE);
    }
}
