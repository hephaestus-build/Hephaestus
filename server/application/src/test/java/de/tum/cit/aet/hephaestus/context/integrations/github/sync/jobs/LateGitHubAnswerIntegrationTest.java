package de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.ConnectedRepositoryFixtures.connectedRepository;
import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.listing.GitHubRepositoryPagesFixture.answer;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.endsWith;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionEndedException;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle.Cause;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ErasedScmPeople;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUserRepository;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubConnectionStrategy;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.GitHubUserProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.dto.GitHubUserDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubTimelineRecorder;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.listing.GitHubReads;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.GitHubGraphQlConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHIssueCommentConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHOrganization;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHOrganizationMemberConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHOrganizationMemberEdge;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHOrganizationMemberRole;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPageInfo;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequestConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequestReviewConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequestReviewThreadConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequestState;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHTeam;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHTeamConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHTeamMemberConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHTeamMemberEdge;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHTeamMemberRole;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHTeamPrivacy;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHUser;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.GitHubIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.GitHubIssueCommentSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.label.GitHubLabelProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.label.GitHubLabelSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.label.Label;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.label.LabelRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.GitHubOrganizationProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.GitHubOrganizationSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.Organization;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationMembershipRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.GitHubClosingIssueClient;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.GitHubPullRequestPages;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.GitHubPullRequestProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.GitHubPullRequestSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.GitHubPullRequestReviewProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.GitHubPullRequestReviewSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewcomment.GitHubPullRequestReviewCommentSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.GitHubTeamProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.GitHubTeamSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.TeamRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.team.membership.TeamMembershipRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.ServiceWorkspace;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.math.BigInteger;
import java.net.URI;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.graphql.client.ClientGraphQlResponse;
import org.springframework.graphql.client.ClientResponseField;
import org.springframework.graphql.client.GraphQlClient.RequestSpec;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import reactor.core.publisher.Mono;

/**
 * GitHub answers after the workspace disconnected or replaced its token. Another workspace still monitors the repository, so its row is still
 * there and only the connection can refuse the answer.
 */
class LateGitHubAnswerIntegrationTest extends BaseIntegrationTest implements ServiceWorkspace {
    private static final int NUMBER = 42;

    @Autowired
    private GitHubTimelineRecorder timelineRecorder;

    @Autowired
    private ApplicationContext context;

    @Autowired
    private SourceWrites sourceWrites;

    @Autowired
    private ConnectionLifecycle connectionLifecycle;

    @Autowired
    private GitHubConnectionStrategy strategy;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private ConnectedRepositoryRepository monitors;

    @Autowired
    private PullRequestRepository pullRequests;

    @Autowired
    private LabelRepository labels;

    @Autowired
    private OrganizationRepository organizations;

    @Autowired
    private OrganizationMembershipRepository members;

    @Autowired
    private TeamRepository teams;

    @Autowired
    private CredentialBundleConverter credentials;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private PlatformTransactionManager transactions;

    private final GitHubGraphQlClientProvider clients = mock(GitHubGraphQlClientProvider.class);
    private final HttpGraphQlClient client = mock(HttpGraphQlClient.class);
    private GitHubPullRequestSyncService sync;
    private Repository repository;
    private long workspaceId;

    @Override
    public long serviceWorkspaceId() {
        return workspaceId;
    }

