package de.tum.cit.aet.hephaestus.context.integrations.github.sync.webhooks;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.ConnectedRepositoryFixtures.connectedRepository;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLifecycle;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.context.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.OpeningAssertions;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubApp;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.check.GitHubCheckSuiteEventHandler;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.check.GitHubCommitCheckRuns;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.check.GitHubHeadCheckProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.check.GitHubStatusEventHandler;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubTimelineRecorder;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContextFactory;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.listing.GitHubReads;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.GitHubGraphQlConfig;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHCommit;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHIssue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHIssueConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPageInfo;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequestCommit;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequestCommitConnection;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHPullRequestState;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHStatusCheckRollup;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHStatusState;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubIssueProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.Issue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.dto.GitHubIssueDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.GitHubIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment.dto.GitHubIssueCommentEventDTO.GitHubCommentDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.Organization;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.GitHubClosingIssueClient;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.GitHubPullRequestPages;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.GitHubPullRequestProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.GitHubPullRequestSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.HeadCheckRunsRecorder;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.dto.GitHubPullRequestDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.GitHubPullRequestReviewEventHandler;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.dto.GitHubPullRequestReviewEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewcomment.dto.GitHubPullRequestReviewCommentEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewthread.GitHubPullRequestReviewThreadEventHandler;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewthread.dto.GitHubPullRequestReviewThreadEventDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.sync.inbox.InterruptedDelivery;
import de.tum.cit.aet.hephaestus.context.sync.scm.SourceWrites;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.resource.SyncSchedulerProperties;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.ServiceWorkspace;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.data.domain.Limit;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** The events whose payload carries the pull request without {@code merged} and without its counts. */
class GitHubPartialPullRequestIntegrationTest extends BaseIntegrationTest implements ServiceWorkspace {
    @Override
    public long serviceWorkspaceId() {
        return workspace.getId();
    }

    private enum Partial {
        REVIEW("pull_request_review.submitted"),
        REVIEW_COMMENT("pull_request_review_comment.created"),
        REVIEW_THREAD("pull_request_review_thread.resolved");

        private final String fixture;

        Partial(String fixture) {
            this.fixture = fixture;
        }
    }

    private static final String VERSION = "2025-10-28T21:37:58Z";
    private static final String MERGED_AT = "2025-10-28T21:37:00Z";

    @Autowired
    private GitHubTimelineRecorder timelineRecorder;

    @Autowired
    private GitHubPullRequestReviewEventHandler reviews;

    @Autowired
    private GitHubPullRequestReviewCommentEventHandler reviewComments;

    @Autowired
    private GitHubPullRequestReviewThreadEventHandler reviewThreads;

    @Autowired
    private GitHubPullRequestProcessor processor;

    @Autowired
    private PullRequestRepository pullRequests;

    @Autowired
    private IssueRepository issues;

    @Autowired
    private SourceWrites sourceWrites;

    @Autowired
    private RepositorySources sources;

    @Autowired
    private GitHubGraphQlConfig model;

