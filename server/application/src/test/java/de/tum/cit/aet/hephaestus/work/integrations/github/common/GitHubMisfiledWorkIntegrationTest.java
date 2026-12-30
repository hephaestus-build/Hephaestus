package de.tum.cit.aet.hephaestus.work.integrations.github.common;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.GitHubIssueProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.dto.GitHubIssueDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment.GitHubIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment.dto.GitHubIssueCommentEventDTO.GitHubCommentDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.GitHubPullRequestProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequest.dto.GitHubPullRequestDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewcomment.GitHubPullRequestReviewCommentProcessor;
import de.tum.cit.aet.hephaestus.work.integrations.github.pullrequestreviewcomment.dto.GitHubPullRequestReviewCommentEventDTO.GitHubReviewCommentDTO;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemRegistration;
import de.tum.cit.aet.hephaestus.work.workspace.RepositoryToMonitorRepository;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import tools.jackson.databind.ObjectMapper;

/**
 * Issues and pull requests that an earlier version filed under a repository row that a renamed repository left
 * behind. Work that no workspace registered moves to the repository that GitHub reports. Work that a workspace
 * registered, as on the deployment where this happened, keeps its row and is skipped, because an item's parent
 * never changes.
 */
class GitHubMisfiledWorkIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private GitHubPullRequestProcessor pullRequests;

    @Autowired
    private GitHubIssueProcessor issueProcessor;

    @Autowired
    private GitHubIssueCommentProcessor comments;

    @Autowired
    private GitHubPullRequestReviewCommentProcessor reviewComments;

    @Autowired
    private IssueRepository issues;

    @Autowired
    private ItemIndexService items;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    private RepositoryToMonitorRepository monitors;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private MeterRegistry meters;

    @Autowired
    private ObjectMapper mapper;

    private Workspace workspace;
    private Repository renamed;
    private Repository current;

    @BeforeEach
    void setUp() {
        String owner = "misfiled-" + UUID.randomUUID().toString().substring(0, 8);
        workspace = WorkspaceTestFixtures.persistInstallationWorkspace(
                workspaces,
                connections,
                WorkspaceTestFixtures.installationWorkspace(
                        ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE), owner),
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        renamed = repository(owner + "/source-archive");
        current = repository(owner + "/source");
    }

    @Test
    void shouldRefuseAFirstWriteWhenTheContextNamesAnotherProvider() {
        var scope = sync(current);
        var other = new ProcessingContext(
                workspace.getId(),
                current,
                current.getProviderId() + 1,
                IdentityProviderType.GITHUB,
                scope.observedAt(),
                scope.correlationId(),
                null,
                scope.source(),
                null);
        long nativeId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        assertThat(pullRequests.process(pullRequest(nativeId, 68, "2026-10-01T09:00:00Z"), other))
                .isNull();
        assertThat(issueProcessor.process(issue(nativeId, 69, "2026-10-01T09:00:00Z"), other))
                .isNull();
        assertThat(issues.findByRepositoryIdAndNumber(current.getId(), 69)).isEmpty();
    }

    @Test
    void shouldSkipAMisfiledPullRequestThatAWorkspaceAlreadyRegistered() {
        long nativeId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        double skipped = count("pull_request", "skipped", "itemRegistered");
        var misfiled = Objects.requireNonNull(
                pullRequests.process(pullRequest(nativeId, 40, "2026-10-01T09:00:00Z"), sync(renamed)));
        assertThat(parentOf(ScmItemEvents.PULL_REQUEST, misfiled.getId())).isEqualTo(itemOf(renamed));

        assertThat(pullRequests.process(pullRequest(nativeId, 40, "2026-10-02T09:00:00Z"), sync(current)))
                .isNull();

        assertThat(repositoryOf(misfiled.getId())).isEqualTo(renamed.getId());
        assertThat(parentOf(ScmItemEvents.PULL_REQUEST, misfiled.getId())).isEqualTo(itemOf(renamed));
        assertThat(count("pull_request", "skipped", "itemRegistered")).isEqualTo(skipped + 1);
    }

    @Test
    void shouldSkipAMisfiledIssueThatAWorkspaceAlreadyRegistered() {
        long nativeId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        double skipped = count("issue", "skipped", "itemRegistered");
        var misfiled = Objects.requireNonNull(
                issueProcessor.process(issue(nativeId, 41, "2026-10-01T09:00:00Z"), sync(renamed)));
        assertThat(parentOf(ScmItemEvents.ISSUE, misfiled.getId())).isEqualTo(itemOf(renamed));

        assertThat(issueProcessor.process(issue(nativeId, 41, "2026-10-02T09:00:00Z"), sync(current)))
                .isNull();
        assertThat(count("issue", "skipped", "itemRegistered")).isEqualTo(skipped + 1);

        assertThat(repositoryOf(misfiled.getId())).isEqualTo(renamed.getId());
        assertThat(parentOf(ScmItemEvents.ISSUE, misfiled.getId())).isEqualTo(itemOf(renamed));
    }

    @Test
    void shouldNotStubAnIssueForACommentWhileItsRowStaysUnderTheRenamedRepository() {
        long nativeId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        Objects.requireNonNull(issueProcessor.process(issue(nativeId, 44, "2026-10-01T09:00:00Z"), sync(renamed)));
        double skipped = count("issue", "skipped", "itemRegistered");
        var comment = new GitHubCommentDTO(
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                "comment-node",
                "https://github.com/" + current.getNameWithOwner() + "/issues/44#issuecomment-1",
                "A comment",
                null,
                "OWNER",
                Instant.parse("2026-10-02T09:00:00Z"),
                Instant.parse("2026-10-02T09:00:00Z"));

        assertThat(comments.processWithParentCreation(
                        comment, issue(nativeId, 44, "2026-10-02T09:00:00Z"), sync(current)))
                .isNull();

        assertThat(issues.findByRepositoryIdAndNumber(current.getId(), 44)).isEmpty();
        assertThat(count("issue", "skipped", "itemRegistered")).isEqualTo(skipped + 1);
    }

    @Test
    void shouldNotStubAPullRequestForAReviewCommentWhileItsRowStaysUnderTheRenamedRepository() {
        long nativeId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        Objects.requireNonNull(pullRequests.process(pullRequest(nativeId, 45, "2026-10-01T09:00:00Z"), sync(renamed)));
        double skipped = count("pull_request", "skipped", "itemRegistered");
        var comment = new GitHubReviewCommentDTO(
                ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE),
                "review-comment-node",
                "@@ -1 +1 @@",
                "README.md",
                "A review comment",
                "https://github.com/" + current.getNameWithOwner() + "/pull/45#discussion_r1",
                null,
                Instant.parse("2026-10-02T09:00:00Z"),
                Instant.parse("2026-10-02T09:00:00Z"),
                null,
                null,
                null,
                "OWNER",
                1,
                1,
                null,
                null,
                "RIGHT",
                null,
                null,
                false);

        assertThat(reviewComments.processCreatedWithParentCreation(
                        comment, pullRequest(nativeId, 45, "2026-10-02T09:00:00Z"), sync(current)))
                .isNull();

        assertThat(issues.findByRepositoryIdAndNumber(current.getId(), 45)).isEmpty();
        assertThat(count("pull_request", "skipped", "itemRegistered")).isEqualTo(skipped + 1);
    }

    @Test
    void shouldMoveAMisfiledIssueThatNoWorkspaceRegistered() {
        Repository unmonitored = repository(renamed.getNameWithOwner() + "-old", false);
        long nativeId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        double moved = count("issue", "moved", "none");
        var misfiled = Objects.requireNonNull(
                issueProcessor.process(issue(nativeId, 43, "2026-10-01T09:00:00Z"), sync(unmonitored)));
        assertThat(parentOf(ScmItemEvents.ISSUE, misfiled.getId())).isNull();

        var synced = issueProcessor.process(issue(nativeId, 43, "2026-10-02T09:00:00Z"), sync(current));

        assertThat(synced).isNotNull();
        assertThat(synced.getId()).isEqualTo(misfiled.getId());
        assertThat(repositoryOf(misfiled.getId())).isEqualTo(current.getId());
        assertThat(count("issue", "moved", "none")).isEqualTo(moved + 1);
    }

    @Test
    void shouldSkipAndCountAMisfiledIssueWhoseRepositoryAlreadyHasTheNumber() {
        long nativeId = ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
        Repository unmonitored = repository(renamed.getNameWithOwner() + "-older", false);
        double skipped = count("issue", "skipped", "idHeldByAnotherRepository");
        var misfiled = Objects.requireNonNull(
                issueProcessor.process(issue(nativeId, 42, "2026-10-01T09:00:00Z"), sync(unmonitored)));
        var other = Objects.requireNonNull(issueProcessor.process(
                issue(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE), 42, "2026-10-01T09:00:00Z"),
                sync(current)));

        assertThat(issueProcessor.process(issue(nativeId, 42, "2026-10-02T09:00:00Z"), sync(current)))
                .isNull();

        assertThat(repositoryOf(misfiled.getId())).isEqualTo(unmonitored.getId());
        assertThat(issues.findById(other.getId()).orElseThrow().getNativeId()).isNotEqualTo(nativeId);
        assertThat(count("issue", "skipped", "idHeldByAnotherRepository")).isEqualTo(skipped + 1);
    }

    private Repository repository(String nameWithOwner) {
        return repository(nameWithOwner, true);
    }

    private Repository repository(String nameWithOwner, boolean monitored) {
        var repository = new Repository();
        repository.setNativeId(ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE));
        repository.setProviderId(Objects.requireNonNull(
                IdentityProviderFixtures.gitHub(providers).getId()));
        repository.setName(nameWithOwner.substring(nameWithOwner.indexOf('/') + 1));
        repository.setNameWithOwner(nameWithOwner);
        repository.setHtmlUrl("https://github.com/" + nameWithOwner);
        repository.setDefaultBranch("main");
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository.setPushedAt(Instant.now());
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repository = repositories.saveAndFlush(repository);
        if (monitored)
            monitors.saveAndFlush(
                    WorkspaceTestFixtures.repositoryMonitor(workspace, nameWithOwner, repository.getNativeId()));
        return repository;
    }

    private ProcessingContext sync(Repository repository) {
        return ProcessingContext.forSync(workspace.getId(), repository, IdentityProviderType.GITHUB);
    }

    private long itemOf(Repository repository) {
        return items.importRoot(
                        new ItemRegistration(
                                workspace.getId(), ScmItemEvents.REPOSITORY, repository.getId(), null, null),
                        Objects.requireNonNull(workspace.getMembershipConnectionId()))
                .itemId();
    }

    private @Nullable Long parentOf(ItemKind kind, long sourceId) {
        return items.findSource(workspace.getId(), kind.value(), sourceId)
                .map(ItemRef::parentId)
                .orElse(null);
    }

    private long repositoryOf(long issueId) {
        return Objects.requireNonNull(issues.findById(issueId).orElseThrow().getRepository())
                .getId();
    }

    private double count(String type, String outcome, String reason) {
        var counter = meters.find("github.misfiled.work")
                .tag("type", type)
                .tag("outcome", outcome)
                .tag("reason", reason)
                .counter();
        return counter == null ? 0 : counter.count();
    }

    private GitHubPullRequestDTO pullRequest(long id, int number, String updatedAt) {
        return mapper.readValue(
                """
                {"id": %d, "number": %d, "title": "Moved work", "body": "", "state": "open",
                 "html_url": "https://github.com/%s/pull/%d", "created_at": "2026-10-01T09:00:00Z",
                 "updated_at": "%s", "draft": false, "merged": false, "locked": false, "additions": 0,
                 "deletions": 0, "changed_files": 0, "commits": 1, "comments": 0, "review_comments": 0,
                 "head": {"ref": "feature", "sha": "1111111111111111111111111111111111111111"},
                 "base": {"ref": "main", "sha": "2222222222222222222222222222222222222222"}}
                """.formatted(id, number, current.getNameWithOwner(), number, updatedAt), GitHubPullRequestDTO.class);
    }

    private GitHubIssueDTO issue(long id, int number, String updatedAt) {
        return mapper.readValue(
                """
                {"id": %d, "number": %d, "title": "Moved work", "body": "", "state": "open",
                 "html_url": "https://github.com/%s/issues/%d", "comments": 0, "locked": false,
                 "created_at": "2026-10-01T09:00:00Z", "updated_at": "%s"}
                """.formatted(id, number, current.getNameWithOwner(), number, updatedAt), GitHubIssueDTO.class);
    }
}