    @BeforeEach
    void repositoryOfTwoWorkspaces() {
        repository = mirror();
        workspaceId = workspaceMonitoring(repository);
        workspaceMonitoring(repository);
        lenient().when(clients.forScope(eq(workspaceId), any())).thenReturn(client);
        lenient().when(clients.getRateLimitRemaining(workspaceId)).thenReturn(5000);
        // The probe for updates gets no usable answer, so the sync reads the page.
        lenient().when(client.documentName(anyString())).thenAnswer(invocation -> mock(RequestSpec.class));
        var properties = context.getBean(GitHubSyncProperties.class);
        var coordinator = context.getBean(GitHubGraphQlSyncCoordinator.class);
        var reads = reads();
        sync = new GitHubPullRequestSyncService(
                repositories,
                pullRequests,
                clients,
                context.getBean(GitHubPullRequestProcessor.class),
                timelineRecorder,
                new GitHubClosingIssueClient(reads),
                new GitHubPullRequestPages(
                        context.getBean(GitHubPullRequestProcessor.class),
                        timelineRecorder,
                        new GitHubClosingIssueClient(reads),
                        context.getBean(GitHubIssueCommentProcessor.class),
                        mock(GitHubIssueCommentSyncService.class),
                        mock(GitHubPullRequestReviewProcessor.class),
                        mock(GitHubPullRequestReviewSyncService.class),
                        mock(GitHubPullRequestReviewCommentSyncService.class),
                        pullRequests,
                        sourceWrites,
                        context.getBean(GitHubExceptionClassifier.class)),
                sourceWrites,
                properties,
                context.getBean(SyncSchedulerProperties.class),
                context.getBean(GitHubExceptionClassifier.class),
                coordinator,
                reads);
    }

    @Test
    void shouldStoreThePullRequestWhileTheWorkspaceIsConnected() {
        answerPageAfter(() -> {});

        sync.syncForRepository(workspaceId, repositoryId(), null, null);

        assertThat(pullRequests.findByRepositoryIdAndNumber(repositoryId(), NUMBER))
                .isPresent();
    }

    @Test
    void shouldStoreNoPullRequestPageWhenTheWorkspaceDisconnectsDuringTheRead() {
        answerPageAfter(this::disconnect);

        assertThatThrownBy(() -> sync.syncForRepository(workspaceId, repositoryId(), null, null))
                .isInstanceOf(ConnectionEndedException.class);

        assertNothingStored();
    }

    @Test
    void shouldStoreNoRefreshedPullRequestWhenTheWorkspaceDisconnectsDuringTheRead() {
        when(content.read(any(), eq("GetPullRequestByNumber"), any(), any())).thenAnswer(call -> {
            disconnect();
            return new GitHubContent.Data("""
                    {"repository":{"pullRequest":{"number":%d,"id":"PR_1","fullDatabaseId":"123","title":"Work","state":"OPEN"}}}
                    """.formatted(NUMBER), List.of());
        });

        // The inbox delivers the event again, and then the workspace has no connection to read with.
        assertThatThrownBy(() -> sync.refreshPullRequest(workspaceId, repository, NUMBER, EventSteps.untracked()))
                .isInstanceOf(ConnectionEndedException.class);
        assertThat(sync.refreshPullRequest(workspaceId, repository, NUMBER, EventSteps.untracked()))
                .isFalse();
        verify(content).read(any(), eq("GetPullRequestByNumber"), any(), any());

        assertNothingStored();
    }

    @Test
    void shouldStoreTheLabelsWhileTheConnectionKeepsItsToken() {
        answerLabelsAfter(() -> {});

        assertThat(labelSync().syncLabelsForRepository(workspaceId, repositoryId()))
                .isEqualTo(SyncResult.completed(1));

        assertThat(labels.findAllByRepository_Id(repositoryId()))
                .extracting(Label::getName)
                .containsExactly("late");
    }

    @Test
    void shouldRemoveAStaleLabelOnlyOnTheNextPassWithOneCredential() {
        var existing = new GitHubContent.Data("""
                {"repository":{"databaseId":%d,"labels":{"nodes":[{"id":"LA_old","name":"old","color":"ededed"}],
                "totalCount":1,"pageInfo":{"hasNextPage":false}}}}
                """.formatted(repository.getNativeId()), List.of());
        var empty = new GitHubContent.Data("""
                {"repository":{"databaseId":%d,"labels":{"nodes":[],"totalCount":0,"pageInfo":{"hasNextPage":false}}}}
                """.formatted(repository.getNativeId()), List.of());
        when(content.read(any(), eq("GetRepositoryLabels"), any(), any()))
                .thenReturn(existing)
                .thenAnswer(call -> {
                    replaceToken();
                    return empty;
                })
                .thenReturn(empty);
        var syncLabels = labelSync();
        assertThat(syncLabels.syncLabelsForRepository(workspaceId, repositoryId()))
                .isEqualTo(SyncResult.completed(1));
        assertThatThrownBy(() -> syncLabels.syncLabelsForRepository(workspaceId, repositoryId()))
                .isInstanceOf(ConnectionEndedException.class);
        assertThat(labels.findAllByRepository_Id(repositoryId()))
                .extracting(Label::getName)
                .containsExactly("old");
        assertThat(syncLabels.syncLabelsForRepository(workspaceId, repositoryId()))
                .isEqualTo(SyncResult.completed(0));
        assertThat(labels.findAllByRepository_Id(repositoryId())).isEmpty();
        verify(content, times(3)).read(any(), eq("GetRepositoryLabels"), any(), any());
    }

