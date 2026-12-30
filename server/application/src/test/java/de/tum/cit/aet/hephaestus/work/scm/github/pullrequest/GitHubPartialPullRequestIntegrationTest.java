package de.tum.cit.aet.hephaestus.work.scm.github.pullrequest;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.contract.EventSteps;
import de.tum.cit.aet.hephaestus.connections.contract.RepositorySources;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.OpeningAssertions;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlClientProvider;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubGraphQlSyncCoordinator;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubSyncProperties;
import de.tum.cit.aet.hephaestus.work.scm.github.common.listing.GitHubReads;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.GitHubGraphQlConfig;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHIssue;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHIssueConnection;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHPageInfo;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHPullRequest;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHPullRequestCommitConnection;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHPullRequestState;
import de.tum.cit.aet.hephaestus.work.scm.github.issue.GitHubIssueProcessor;
import de.tum.cit.aet.hephaestus.work.scm.github.issue.dto.GitHubIssueDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.issuecomment.GitHubIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.work.scm.github.issuecomment.GitHubIssueCommentSyncService;
import de.tum.cit.aet.hephaestus.work.scm.github.issuecomment.dto.GitHubIssueCommentEventDTO.GitHubCommentDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequest.dto.GitHubPullRequestDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequestreview.GitHubPullRequestReviewEventHandler;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequestreview.GitHubPullRequestReviewSyncService;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequestreview.dto.GitHubPullRequestReviewEventDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequestreviewcomment.GitHubPullRequestReviewCommentEventHandler;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequestreviewcomment.GitHubPullRequestReviewCommentSyncService;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequestreviewcomment.dto.GitHubPullRequestReviewCommentEventDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequestreviewthread.GitHubPullRequestReviewThreadEventHandler;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequestreviewthread.dto.GitHubPullRequestReviewThreadEventDTO;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitor;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.resource.SyncSchedulerProperties;
import java.io.IOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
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
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.domain.Limit;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** The events whose payload carries the pull request without {@code merged} and without its counts. */
class GitHubPartialPullRequestIntegrationTest extends BaseIntegrationTest {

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
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private JdbcTemplate jdbc;