    @Autowired
    private GitHubSyncProperties syncProperties;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private OrganizationRepository organizations;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectedRepositoryRepository monitors;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    private Repository repository;
    private Workspace workspace;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        long serverId = Objects.requireNonNull(providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(
                        () -> providers.save(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")))
                .getId());
        Organization organization = new Organization();
        organization.setNativeId(215361191L);
        organization.setServerId(serverId);
        organization.setLogin("HephaestusTest");
        organization.setName("Hephaestus Test");
        organization.setAvatarUrl("https://avatars.githubusercontent.com/u/215361191?v=4");
        organization.setCreatedAt(Instant.now());
        organization.setUpdatedAt(Instant.now());
        organization = organizations.save(organization);

        repository = new Repository();
        repository.setNativeId(998279771L);
        repository.setServerId(serverId);
        repository.setName("TestRepository");
        repository.setNameWithOwner("HephaestusTest/TestRepository");
        repository.setHtmlUrl("https://github.com/HephaestusTest/TestRepository");
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository.setDefaultBranch("main");
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repository.setOrganization(organization);
        repository = repositories.save(repository);

        workspace = new Workspace();
        workspace.setWorkspaceSlug("partial-pull-requests");
        workspace.setDisplayName("Partial pull requests");
        workspace.resume();
        workspace.setAccountLogin("HephaestusTest");
        workspace.setAccountType(AccountType.ORG);
        workspace = workspaces.save(workspace);
        WorkspaceTestFixtures.connectGitHubApp(connections, workspace, 4711L);
        WorkspaceTestFixtures.linkOrganization(workspace, organization.getId());
        long connectionId = WorkspaceTestFixtures.sourceId(workspace.getId());
        WorkFixtures.registerServer(workspace.getId(), connectionId);
        monitors.save(
                connectedRepository(workspace, connectionId, repository.getNameWithOwner(), repository.getNativeId()));
    }

    @Autowired
    private GitHubIssueCommentProcessor comments;

    @Autowired
    private GitHubIssueProcessor issueProcessor;

    private OpeningAssertions openings() {
        return new OpeningAssertions(jdbc, workspace.getId(), "github.pull_request", "github.issue");
    }

    private ObjectNode openWork(Instant created) throws IOException {
        return whole(created.toString(), 1)
                .put("state", "open")
                .put("merged", false)
                .putNull("closed_at")
                .putNull("merged_at")
                .put("created_at", created.toString());
    }

    private void comment(ObjectNode work, boolean pull, String state) throws IOException {
        ObjectNode parent = work.deepCopy()
                .put("state", state)
                .put("updated_at", Instant.now().toString());
        if (pull)
            parent.putObject("pull_request")
                    .put("url", work.path("url").asString())
                    .put("html_url", work.path("html_url").asString());
        assertThat(comments.processWithParentCreation(
                        objectMapper.treeToValue(
                                ((ObjectNode) json("issue_comment.created").get("comment"))
                                        .put("id", pull ? 1001L : 1002L),
                                GitHubCommentDTO.class),
                        objectMapper.treeToValue(parent, GitHubIssueDTO.class),
                        ProcessingContext.forWebhook(
                                workspace.getId(), repository, "created", IdentityProviderType.GITHUB)))
                .isNotNull();
    }

    private void readWork(ObjectNode work, boolean pull, boolean sync) {
        var context = sync
                ? ProcessingContext.forSync(workspace.getId(), repository, IdentityProviderType.GITHUB)
                : ProcessingContext.forWebhook(workspace.getId(), repository, "opened", IdentityProviderType.GITHUB);
        if (pull) processor.process(objectMapper.treeToValue(work, GitHubPullRequestDTO.class), context);
        else issueProcessor.process(objectMapper.treeToValue(work, GitHubIssueDTO.class), context);
    }

    @Test
    void shouldReviewTheOpeningAfterACommentAndThenThePush() throws Exception {
        ObjectNode work = openWork(Instant.now().minusSeconds(60));
        comment(work, true, "open");
        openings().assertOpenings(true, 0);
        readWork(work, true, false);
        assertThat(stored().getHeadRefOid())
                .isEqualTo(work.path("head").path("sha").asString());
        openings().assertReviewable("github.pull_request.opened");
        assertThat(opened().get("item_version")).isEqualTo(version());
        ObjectNode pushed = work.deepCopy().put("updated_at", Instant.now().toString());
        ((ObjectNode) pushed.get("head")).put("sha", "c".repeat(40));
        processor.processSynchronize(
                objectMapper.treeToValue(pushed, GitHubPullRequestDTO.class),
                stored().getHeadRefOid(),
                ProcessingContext.forWebhook(
                        workspace.getId(), repository, "synchronize", IdentityProviderType.GITHUB));
        openings().assertReviewable("github.pull_request.synchronized");
        readWork(work, true, false);
        openings().assertOpenings(true, 1);
    }

    @ParameterizedTest
    @EnumSource(
            value = Partial.class,
            names = {"REVIEW", "REVIEW_COMMENT"})
    void shouldOfferTheStoredHeadWhenTheReviewCameFirst(Partial event) throws Exception {
        ObjectNode work = openWork(Instant.now().minusSeconds(60));
        ObjectNode newer = work.deepCopy().put("updated_at", Instant.now().toString());
        ((ObjectNode) newer.get("head")).put("sha", "a".repeat(40));
        receive(event, newer);
        openings().assertOpenings(true, 0);
        readWork(work, true, false);
        openings().assertOpenings(true, 1);
        assertThat(stored().getHeadRefOid()).isEqualTo("a".repeat(40));
        openings().assertReviewable("github.pull_request.opened");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldIgnoreAnOpeningAfterAClosedComment(boolean pull) throws Exception {
        ObjectNode work = openWork(Instant.now().minusSeconds(60));
        comment(work, pull, "closed");
        readWork(work, pull, false);
        openings().assertOpenings(pull, 0);
    }

    @ParameterizedTest
    @EnumSource(
            value = Partial.class,
            names = {"REVIEW", "REVIEW_COMMENT"})
    void shouldKeepTheHeadOfAReviewBetweenACommentAndTheOpening(Partial event) throws Exception {
        ObjectNode work = openWork(Instant.now().minusSeconds(60));
        comment(work, true, "open");
        ObjectNode newer = work.deepCopy().put("updated_at", Instant.now().toString());
        ((ObjectNode) newer.get("head")).put("sha", "a".repeat(40));
        receive(event, newer);
        readWork(work, true, false);
        assertThat(stored().getHeadRefOid()).isEqualTo("a".repeat(40));
        openings().assertOpenings(true, 1);
    }

    @ParameterizedTest
    @ValueSource(strings = {"COMMENT", "REVIEW", "REVIEW_COMMENT"})
    void shouldStoreTheLabelsOfThePullRequestThatADeliveryNames(String delivery) throws Exception {
        ObjectNode work = openWork(Instant.now().minusSeconds(60));
        work.putArray("labels")
                .addObject()
                .put("id", 7001L)
                .put("name", "delivered")
                .put("color", "ededed");

        if (delivery.equals("COMMENT")) comment(work, true, "open");
        else receive(Partial.valueOf(delivery), work);

        assertThat(fixtureRows.queryForList("""
                        SELECT l.name FROM github.pull_request_label il JOIN github.label l ON l.id = il.label_id WHERE il.pull_request_id = ?
                        """, String.class, stored().getId()))
                .containsExactly("delivered");
    }

    @Test
    void shouldWithholdAnOldOpeningAfterAComment() throws Exception {
        ObjectNode work = openWork(Instant.now().minusSeconds(86400));
        comment(work, true, "open");
        readWork(work, true, false);
        openings().assertLate();
    }

    @ParameterizedTest
    @ValueSource(strings = {"COS", "CSO", "OCS", "OSC", "SCO", "SOC"})
    void shouldRecordOneOpeningInEachOrder(String order) throws Exception {
        for (boolean pull : new boolean[] {true, false}) {
            ObjectNode work = openWork(Instant.now().minusSeconds(60));
            if (!pull) work.put("number", 23).put("id", 23456789L);
            boolean opened = !order.startsWith("C");
            for (int i = 0; i < order.length(); i++) {
                char delivery = order.charAt(i);
                switch (delivery) {
                    case 'C' -> comment(work, pull, "open");
                    case 'O' -> readWork(work, pull, false);
                    case 'S' -> readWork(work, pull, true);
                    default -> throw new AssertionError(delivery);
                }
                opened |= delivery == 'O';
                openings().assertOpenings(pull, opened ? 1 : 0);
            }
            readWork(work, pull, false);
            openings().assertOpenings(pull, 1);
        }
    }

    @ParameterizedTest
    @EnumSource(Partial.class)
    void shouldKeepTheMergeAndTheCountsWhenALaterEventOmitsThem(Partial event) throws Exception {
        sync(whole(VERSION, 3));

        receive(event, merged("2025-10-28T22:00:00Z"));

        assertThat(mergedFlag()).isTrue();
        assertCounts(3, 20, 9, 4);
        assertThat(numbersToReread()).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(Partial.class)
    void shouldLeaveTheCountsUnknownUntilASyncReadsTheSameVersion(Partial event) throws Exception {
        receive(event, merged(VERSION));

        assertThat(mergedFlag()).isTrue();
        assertThat(stored().getMergedAt()).isEqualTo(MERGED_AT);
        assertThat(stored().countsKnown()).isFalse();
        assertThat(numbersToReread()).containsExactly(1);

        sync(whole(VERSION, 3));

        assertThat(mergedFlag()).isTrue();
        assertCounts(3, 20, 9, 4);
        assertThat(numbersToReread()).isEmpty();
    }

    @Test
    void shouldForgetTheCountsWhenAThreadEventNamesAnotherHead() throws Exception {
        sync(whole(VERSION, 3));
        ObjectNode pushed = merged("2025-10-28T22:00:00Z");
        ((ObjectNode) pushed.get("head")).put("sha", "b".repeat(40));

        receive(Partial.REVIEW_THREAD, pushed);

        assertThat(stored().getHeadRefOid()).isEqualTo("b".repeat(40));
        assertThat(stored().countsKnown()).isFalse();
        assertThat(numbersToReread()).containsExactly(1);
    }

    @Test
    void shouldKeepAZeroThatAWholeReadGave() throws Exception {
        sync(whole(VERSION, 0).put("additions", 0).put("deletions", 0).put("changed_files", 0));

        assertThat(stored().countsKnown()).isTrue();
        assertThat(numbersToReread()).isEmpty();
        receive(Partial.REVIEW_THREAD, merged("2025-10-28T22:00:00Z"));

        assertCounts(0, 0, 0, 0);
        assertThat(numbersToReread()).isEmpty();
    }

    @Test
    void shouldTakeACountOfAPartialPayloadOnlyWhenTheOthersStand() throws Exception {
        sync(merged(VERSION).put("commits", 3));

        assertThat(stored().countsKnown())
                .as("one count without the others is not the size of the change")
                .isFalse();
        assertThat(numbersToReread()).containsExactly(1);
    }

    /** The release before the read time was stored left such rows: a merge time, no merge and zeros. */
    @Test
    void shouldFillARowOfTheLastReleaseOnce() throws Exception {
        sync(whole(VERSION, 3));
        fixtureRows.update("""
                UPDATE github.pull_request SET merged = false, commits = 0, additions = 0, deletions = 0, changed_files = 0,
                    read_whole_at = NULL WHERE id = ?
                """, stored().getId());
        assertThat(stored().isMerged()).isTrue();
        assertThat(stored().countsKnown()).isFalse();
        assertThat(numbersToReread()).containsExactly(1);

        sync(whole(VERSION, 3));

        assertThat(mergedFlag()).isTrue();
        assertCounts(3, 20, 9, 4);
        assertThat(numbersToReread()).isEmpty();
    }

    /** The whole path: the sync finds the row, reads it from GitHub by number and stores what it read. */
    @Test
    void shouldCorrectARowOfTheLastReleaseThroughTheSync() throws Exception {
        sync(whole(VERSION, 3));
        fixtureRows.update("""
                UPDATE github.pull_request SET merged = false, commits = 0, additions = 0, deletions = 0, changed_files = 0,
                    read_whole_at = NULL WHERE id = ?
                """, stored().getId());
        assertThat(mergedFlag()).isFalse();
        GitHubContent request = requestAnsweredWith(readFromGitHub());
        var service = syncServiceReading(request);

        service.rereadPullRequests(workspace.getId(), repository);
        service.rereadPullRequests(workspace.getId(), repository);

        assertThat(mergedFlag()).isTrue();
        assertCounts(3, 20, 9, 4);
        verify(request, times(1)).read(any(), any(), any(), any());
    }

    /** Twenty rows that GitHub never answers fill a whole pass. The row behind them must still have its turn. */
    @Test
    void shouldReachARowBehindTwentyThatAlwaysFail() throws Exception {
        for (int number = 2; number <= 21; number++) {
            sync(merged(VERSION).put("id", 9_000L + number).put("number", number));
        }
        sync(merged(VERSION));
        var answer = answer(readFromGitHub());
        GitHubContent request = (grant, document, args, waiter) ->
                Integer.valueOf(1).equals(args.numbers().get("number"))
                        ? answer
                        : new GitHubContent.Failed(GitHubContent.Failure.NOT_FOUND);
        var service = syncServiceReading(request);

        // One pass leaves out one of the 21 rows at random, so the row stays unread in all passes only by a chance of
        // 1 in 21 to the power of 30.
        for (int pass = 0; pass < 30 && !stored().countsKnown(); pass++) {
            service.rereadPullRequests(workspace.getId(), repository);
        }

        assertCounts(3, 20, 9, 4);
    }

    /** The same answer of GitHub, once as a fill of old work and once as the read that follows a webhook. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRecordNewClosingReferencesAsAnEditOnlyAfterAWebhook(boolean fill) throws Exception {
        receive(Partial.REVIEW, merged(VERSION));
        saveIssue(3);
        GHPullRequest onGitHub = readFromGitHub();
        onGitHub.setTitle(stored().getTitle());
        onGitHub.setBody(Objects.requireNonNull(stored().getBody()));
        onGitHub.setClosingIssuesReferences(closing(3));
        var service = syncServiceReading(requestAnsweredWith(onGitHub));

        if (fill) service.rereadPullRequests(workspace.getId(), repository);
        else service.refreshPullRequest(workspace.getId(), repository, 1, EventSteps.untracked());

        assertCounts(3, 20, 9, 4);
        assertThat(pullRequests.findClosingIssuesById(
                        workspace.getId(),
                        null,
                        StoredWorkFixtures.selected(workspace.getId(), stored().getId())
                                .itemId()))
                .extracting(Issue::getNumber)
                .containsExactly(3);
        assertThat(edits()).isEqualTo(fill ? 0 : 1);
    }

    @ParameterizedTest
    @CsvSource({"true,false", "false,false", "true,true", "false,true"})
    void shouldKeepClosingLinksAndStoreThePullWhenAReferenceIsNull(boolean embedded, boolean forbidden)
            throws Exception {
        receive(Partial.REVIEW, merged(VERSION));
        saveIssue(3);
        var pull = readFromGitHub();
        pull.setClosingIssuesReferences(closing(3));
        assertThat(syncServiceReading(requestAnsweredWith(pull))
                        .refreshPullRequest(workspace.getId(), repository, 1, EventSteps.untracked()))
                .isTrue();
        assertThat(pullRequests.findClosingIssuesById(
                        workspace.getId(),
                        null,
                        StoredWorkFixtures.selected(workspace.getId(), stored().getId())
                                .itemId()))
                .extracting(Issue::getNumber)
                .containsExactly(3);

        pull.setTitle("Updated title");
        pull.setUpdatedAt(OffsetDateTime.parse(VERSION).plusHours(1));
        var references = closing(4);
        if (embedded) {
            references.setNodes(Collections.singletonList(null));
        } else {
            references.getPageInfo().setHasNextPage(true);
            references.getPageInfo().setEndCursor("next");
        }
        pull.setClosingIssuesReferences(references);
        var request = mock(GitHubContent.class);
        var path = (embedded ? "repository.pullRequest" : "node") + ".closingIssuesReferences.nodes[0]";
        var gap = new GitHubContent.Gap(path, GitHubContent.Failure.FORBIDDEN);
        when(request.read(any(), eq("GetPullRequestByNumber"), any(), any()))
                .thenReturn(
                        new GitHubContent.Data(answer(pull).text(), embedded && forbidden ? List.of(gap) : List.of()));
        if (!embedded) {
            var quota = new GitHubContent.Gap("rateLimit", GitHubContent.Failure.FORBIDDEN);
            when(request.read(any(), eq("GetPullRequestClosingIssues"), any(), any()))
                    .thenReturn(new GitHubContent.Data("""
                        {"node":{"closingIssuesReferences":{"nodes":[null],"pageInfo":{"hasNextPage":false}}}}
                        """, forbidden ? List.of(gap, quota) : List.of()));
        }

        assertThat(syncServiceReading(request)
                        .refreshPullRequest(workspace.getId(), repository, 1, EventSteps.untracked()))
                .isTrue();
        verify(request, times(embedded ? 1 : 2)).read(any(), any(), any(), any());
        assertThat(stored().getTitle()).isEqualTo("Updated title");
        assertThat(pullRequests.findClosingIssuesById(
                        workspace.getId(),
                        null,
                        StoredWorkFixtures.selected(workspace.getId(), stored().getId())
                                .itemId()))
                .extracting(Issue::getNumber)
                .containsExactly(3);
    }

    /** Another write stored the row while GitHub answered, so the row keeps its text and takes only what it lacks. */
    @Test
    void shouldRecordNoEditWhenARefusedFillFindsClosingReferences() throws Exception {
        receive(Partial.REVIEW, merged(VERSION));
        saveIssue(3);
        GHPullRequest onGitHub = readFromGitHub();
        onGitHub.setClosingIssuesReferences(closing(3));
        Instant beforeTheStoredWrite =
                Objects.requireNonNull(stored().getLastSyncAt()).minusSeconds(1);

        processor.processFill(
                Objects.requireNonNull(GitHubPullRequestDTO.fromPullRequest(onGitHub)),
                ProcessingContext.forSync(workspace.getId(), repository, IdentityProviderType.GITHUB)
                        .withObservedAt(beforeTheStoredWrite));

        assertThat(stored().countsKnown()).as("the read was refused").isFalse();
        assertThat(pullRequests.findClosingIssuesById(
                        workspace.getId(),
                        null,
                        StoredWorkFixtures.selected(workspace.getId(), stored().getId())
                                .itemId()))
                .extracting(Issue::getNumber)
                .containsExactly(3);
        assertThat(edits()).isZero();
    }

    @Test
    void shouldPinAnOccasionThatWaitsForItsBaseWhenAFillBringsTheBase() throws Exception {
        ObjectNode withoutBase = merged(VERSION);
        ((ObjectNode) withoutBase.get("base")).remove("sha");
        webhook(withoutBase);
        assertThat(opened()).satisfies(occasion -> {
            assertThat(occasion.get("item_version")).isNull();
            assertThat(occasion.get("pending_fence")).isNotNull();
        });
        GHPullRequest onGitHub = readFromGitHub();
        onGitHub.setTitle(stored().getTitle());
        onGitHub.setBody(Objects.requireNonNull(stored().getBody()));
        onGitHub.setBaseRefOid("a".repeat(40));

        syncServiceReading(requestAnsweredWith(onGitHub)).rereadPullRequests(workspace.getId(), repository);

        assertThat(opened().get("item_version")).isEqualTo(version());
        assertThat(edits()).isZero();
    }

    @Test
    void shouldRecordAnEditWhenAFillFindsANewerVersion() throws Exception {
        receive(Partial.REVIEW, merged(VERSION));
        GHPullRequest changed = readFromGitHub();
        changed.setBody("Now says why.");
        changed.setUpdatedAt(OffsetDateTime.parse("2025-10-28T22:00:00Z"));

        syncServiceReading(requestAnsweredWith(changed)).rereadPullRequests(workspace.getId(), repository);

        assertThat(stored().getBody()).isEqualTo("Now says why.");
        assertThat(edits()).isEqualTo(1);
    }

    @Test
    void shouldStoreTheChecksOfTheHeadWhenTheLabelsChangedToo() throws Exception {
        sync(whole(VERSION, 3));
        ObjectNode changed = whole(VERSION, 3);
        changed.putArray("labels")
                .addObject()
                .put("id", 77)
                .put("name", "ready")
                .put("color", "00ff00");
        changed.putObject("headChecks").put("sha", stored().getHeadRefOid()).put("state", "SUCCESS");

        sync(changed);

        assertThat(stored().getHeadCheckState()).isEqualTo(CheckState.SUCCESS);
    }

    /** REST gives null for an empty description and GraphQL an empty text. */
    @Test
    void shouldReadAnEmptyDescriptionAsNoneInAWebhookAndInASync() throws Exception {
        webhook(whole(VERSION, 3).putNull("body"));
        String version = version();

        sync(whole(VERSION, 3).put("body", ""));

        assertThat(stored().getBody()).isNull();
        assertThat(version()).isEqualTo(version);
        assertThat(edits()).isZero();
    }

    /** The last release stored the empty text, and results name the version with it. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepTheVersionOfARowThatTheLastReleaseStoredWithAnEmptyDescription(boolean fromWebhook)
            throws Exception {
        sync(whole(VERSION, 3));
        fixtureRows.update("UPDATE github.pull_request SET body = '' WHERE id = ?", stored().getId());
        String version = version();

        if (fromWebhook) webhook(whole("2025-10-28T22:00:00Z", 3).putNull("body"));
        else sync(whole("2025-10-28T22:00:00Z", 3).put("body", ""));

        assertThat(stored().getUpdatedAt()).isEqualTo("2025-10-28T22:00:00Z");
        assertThat(version()).isEqualTo(version);
        assertThat(edits()).isZero();
    }

    /** The pull request of {@link #whole}, unchanged on GitHub since the row was stored. */
    private static GHPullRequest readFromGitHub() {
        var pull = openPullRequest();
        pull.setState(GHPullRequestState.MERGED);
        pull.setClosedAt(OffsetDateTime.parse(MERGED_AT));
        pull.setMergedAt(OffsetDateTime.parse(MERGED_AT));
        return pull;
    }

    private static GHPullRequest openPullRequest() {
        GHPullRequestCommitConnection commits = new GHPullRequestCommitConnection();
        commits.setTotalCount(3);
        GHPullRequest pullRequest = new GHPullRequest();
        pullRequest.setId("PR_node1");
        pullRequest.setFullDatabaseId(BigInteger.valueOf(2956850041L));
        pullRequest.setNumber(1);
        pullRequest.setTitle("Greet the reader");
        pullRequest.setState(GHPullRequestState.OPEN);
        pullRequest.setCreatedAt(OffsetDateTime.parse("2025-10-28T21:00:00Z"));
        pullRequest.setUpdatedAt(OffsetDateTime.parse(VERSION));
        pullRequest.setAdditions(20);
        pullRequest.setDeletions(9);
        pullRequest.setChangedFiles(4);
        pullRequest.setCommits(commits);
        return pullRequest;
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 8})
    void shouldRereadChecksOnlyForRecentMerges(int daysAgo) throws Exception {
        Instant merged = Instant.now().minus(Duration.ofDays(daysAgo));
        var work =
                whole(merged.toString(), 3).put("closed_at", merged.toString()).put("merged_at", merged.toString());
        sync(work);
        var pull = stored();
        String head = Objects.requireNonNull(pull.getHeadRefOid());
        pull.observeHeadChecks(head, CheckState.PENDING, true);
        pullRequests.save(pull);

        assertThat(stored().countsKnown()).isTrue();
        var request = requestAnsweredWith(readFromGitHub());
        syncServiceReading(request).rereadPullRequests(workspace.getId(), repository);
        verify(request, times(daysAgo == 1 ? 1 : 0))
                .read(any(), eq("GetPullRequestByNumber"), any(), eq(GitHubContent.Waiter.SYNC));
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepPendingOnlyWhenTheNullRollupHasAnError(boolean error) throws Exception {
        sync(openWork(Instant.parse(VERSION)));
        var pull = stored();
        String head = Objects.requireNonNull(pull.getHeadRefOid());
        pull.observeHeadChecks(head, CheckState.PENDING, true);
        pullRequests.save(pull);
        syncServiceReading(nullRollup(head, error)).rereadPullRequests(workspace.getId(), repository);

        assertThat(stored().getHeadCheckState()).isEqualTo(error ? CheckState.PENDING : CheckState.NONE);
        assertThat(stored().getCommits()).isEqualTo(3);
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRereadANewHeadWhenGitHubCannotAnswerForItsChecks(boolean previousSuccess) throws Exception {
        sync(openWork(Instant.parse(VERSION).minusSeconds(1)));
        var pull = stored();
        String previous = Objects.requireNonNull(pull.getHeadRefOid());
        if (previousSuccess) {
            pull.observeHeadChecks(previous, CheckState.SUCCESS, true);
            pullRequests.save(pull);
        }
        String head = "b".repeat(40);
        assertThat(head).isNotEqualTo(previous);
        syncServiceReading(nullRollup(head, true))
                .refreshPullRequest(workspace.getId(), repository, 1, EventSteps.untracked());

        var changed = stored();
        assertThat(changed.getHeadRefOid()).isEqualTo(head);
        assertThat(changed.getHeadCheckSha()).isEqualTo(previousSuccess ? previous : null);
        assertThat(changed.countsKnown()).isTrue();
        assertThat(numbersToReread()).containsExactly(1);
    }

    private GitHubContent nullRollup(String head, boolean error) {
        var github = openPullRequest();
        github.setHeadRefOid(head);
        var commit = new GHCommit();
        commit.setOid(head);
        var node = new GHPullRequestCommit();
        node.setCommit(commit);
        Objects.requireNonNull(github.getCommits()).setNodes(List.of(node));
        var gap = new GitHubContent.Gap(
                "repository.pullRequest.commits.nodes[0].commit.statusCheckRollup", GitHubContent.Failure.FORBIDDEN);
        var request = mock(GitHubContent.class);
        when(request.read(any(), any(), any(), any()))
                .thenReturn(new GitHubContent.Data(answer(github).text(), error ? List.of(gap) : List.of()));
        return request;
    }

    @Test
    void shouldListTheUnknownCountsOfLiveWorkUpToTheLimit() throws Exception {
        for (int number = 1; number <= 4; number++) {
            sync(merged(VERSION).put("id", 9_000L + number).put("number", number));
        }
        fixtureRows.update(
                "UPDATE github.pull_request SET deleted_at = now() WHERE repository_id = ? AND number = 4",
                repository.getId());

        assertThat(numbersToReread()).containsExactlyInAnyOrder(1, 2, 3);
        assertThat(pullRequests.findNumbersToReread(-1L, repository.getId(), Instant.parse(VERSION), Limit.of(2)))
                .isEmpty();
        assertThat(pullRequests.findNumbersToReread(
                        workspace.getId(), repository.getId(), Instant.parse(VERSION), Limit.of(2)))
                .hasSize(2)
                .isSubsetOf(1, 2, 3);
    }

    @Autowired
    private ApplicationContext application;

    private static final String SUITE = "github.HephaestusTest.TestRepository.check_suite";

    @ParameterizedTest
    @CsvSource({"success,SUCCESS,SUCCESS", "success,PENDING,PENDING", "failure,SUCCESS,FAILURE"})
    void shouldReadTheRollupOnlyWhenACommitStatusPasses(String status, GHStatusState combined, CheckState expected)
            throws Exception {
        sync(openWork(Instant.parse(VERSION)));
        String head = Objects.requireNonNull(stored().getHeadRefOid());
        var request = rollup(head, combined);
        var handler = new GitHubStatusEventHandler(
                application.getBean(ProcessingContextFactory.class),
                application.getBean(GitHubHeadCheckProcessor.class),
                syncServiceReading(request),
                pullRequests,
                mock(GitHubCommitCheckRuns.class),
                application.getBean(HeadCheckRunsRecorder.class),
                application.getBean(TransactionTemplate.class));
        var event = json("status").put("sha", head).put("state", status);
        event.set("repository", json(Partial.REVIEW.fixture).get("repository"));
        var delivery = new InterruptedDelivery(application, workspace.getId());

        assertThat(delivery.handle(
                        handler, "github.HephaestusTest.TestRepository.status", objectMapper.writeValueAsBytes(event)))
                .isEqualTo("DONE");
        assertThat(stored().getHeadCheckState()).isEqualTo(expected);
        if (status.equals("success")) {
            verify(request).read(any(), eq("GetPullRequestByNumber"), any(), eq(GitHubContent.Waiter.INBOX));
        } else {
            verifyNoInteractions(request);
        }
    }

    @Test
    void shouldRetryOnlyTheRefreshWhenItsWriteFails() throws Exception {
        sync(openWork(Instant.parse(VERSION)));
        String head = Objects.requireNonNull(stored().getHeadRefOid());
        var writer = mock(GitHubPullRequestProcessor.class, delegatesTo(processor));
        doThrow(new CannotAcquireLockException("Row busy"))
                .doAnswer(call -> processor.process(call.getArgument(0), call.getArgument(1)))
                .when(writer)
                .process(any(), any());
        var checks =
                mock(GitHubHeadCheckProcessor.class, delegatesTo(application.getBean(GitHubHeadCheckProcessor.class)));
        var handler = suiteHandler(syncServiceReading(rollup(head, GHStatusState.SUCCESS), writer), checks);
        var delivery = new InterruptedDelivery(application, workspace.getId());

        assertThat(delivery.handle(handler, SUITE, suite(head, "failure"))).isEqualTo("QUEUED");
        assertThat(stored().getHeadCheckState()).isEqualTo(CheckState.FAILURE);
        assertThat(delivery.handleAgain(handler)).isEqualTo("DONE");
        assertThat(stored().getHeadCheckState()).isEqualTo(CheckState.SUCCESS);
        verify(checks).observe(eq(head), eq(CheckState.FAILURE), any());
    }

    @ParameterizedTest
    @CsvSource({"success,PENDING", "failure,FAILURE", "cancelled,CANCELLED"})
    void shouldRecoverTheRollupAtSyncWithoutBlockingTheRepository(String conclusion, CheckState state)
            throws Exception {
        sync(openWork(Instant.parse(VERSION)));
        String head = Objects.requireNonNull(stored().getHeadRefOid());
        var request = rollup(head, GHStatusState.SUCCESS);
        when(request.read(any(), any(), any(), eq(GitHubContent.Waiter.INBOX)))
                .thenReturn(new GitHubContent.Failed(GitHubContent.Failure.UNAVAILABLE));
        var service = syncServiceReading(request);
        var handler = suiteHandler(service, application.getBean(GitHubHeadCheckProcessor.class));
        var delivery = new InterruptedDelivery(application, workspace.getId());

        assertThat(delivery.handle(handler, SUITE, suite(head, conclusion))).isEqualTo("DONE");
        assertThat(stored().getHeadCheckState()).isEqualTo(state);
        assertThat(stored().countsKnown()).isTrue();
        assertThat(delivery.handle(handler, SUITE, suite("b".repeat(40), "success")))
                .isEqualTo("DONE");

        service.rereadPullRequests(workspace.getId(), repository);
        assertThat(stored().getHeadCheckState()).isEqualTo(CheckState.SUCCESS);
        assertThat(numbersToReread()).isEmpty();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldFinishWhenTheConnectionOrPullRequestIsGone(boolean ended) throws Exception {
        sync(openWork(Instant.parse(VERSION)));
        String head = Objects.requireNonNull(stored().getHeadRefOid());
        var request = mock(GitHubContent.class);
        when(request.read(any(), any(), any(), any())).thenAnswer(call -> {
            if (ended)
                ConnectionFixtures.end(
                        application.getBean(ConnectionLifecycle.class),
                        connections.findByWorkspaceId(workspace.getId()).getFirst());
            return new GitHubContent.Failed(ended ? GitHubContent.Failure.ENDED : GitHubContent.Failure.NOT_FOUND);
        });
        var handler = suiteHandler(syncServiceReading(request), application.getBean(GitHubHeadCheckProcessor.class));
        var delivery = new InterruptedDelivery(application, workspace.getId());

        String result = delivery.handle(handler, SUITE, suite(head, "success"));
        if (ended) {
            assertThat(result).isEqualTo("QUEUED");
            result = delivery.handleAgain(handler);
        }
        assertThat(result).isEqualTo("DONE");
        verify(request).read(any(), any(), any(), any());
    }

    private GitHubCheckSuiteEventHandler suiteHandler(
            GitHubPullRequestSyncService service, GitHubHeadCheckProcessor checks) {
        return new GitHubCheckSuiteEventHandler(
                application.getBean(ProcessingContextFactory.class),
                checks,
                service,
                pullRequests,
                mock(GitHubCommitCheckRuns.class),
                application.getBean(HeadCheckRunsRecorder.class),
                application.getBean(GitHubApp.class),
                application.getBean(TransactionTemplate.class));
    }

    private byte[] suite(String head, String conclusion) throws IOException {
        var event = json("check_suite.completed");
        event.set("repository", json(Partial.REVIEW.fixture).get("repository"));
        ((ObjectNode) event.path("check_suite")).put("head_sha", head).put("conclusion", conclusion);
        return objectMapper.writeValueAsBytes(event);
    }

    private GitHubContent rollup(String head, GHStatusState state) {
        var pull = openPullRequest();
        pull.setHeadRefOid(head);
        var commit = new GHCommit();
        commit.setOid(head);
        var rollup = new GHStatusCheckRollup();
        rollup.setState(state);
        commit.setStatusCheckRollup(rollup);
        var node = new GHPullRequestCommit();
        node.setCommit(commit);
        Objects.requireNonNull(pull.getCommits()).setNodes(List.of(node));
        return requestAnsweredWith(pull);
    }

    /** The service of the sync, with GitHub's side replaced by {@code request}. */
    private GitHubPullRequestSyncService syncServiceReading(GitHubContent request) {
        return syncServiceReading(request, processor);
    }

    private GitHubPullRequestSyncService syncServiceReading(GitHubContent request, GitHubPullRequestProcessor writer) {
        GitHubGraphQlClientProvider clients = mock(GitHubGraphQlClientProvider.class);
        var reads = new GitHubReads(sources, request, model, mock(GitHubGraphQlSyncCoordinator.class));
        return new GitHubPullRequestSyncService(
                repositories,
                pullRequests,
                clients,
                writer,
                timelineRecorder,
                new GitHubClosingIssueClient(reads),
                mock(GitHubPullRequestPages.class),
                sourceWrites,
                syncProperties,
                new SyncSchedulerProperties(7, "0 0 3 * * *", 15, null, null),
                mock(GitHubExceptionClassifier.class),
                mock(GitHubGraphQlSyncCoordinator.class),
                reads);
    }

    private GitHubContent requestAnsweredWith(GHPullRequest pullRequest) {
        var request = mock(GitHubContent.class);
        when(request.read(any(), any(), any(), any())).thenReturn(answer(pullRequest));
        return request;
    }

    private GitHubContent.Data answer(GHPullRequest pullRequest) {
        var data = Map.of("repository", Map.of("pullRequest", pullRequest));
        return new GitHubContent.Data(model.mapper().writeValueAsString(data), List.of());
    }

    private static GHIssueConnection closing(int number) {
        GHIssue issue = new GHIssue();
        issue.setNumber(number);
        GHPageInfo page = new GHPageInfo();
        page.setHasNextPage(false);
        GHIssueConnection references = new GHIssueConnection();
        references.setNodes(List.of(issue));
        references.setPageInfo(page);
        return references;
    }

    private void saveIssue(int number) {
        Issue issue = new Issue();
        issue.setNativeId(9_100L + number);
        issue.setNumber(number);
        issue.setTitle("Issue #" + number);
        issue.setState(GitHubWork.State.OPEN);
        issue.setRepository(repository);
        issue.setServerId(Objects.requireNonNull(repository.getServerId()));
        issues.save(issue);
    }

    /** The version that a review of the stored pull request names. */
    private String version() {
        PullRequest pullRequest = stored();
        return ScmVersion.pullRequest(
                        Objects.requireNonNull(pullRequest.getBaseRefOid()),
                        Objects.requireNonNull(pullRequest.getHeadRefOid()),
                        pullRequest.getTitle(),
                        pullRequest.getBody())
                .value();
    }

    private Map<String, @Nullable Object> opened() {
        return fixtureRows.queryForMap(
                """
                SELECT e.item_version, e.pending_fence FROM item_event e
                JOIN item i ON i.id = e.item_id AND i.workspace_id = e.workspace_id
                WHERE e.name = 'github.pull_request.opened' AND i.kind='github.pull_request' AND i.native_id=? AND i.server_id=?
                """, Long.toString(Objects.requireNonNull(stored().getNativeId())), stored().getServerId());
    }

    private long edits() {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                """
                SELECT count(*) FROM item_event e
                JOIN item i ON i.id = e.item_id AND i.workspace_id = e.workspace_id
                WHERE e.name = 'github.pull_request.edited' AND i.kind='github.pull_request' AND i.native_id=? AND i.server_id=?
                """,
                Long.class,
                Long.toString(Objects.requireNonNull(stored().getNativeId())),
                stored().getServerId()));
    }

    private void assertCounts(int commits, int additions, int deletions, int changedFiles) {
        PullRequest pullRequest = stored();
        assertThat(pullRequest.countsKnown()).isTrue();
        assertThat(List.of(
                        pullRequest.getCommits(),
                        pullRequest.getAdditions(),
                        pullRequest.getDeletions(),
                        pullRequest.getChangedFiles()))
                .containsExactly(commits, additions, deletions, changedFiles);
    }

    private PullRequest stored() {
        return pullRequests.findByRepositoryIdAndNumber(repository.getId(), 1).orElseThrow();
    }

    /** The column itself: {@link PullRequest#isMerged} also reads the merge time. */
    private boolean mergedFlag() {
        return Boolean.TRUE.equals(fixtureRows.queryForObject(
                "SELECT merged FROM github.pull_request WHERE id = ?", Boolean.class, stored().getId()));
    }

    private List<Integer> numbersToReread() {
        return pullRequests.findNumbersToReread(
                workspace.getId(), repository.getId(), Instant.parse(VERSION), Limit.of(20));
    }

    private void sync(ObjectNode pullRequest) {
        processor.process(
                objectMapper.treeToValue(pullRequest, GitHubPullRequestDTO.class),
                ProcessingContext.forSync(workspace.getId(), repository, IdentityProviderType.GITHUB));
    }

    /** An event of the pull request itself, which carries all of it. */
    private void webhook(ObjectNode pullRequest) {
        processor.process(
                objectMapper.treeToValue(pullRequest, GitHubPullRequestDTO.class),
                ProcessingContext.forWebhook(workspace.getId(), repository, "edited", IdentityProviderType.GITHUB));
    }

    private void receive(Partial event, ObjectNode pullRequest) throws IOException {
        ObjectNode payload = json(event.fixture);
        payload.set("repository", json(Partial.REVIEW.fixture).get("repository"));
        payload.set("pull_request", pullRequest);
        switch (event) {
            case REVIEW ->
                handleIn(
                        workspace.getId(),
                        reviews,
                        objectMapper.treeToValue(payload, GitHubPullRequestReviewEventDTO.class));
            case REVIEW_COMMENT ->
                handleIn(
                        workspace.getId(),
                        reviewComments,
                        objectMapper.treeToValue(payload, GitHubPullRequestReviewCommentEventDTO.class));
            case REVIEW_THREAD ->
                handleIn(
                        workspace.getId(),
                        reviewThreads,
                        objectMapper.treeToValue(payload, GitHubPullRequestReviewThreadEventDTO.class));
        }
    }

    /** The merged pull request as these events carry it. */
    private ObjectNode merged(String updatedAt) throws IOException {
        ObjectNode pullRequest = (ObjectNode) json(Partial.REVIEW.fixture).get("pull_request");
        assertThat(pullRequest.has("merged")).isFalse();
        assertThat(pullRequest.has("commits")).isFalse();
        return pullRequest
                .put("state", "closed")
                .put("closed_at", MERGED_AT)
                .put("merged_at", MERGED_AT)
                .put("updated_at", updatedAt);
    }

    /** The same pull request with everything that a read of it gives. */
    private ObjectNode whole(String updatedAt, int commits) throws IOException {
        return merged(updatedAt)
                .put("merged", true)
                .put("commits", commits)
                .put("additions", 20)
                .put("deletions", 9)
                .put("changed_files", 4);
    }

    private ObjectNode json(String fixture) throws IOException {
        return (ObjectNode) objectMapper.readTree(new ClassPathResource("integrations/github/" + fixture + ".json")
                .getContentAsString(StandardCharsets.UTF_8));
    }
}