    @Test
    void shouldStoreNoLabelWhenTheTokenIsReplacedDuringTheRead() {
        answerLabelsAfter(this::replaceToken);
        var labelSync = labelSync();

        assertThatThrownBy(() -> labelSync.syncLabelsForRepository(workspaceId, repositoryId()))
                .isInstanceOf(ConnectionEndedException.class);

        assertThat(labels.findAllByRepository_Id(repositoryId())).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldStoreTheOrganizationAndItsMembersOnlyWhileTheWorkspaceIsConnected(boolean disconnects) {
        var organization = organization();
        String login = organization.getLogin();
        answerAfter(disconnects ? this::disconnect : () -> {}, "GetOrganization", answer("organization", organization));
        var organizationSync = organizationSync(context.getBean(GitHubUserProcessor.class));

        if (disconnects) {
            assertThatThrownBy(() -> organizationSync.syncOrganization(workspaceId, login))
                    .isInstanceOf(ConnectionEndedException.class);
        } else {
            organizationSync.syncOrganization(workspaceId, login);
        }

        var stored = organizations.findByLoginIgnoreCaseAndServerId(login, repository.getServerId());
        assertThat(stored.isPresent()).isEqualTo(!disconnects);
        stored.ifPresent(found ->
                assertThat(members.findUserIdsByOrganizationId(found.getId())).hasSize(1));
    }

    @Test
    void shouldStoreTheMemberInANewTransactionWhenAnotherTransactionHoldsTheLoginFirst() {
        var organization = organization();
        String login = organization.getLogin();
        answerAfter(() -> {}, "GetOrganization", answer("organization", organization));
        var separately = new TransactionTemplate(transactions);
        separately.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        var users = context.getBean(GitHubUserProcessor.class);
        var stored = context.getBean(ProviderUserRepository.class);
        var observed = mock(GitHubUserProcessor.class);
        List<Long> attempts = new ArrayList<>();
        when(observed.ensureExists(any(), any())).thenAnswer(invocation -> {
            GitHubUserDTO member = invocation.getArgument(0);
            long serverId = invocation.<Long>getArgument(1);
            attempts.add(Objects.requireNonNull(jdbc.queryForObject("SELECT txid_current()", Long.class)));
            if (attempts.size() > 1) return users.ensureExists(member, serverId);
            return separately.execute(status -> {
                assertThat(stored.tryAcquireLoginLock(member.login(), serverId)).isTrue();
                return users.ensureExists(member, serverId);
            });
        });

        assertThat(organizationSync(observed).syncOrganization(workspaceId, login))
                .isNotNull();

        assertThat(attempts).hasSize(2).doesNotHaveDuplicates();
        var found = organizations
                .findByLoginIgnoreCaseAndServerId(login, repository.getServerId())
                .orElseThrow();
        assertThat(members.findUserIdsByOrganizationId(found.getId())).hasSize(1);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldStoreTheTeamsOnlyWhileTheWorkspaceIsConnected(boolean disconnects) {
        String login = storedOrganization();
        answerTeamsAfter(disconnects ? this::disconnect : () -> {}, login, List.of(team(login, "late")));
        var teamSync = teamSync(context.getBean(GitHubUserProcessor.class));

        if (disconnects) {
            assertThatThrownBy(() -> teamSync.syncTeamsForOrganization(workspaceId, login))
                    .isInstanceOf(ConnectionEndedException.class);
        } else {
            assertThat(teamSync.syncTeamsForOrganization(workspaceId, login)).hasValue(1);
        }

        assertThat(teams.findAllByOrganizationIdAndServerId(organizationId(login), repository.getServerId()))
                .hasSize(disconnects ? 0 : 1);
    }

    @Test
    void shouldCommitTheMembersOfOneTeamBeforeItStoresTheNext() {
        String login = storedOrganization();
        answerTeamsAfter(() -> {}, login, List.of(teamWithMember(login, "first"), teamWithMember(login, "second")));
        var separately = new TransactionTemplate(transactions);
        separately.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        var users = context.getBean(GitHubUserProcessor.class);
        var observed = mock(GitHubUserProcessor.class);
        List<Long> committed = new ArrayList<>();
        when(observed.ensureExists(any(), any())).thenAnswer(invocation -> {
            committed.add(Objects.requireNonNull(separately.execute(status -> jdbc.queryForObject(
                    "SELECT count(*) FROM github.team_member m JOIN github.team t ON t.id = m.team_id WHERE t.organization_id = ?",
                    Long.class,
                    organizationId(login)))));
            return users.ensureExists(invocation.getArgument(0), invocation.getArgument(1));
        });

        assertThat(teamSync(observed).syncTeamsForOrganization(workspaceId, login))
                .hasValue(2);

        // A disconnect waits for one team's write, not for those of the whole organization.
        assertThat(committed).containsExactly(0L, 1L);
    }

    private long organizationId(String login) {
        return Objects.requireNonNull(organizations
                .findByLoginIgnoreCaseAndServerId(login, repository.getServerId())
                .orElseThrow()
                .getId());
    }

    private String storedOrganization() {
        String login = "late-teams-" + UUID.randomUUID();
        var organization = new Organization();
        organization.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        organization.setServerId(repository.getServerId());
        organization.setLogin(login);
        organization.setCreatedAt(Instant.now());
        organization.setUpdatedAt(Instant.now());
        organization.setAvatarUrl("");
        organizations.saveAndFlush(organization);
        return login;
    }

    private static GHTeam team(String login, String slug) {
        var team = new GHTeam();
        team.setId("T_" + slug);
        team.setDatabaseId(ThreadLocalRandom.current().nextInt(1, Integer.MAX_VALUE));
        team.setName(slug);
        team.setSlug(slug);
        team.setPrivacy(GHTeamPrivacy.VISIBLE);
        team.setUrl(URI.create("https://github.com/orgs/" + login + "/teams/" + slug));
        return team;
    }

    private static GHTeam teamWithMember(String login, String slug) {
        var edge = new GHTeamMemberEdge();
        edge.setNode(member());
        edge.setRole(GHTeamMemberRole.MEMBER);
        var listed = new GHTeamMemberConnection();
        listed.setEdges(List.of(edge));
        listed.setTotalCount(1);
        listed.setPageInfo(lastPage());
        var team = team(login, slug);
        team.setMembers(listed);
        return team;
    }

    private void answerTeamsAfter(Runnable event, String login, List<GHTeam> listed) {
        var page = new GHTeamConnection();
        page.setNodes(listed);
        page.setTotalCount(listed.size());
        page.setPageInfo(lastPage());
        var nativeId = organizations
                .findByLoginIgnoreCaseAndServerId(login, repository.getServerId())
                .orElseThrow()
                .getNativeId();
        answerAfter(event, "GetOrganizationTeams", answer("organization.teams", page, nativeId));
    }

    private static GHUser member() {
        var member = new GHUser();
        int memberId = ThreadLocalRandom.current().nextInt(1, Integer.MAX_VALUE);
        member.setDatabaseId(memberId);
        member.setLogin("member-" + memberId);
        member.setUrl(URI.create("https://github.com/member-" + memberId));
        member.setAvatarUrl(URI.create("https://github.com/member-" + memberId + ".png"));
        return member;
    }

    private static GHOrganization organization() {
        var edge = new GHOrganizationMemberEdge();
        edge.setNode(member());
        edge.setRole(GHOrganizationMemberRole.MEMBER);
        var listed = new GHOrganizationMemberConnection();
        listed.setEdges(List.of(edge));
        listed.setTotalCount(1);
        listed.setPageInfo(lastPage());
        int organizationId = ThreadLocalRandom.current().nextInt(1, Integer.MAX_VALUE);
        var at = OffsetDateTime.of(2025, 1, 3, 10, 0, 0, 0, ZoneOffset.UTC);
        var organization = new GHOrganization();
        organization.setId("O_" + organizationId);
        organization.setDatabaseId(organizationId);
        organization.setLogin("late-members-" + organizationId);
        organization.setName("Late members");
        organization.setUrl(URI.create("https://github.com/late-members-" + organizationId));
        organization.setAvatarUrl(URI.create("https://github.com/late-members-" + organizationId + ".png"));
        organization.setCreatedAt(at);
        organization.setUpdatedAt(at);
        organization.setMembersWithRole(listed);
        return organization;
    }

    private GitHubOrganizationSyncService organizationSync(GitHubUserProcessor users) {
        return new GitHubOrganizationSyncService(
                context.getBean(GitHubOrganizationProcessor.class),
                users,
                context.getBean(ErasedScmPeople.class),
                members,
                context.getBean(IdentityProviderLookup.class),
                sourceWrites,
                reads());
    }

    private GitHubTeamSyncService teamSync(GitHubUserProcessor users) {
        return new GitHubTeamSyncService(
                teams,
                context.getBean(TeamMembershipRepository.class),
                repositories,
                organizations,
                context.getBean(GitHubTeamProcessor.class),
                users,
                context.getBean(ErasedScmPeople.class),
                sourceWrites,
                reads());
    }

    private final GitHubContent content = mock(GitHubContent.class);

    private GitHubReads reads() {
        return new GitHubReads(
                context.getBean(RepositorySources.class),
                content,
                context.getBean(GitHubGraphQlConfig.class),
                context.getBean(GitHubGraphQlSyncCoordinator.class));
    }

    private GitHubLabelSyncService labelSync() {
        return new GitHubLabelSyncService(
                repositories,
                reads(),
                context.getBean(GitHubLabelProcessor.class),
                sourceWrites,
                labels,
                context.getBean(GitHubExceptionClassifier.class));
    }

    private void answerLabelsAfter(Runnable event) {
        when(content.read(any(), eq("GetRepositoryLabels"), any(), any())).thenAnswer(call -> {
            event.run();
            return new GitHubContent.Data("""
                            {"repository":{"databaseId":%d,"labels":{"totalCount":1,"pageInfo":{"hasNextPage":false},
                            "nodes":[{"id":"LA_late","name":"late","color":"ededed"}]}}}
                            """.formatted(repository.getNativeId()), List.of());
        });
    }

    private void assertNothingStored() {
        assertThat(repositories.existsById(repositoryId())).isTrue();
        assertThat(pullRequests.findByRepositoryIdAndNumber(repositoryId(), NUMBER))
                .isEmpty();
    }

    private void answerPageAfter(Runnable event) {
        var page = new GHPullRequestConnection();
        page.setNodes(List.of(pullRequest()));
        page.setTotalCount(1);
        page.setPageInfo(lastPage());
        answerAfter(event, "GetRepositoryPullRequests", "repository.pullRequests", GHPullRequestConnection.class, page);
    }

    /** GitHub has read the data when {@code event} runs, and answers after it. */
    private void answerAfter(Runnable event, String document, GitHubContent.Data answer) {
        when(content.read(any(), eq(document), any(), any())).thenAnswer(invocation -> {
            event.run();
            return answer;
        });
    }

    private <T> void answerAfter(Runnable event, String document, String path, Class<T> type, T entity) {
        var field = mock(ClientResponseField.class);
        when(field.toEntity(type)).thenReturn(entity);
        var nextPageFlag = mock(ClientResponseField.class);
        when(nextPageFlag.getValue()).thenReturn(false);
        var response = mock(ClientGraphQlResponse.class);
        when(response.isValid()).thenReturn(true);
        lenient().when(response.getErrors()).thenReturn(List.of());
        when(response.field(path)).thenReturn(field);
        when(response.field(endsWith(".pageInfo.hasNextPage"))).thenReturn(nextPageFlag);
        var spec = mock(RequestSpec.class);
        when(client.documentName(document)).thenReturn(spec);
        when(spec.variable(anyString(), any())).thenReturn(spec);
        when(spec.execute()).thenAnswer(invocation -> {
            event.run();
            return Mono.just(response);
        });
    }

    private void disconnect() {
        connectionLifecycle.disconnect(
                connections.findByWorkspaceId(workspaceId).getFirst(),
                Cause.byAccount("DISCONNECT", "ADMIN", null, UUID.randomUUID().toString(), null),
                strategy);
    }

    /** The connection stays active and keeps its row; only its credential is another one. */
    private void replaceToken() {
        var connection = connections.findByWorkspaceId(workspaceId).getFirst();
        connection.setCredentials(new BearerToken("replaced", null), credentials);
        connections.saveAndFlush(connection);
    }

    private long repositoryId() {
        return Objects.requireNonNull(repository.getId());
    }

    private long workspaceMonitoring(Repository monitored) {
        long installationId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        String slug = "late-" + UUID.randomUUID();
        var workspace = WorkspaceTestFixtures.persistInstallationWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.installationWorkspace(installationId, slug)
                        .withSlug(slug),
                installationId);
        monitors.saveAndFlush(connectedRepository(workspace, monitored.getNameWithOwner(), monitored.getNativeId()));
        return Objects.requireNonNull(workspace.getId());
    }

    private Repository mirror() {
        IdentityProvider gitHub = IdentityProviderFixtures.gitHub(providers);
        String name = "repo-" + UUID.randomUUID();
        var stored = new Repository();
        stored.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        stored.setServerId(Objects.requireNonNull(gitHub.getId()));
        stored.setName(name);
        stored.setNameWithOwner("late-org/" + name);
        stored.setHtmlUrl("https://github.com/late-org/" + name);
        stored.setDefaultBranch("main");
        stored.setVisibility(Repository.Visibility.PRIVATE);
        stored.setCreatedAt(Instant.now());
        stored.setUpdatedAt(Instant.now());
        return repositories.saveAndFlush(stored);
    }

    private static GHPullRequest pullRequest() {
        var author = new GHUser();
        int authorId = ThreadLocalRandom.current().nextInt(1, Integer.MAX_VALUE);
        author.setDatabaseId(authorId);
        author.setLogin("author-" + authorId);
        author.setUrl(URI.create("https://github.com/author-" + authorId));
        author.setAvatarUrl(URI.create("https://github.com/author-" + authorId + ".png"));
        var at = OffsetDateTime.of(2025, 1, 3, 10, 0, 0, 0, ZoneOffset.UTC);
        var pull = new GHPullRequest();
        pull.setId("PR_" + authorId);
        pull.setFullDatabaseId(BigInteger.valueOf(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE)));
        pull.setNumber(NUMBER);
        pull.setTitle("Work");
        pull.setState(GHPullRequestState.OPEN);
        pull.setAuthor(author);
        pull.setCreatedAt(at);
        pull.setUpdatedAt(at);
        pull.setBaseRefName("main");
        pull.setHeadRefName("feature");
        pull.setBaseRefOid("b".repeat(40));
        pull.setHeadRefOid("a".repeat(40));
        pull.setUrl(URI.create("https://github.com/late-org/repo/pull/" + NUMBER));
        var comments = new GHIssueCommentConnection();
        comments.setNodes(List.of());
        comments.setTotalCount(0);
        comments.setPageInfo(lastPage());
        pull.setComments(comments);
        var reviews = new GHPullRequestReviewConnection();
        reviews.setNodes(List.of());
        reviews.setTotalCount(0);
        reviews.setPageInfo(lastPage());
        pull.setReviews(reviews);
        var threads = new GHPullRequestReviewThreadConnection();
        threads.setNodes(List.of());
        threads.setTotalCount(0);
        threads.setPageInfo(lastPage());
        pull.setReviewThreads(threads);
        return pull;
    }

    private static GHPageInfo lastPage() {
        var info = new GHPageInfo();
        info.setHasNextPage(false);
        return info;
    }
}