    private Repository repository;
    private Workspace workspace;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        long providerId = Objects.requireNonNull(providers
                .findByTypeAndServerUrl(IdentityProviderType.GITHUB, "https://github.com")
                .orElseGet(
                        () -> providers.save(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.com")))
                .getId());
        Organization organization = new Organization();
        organization.setNativeId(215361191L);
        organization.setProviderId(providerId);
        organization.setLogin("HephaestusTest");
        organization.setName("Hephaestus Test");
        organization.setAvatarUrl("https://avatars.githubusercontent.com/u/215361191?v=4");
        organization.setCreatedAt(Instant.now());
        organization.setUpdatedAt(Instant.now());
        organization = organizations.save(organization);

        repository = new Repository();
        repository.setNativeId(998279771L);
        repository.setProviderId(providerId);
        repository.setName("TestRepository");
        repository.setNameWithOwner("HephaestusTest/TestRepository");
        repository.setHtmlUrl("https://github.com/HephaestusTest/TestRepository");
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository.setDefaultBranch("main");
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repository.setPushedAt(Instant.now());
        repository.setOrganization(organization);
        repository = repositories.save(repository);

        workspace = new Workspace();
        workspace.setWorkspaceSlug("partial-pull-requests");
        workspace.setDisplayName("Partial pull requests");
        workspace.resume();
        workspace.setPublicActivityEnabled(true);
        workspace.setAccountLogin("HephaestusTest");
        workspace.setAccountType(AccountType.ORG);
        workspace = workspaces.save(workspace);
        WorkspaceTestFixtures.connectGitHubApp(connections, workspace, 4711L);
        WorkspaceTestFixtures.linkOrganization(workspace, organization.getId());
        RepositoryToMonitor monitor = new RepositoryToMonitor();
        monitor.setNativeId(repository.getNativeId());
        monitor.setNameWithOwner(repository.getNameWithOwner());
        monitor.setWorkspaceId(workspace.getId());
        WorkspaceTestFixtures.bindMonitor(monitor, WorkspaceTestFixtures.sourceId(workspace.getId()));
        monitors.save(monitor);
    }

    @Autowired
    private GitHubIssueCommentProcessor comments;

    @Autowired
    private GitHubIssueProcessor issueProcessor;

    private OpeningAssertions openings() {
        return new OpeningAssertions(jdbc, workspace.getId(), repository.getId());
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
        openings().assertReviewable("scm.pull_request.opened");
        assertThat(opened().get("item_version")).isEqualTo(version());
        ObjectNode pushed = work.deepCopy().put("updated_at", Instant.now().toString());
        ((ObjectNode) pushed.get("head")).put("sha", "c".repeat(40));
        processor.processSynchronize(
                objectMapper.treeToValue(pushed, GitHubPullRequestDTO.class),
                stored().getHeadRefOid(),
                ProcessingContext.forWebhook(
                        workspace.getId(), repository, "synchronize", IdentityProviderType.GITHUB));
        openings().assertReviewable("scm.pull_request.synchronized");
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
        openings().assertReviewable("scm.pull_request.opened");
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldIgnoreAnOpeningAfterAClosedComment(boolean pull) throws Exception {
        ObjectNode work = openWork(Instant.now().minusSeconds(60));
        comment(work, pull, "closed");
        readWork(work, pull, false);
        openings().assertOpenings(pull, 0);
    }

    @Test
    void shouldKeepTheHeadOfAReviewBetweenACommentAndTheOpening() throws Exception {
        ObjectNode work = openWork(Instant.now().minusSeconds(60));
        comment(work, true, "open");
        ObjectNode newer = work.deepCopy().put("updated_at", Instant.now().toString());
        ((ObjectNode) newer.get("head")).put("sha", "a".repeat(40));
        receive(Partial.REVIEW, newer);
        readWork(work, true, false);
        assertThat(stored().getHeadRefOid()).isEqualTo("a".repeat(40));
        openings().assertOpenings(true, 1);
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
        assertThat(unknown()).isEmpty();
    }

    @ParameterizedTest
    @EnumSource(Partial.class)
    void shouldLeaveTheCountsUnknownUntilASyncReadsTheSameVersion(Partial event) throws Exception {
        receive(event, merged(VERSION));

        assertThat(mergedFlag()).isTrue();
        assertThat(stored().getMergedAt()).isEqualTo(MERGED_AT);
        assertThat(stored().countsKnown()).isFalse();
        assertThat(unknown()).containsExactly(1);

        sync(whole(VERSION, 3));

        assertThat(mergedFlag()).isTrue();
        assertCounts(3, 20, 9, 4);
        assertThat(unknown()).isEmpty();
    }

    @Test
    void shouldForgetTheCountsWhenAThreadEventNamesAnotherHead() throws Exception {
        sync(whole(VERSION, 3));
        ObjectNode pushed = merged("2025-10-28T22:00:00Z");
        ((ObjectNode) pushed.get("head")).put("sha", "b".repeat(40));

        receive(Partial.REVIEW_THREAD, pushed);

        assertThat(stored().getHeadRefOid()).isEqualTo("b".repeat(40));
        assertThat(stored().countsKnown()).isFalse();
        assertThat(unknown()).containsExactly(1);
    }

    @Test
    void shouldKeepAZeroThatAWholeReadGave() throws Exception {
        sync(whole(VERSION, 0).put("additions", 0).put("deletions", 0).put("changed_files", 0));

        assertThat(stored().countsKnown()).isTrue();
        assertThat(unknown()).isEmpty();
        receive(Partial.REVIEW_THREAD, merged("2025-10-28T22:00:00Z"));

        assertCounts(0, 0, 0, 0);
        assertThat(unknown()).isEmpty();
    }

    @Test
    void shouldTakeACountOfAPartialPayloadOnlyWhenTheOthersStand() throws Exception {
        sync(merged(VERSION).put("commits", 3));

        assertThat(stored().countsKnown())
                .as("one count without the others is not the size of the change")
                .isFalse();
        assertThat(unknown()).containsExactly(1);
    }

    /** The release before the read time was stored left such rows: a merge time, no merge and zeros. */
    @Test
    void shouldFillARowOfTheLastReleaseOnce() throws Exception {
        sync(whole(VERSION, 3));
        jdbc.update("""
                UPDATE issue SET is_merged = false, commits = 0, additions = 0, deletions = 0, changed_files = 0,
                    read_whole_at = NULL WHERE id = ?
                """, stored().getId());
        assertThat(stored().isMerged()).isTrue();
        assertThat(stored().countsKnown()).isFalse();
        assertThat(unknown()).containsExactly(1);

        sync(whole(VERSION, 3));

        assertThat(mergedFlag()).isTrue();
        assertCounts(3, 20, 9, 4);
        assertThat(unknown()).isEmpty();
    }

    /** The whole path: the sync finds the row, reads it from GitHub by number and stores what it read. */
    @Test
    void shouldCorrectARowOfTheLastReleaseThroughTheSync() throws Exception {
        sync(whole(VERSION, 3));
        jdbc.update("""
                UPDATE issue SET is_merged = false, commits = 0, additions = 0, deletions = 0, changed_files = 0,
                    read_whole_at = NULL WHERE id = ?
                """, stored().getId());
        assertThat(mergedFlag()).isFalse();
        GitHubContent request = requestAnsweredWith(readFromGitHub());
        var service = syncServiceReading(request);

        service.readUnknownCounts(workspace.getId(), repository);
        service.readUnknownCounts(workspace.getId(), repository);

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
            service.readUnknownCounts(workspace.getId(), repository);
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

        if (fill) service.readUnknownCounts(workspace.getId(), repository);
        else service.refreshPullRequest(workspace.getId(), repository, 1, EventSteps.untracked());

        assertCounts(3, 20, 9, 4);
        assertThat(pullRequests.findClosingIssuesById(stored().getId()))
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
        assertThat(pullRequests.findClosingIssuesById(stored().getId()))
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
        assertThat(pullRequests.findClosingIssuesById(stored().getId()))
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
        assertThat(pullRequests.findClosingIssuesById(stored().getId()))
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

        syncServiceReading(requestAnsweredWith(onGitHub)).readUnknownCounts(workspace.getId(), repository);

        assertThat(opened().get("item_version")).isEqualTo(version());
        assertThat(edits()).isZero();
    }

    @Test
    void shouldRecordAnEditWhenAFillFindsANewerVersion() throws Exception {
        receive(Partial.REVIEW, merged(VERSION));
        GHPullRequest changed = readFromGitHub();
        changed.setBody("Now says why.");
        changed.setUpdatedAt(OffsetDateTime.parse("2025-10-28T22:00:00Z"));

        syncServiceReading(requestAnsweredWith(changed)).readUnknownCounts(workspace.getId(), repository);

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
        jdbc.update("UPDATE issue SET body = '' WHERE id = ?", stored().getId());
        String version = version();

        if (fromWebhook) webhook(whole("2025-10-28T22:00:00Z", 3).putNull("body"));
        else sync(whole("2025-10-28T22:00:00Z", 3).put("body", ""));

        assertThat(stored().getUpdatedAt()).isEqualTo("2025-10-28T22:00:00Z");
        assertThat(version()).isEqualTo(version);
        assertThat(edits()).isZero();
    }

    /** The pull request of {@link #whole}, unchanged on GitHub since the row was stored. */
    private static GHPullRequest readFromGitHub() {
        GHPullRequestCommitConnection commits = new GHPullRequestCommitConnection();
        commits.setTotalCount(3);
        GHPullRequest pullRequest = new GHPullRequest();
        pullRequest.setId("PR_node1");
        pullRequest.setFullDatabaseId(BigInteger.valueOf(2956850041L));
        pullRequest.setNumber(1);
        pullRequest.setTitle("Greet the reader");
        pullRequest.setState(GHPullRequestState.MERGED);
        pullRequest.setCreatedAt(OffsetDateTime.parse("2025-10-28T21:00:00Z"));
        pullRequest.setUpdatedAt(OffsetDateTime.parse(VERSION));
        pullRequest.setClosedAt(OffsetDateTime.parse(MERGED_AT));
        pullRequest.setMergedAt(OffsetDateTime.parse(MERGED_AT));
        pullRequest.setAdditions(20);
        pullRequest.setDeletions(9);
        pullRequest.setChangedFiles(4);
        pullRequest.setCommits(commits);
        return pullRequest;
    }

    @Test
    void shouldListTheUnknownCountsOfLiveWorkUpToTheLimit() throws Exception {
        for (int number = 1; number <= 4; number++) {
            sync(merged(VERSION).put("id", 9_000L + number).put("number", number));
        }
        jdbc.update("UPDATE issue SET deleted_at = now() WHERE repository_id = ? AND number = 4", repository.getId());

        assertThat(unknown()).containsExactlyInAnyOrder(1, 2, 3);
        assertThat(pullRequests.findNumbersWithUnknownCounts(repository.getId(), Limit.of(2)))
                .hasSize(2)
                .isSubsetOf(1, 2, 3);
    }

    /** The service of the sync, with GitHub's side replaced by {@code request}. */
    private GitHubPullRequestSyncService syncServiceReading(GitHubContent request) {
        GitHubGraphQlClientProvider clients = mock(GitHubGraphQlClientProvider.class);
        var reads = new GitHubReads(sources, request, model, mock(GitHubGraphQlSyncCoordinator.class));
        return new GitHubPullRequestSyncService(
                repositories,
                pullRequests,
                clients,
                processor,
                new GitHubClosingIssueClient(reads),
                mock(GitHubPullRequestReviewSyncService.class),
                mock(GitHubPullRequestReviewCommentSyncService.class),
                mock(GitHubIssueCommentProcessor.class),
                mock(GitHubIssueCommentSyncService.class),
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
        issue.setState(Issue.State.OPEN);
        issue.setRepository(repository);
        issue.setProviderId(Objects.requireNonNull(repository.getProviderId()));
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
        return jdbc.queryForMap("""
                SELECT e.item_version, e.pending_fence FROM item_event e
                JOIN item i ON i.id = e.item_id AND i.workspace_id = e.workspace_id
                WHERE e.name = 'scm.pull_request.opened' AND i.source_id = ?
                """, stored().getId());
    }

    private long edits() {
        return Objects.requireNonNull(jdbc.queryForObject("""
                SELECT count(*) FROM item_event e
                JOIN item i ON i.id = e.item_id AND i.workspace_id = e.workspace_id
                WHERE e.name = 'scm.pull_request.edited' AND i.source_id = ?
                """, Long.class, stored().getId()));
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
        return Boolean.TRUE.equals(
                jdbc.queryForObject("SELECT is_merged FROM issue WHERE id = ?", Boolean.class, stored().getId()));
    }

    private List<Integer> unknown() {
        return pullRequests.findNumbersWithUnknownCounts(repository.getId(), Limit.of(20));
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
        return (ObjectNode) objectMapper.readTree(
                new ClassPathResource("github/" + fixture + ".json").getContentAsString(StandardCharsets.UTF_8));
    }
}
