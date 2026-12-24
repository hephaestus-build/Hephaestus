package de.tum.cit.aet.hephaestus.work.scm.domain.capture;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.IssueEvidenceVersion;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.events.ScmEventPayload;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

class LinkedWorkItemContentSourceIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private IssueRepository issueRepository;

    @Autowired
    private PullRequestRepository pullRequestRepository;

    @Autowired
    private RepositoryRepository repositoryRepository;

    @Autowired
    private IdentityProviderRepository gitProviderRepository;

    @Autowired
    private IssueContentSource issueContentSource;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private IssueEvidenceVersion versions;

    @Autowired
    private TransactionTemplate transactions;

    private IdentityProvider provider;
    private Repository repository;
    private long nativeIdSeq = 11_000L;

    @BeforeEach
    void setUp() {
        // A server of this test alone, so its repositories need no names of their own.
        provider = IdentityProviderFixtures.provider(
                gitProviderRepository,
                IdentityProviderType.GITLAB,
                "https://" + Unique.name("gitlab") + ".example.test");
        repository = persistRepository("acme/web");
    }

    private Repository persistRepository(String nameWithOwner) {
        Repository created = new Repository();
        created.setNativeId(nextNativeId());
        created.setProviderId(Objects.requireNonNull(provider.getId()));
        created.setName(nameWithOwner.substring(nameWithOwner.indexOf('/') + 1));
        created.setNameWithOwner(nameWithOwner);
        created.setHtmlUrl("https://gitlab.example.com/" + nameWithOwner);
        created.setVisibility(Repository.Visibility.PUBLIC);
        created.setDefaultBranch("main");
        created.setCreatedAt(Instant.now());
        created.setUpdatedAt(Instant.now());
        created.setPushedAt(Instant.now());
        return repositoryRepository.save(created);
    }

    @Test
    void shouldCountAParentsChildrenWithClosedOnesAsCompleted() throws Exception {
        Issue epic = persistIssue(1, Issue.State.OPEN, null);
        Issue other = persistIssue(2, Issue.State.OPEN, null);
        Repository otherRepository = persistRepository("acme/api");
        Issue sameNumberElsewhere = persistIssue(otherRepository, 1, Issue.State.OPEN, null);
        persistIssue(otherRepository, 3, Issue.State.CLOSED, sameNumberElsewhere);
        persistIssue(3, Issue.State.CLOSED, epic);
        persistIssue(4, Issue.State.OPEN, epic);
        persistIssue(5, Issue.State.CLOSED, other);
        Issue deleted = persistIssue(8, Issue.State.CLOSED, epic);
        deleted.setDeletedAt(Instant.now());
        issueRepository.save(deleted);
        PullRequest mr = new PullRequest();
        mr.setNativeId(nextNativeId());
        mr.setProviderId(Objects.requireNonNull(provider.getId()));
        mr.setNumber(6);
        mr.setTitle("MR !6");
        mr.setState(Issue.State.MERGED);
        mr.setHtmlUrl("https://gitlab.example.com/acme/web/-/merge_requests/6");
        mr.setRepository(repository);
        mr.setParentIssue(epic);
        pullRequestRepository.save(mr);

        Issue childless = persistIssue(9, Issue.State.OPEN, null);
        IssueRepository.ChildRollup rollup =
                issueRepository.countChildrenByParentIssueId(epic.getId(), Issue.State.CLOSED);
        IssueRepository.ChildRollup none =
                issueRepository.countChildrenByParentIssueId(childless.getId(), Issue.State.CLOSED);

        assertThat(rollup.getTotal()).isEqualTo(2);
        assertThat(rollup.getCompleted()).isEqualTo(1);
        assertThat(none.getTotal()).isZero();
        assertThat(none.getCompleted()).isZero();

        JsonNode captured = captureIssueMetadata(epic);
        assertThat(captured.get("sub_issues_total").asLong()).isEqualTo(2);
        assertThat(captured.get("sub_issues_completed").asLong()).isEqualTo(1);
        assertThat(captured.get("sub_issues_source").asString()).isEqualTo("children");
    }

    @Test
    void shouldLeaveDirectCountsUnknownWhenTheLastStoredChildIsRemoved() throws Exception {
        Issue parent = persistIssue(10, Issue.State.OPEN, null);
        Issue child = persistIssue(11, Issue.State.CLOSED, parent);

        assertThat(captureIssueMetadata(parent).get("sub_issues_total").asLong())
                .isEqualTo(1);
        child.setParentIssue(null);
        issueRepository.save(child);

        JsonNode captured = captureIssueMetadata(parent);
        assertThat(captured.get("sub_issues_total").isNull()).isTrue();
        assertThat(captured.get("sub_issues_completed").isNull()).isTrue();
        assertThat(captured.has("sub_issues_source")).isFalse();
    }

    private JsonNode captureIssueMetadata(Issue issue) {
        return Objects.requireNonNull(transactions.execute(status -> {
            var current = issueRepository.findByIdWithRepository(issue.getId()).orElseThrow();
            var job = ScmCaptureFixtures.context(
                    objectMapper.createObjectNode().put("issue_id", current.getId()), 1L, true);
            var pinned = ScmCaptureFixtures.withVersion(job, versions.of(ScmEventPayload.IssueData.from(current)));
            var captured = issueContentSource.capture(pinned, Set.of(IssueContentSource.CORE));
            assertThat(captured.files()).containsKey("context/metadata.json");
            return objectMapper.readTree(Objects.requireNonNull(captured.files().get("context/metadata.json")));
        }));
    }

    @Test
    void shouldListTheIssuesAPullRequestClosesWithTheirLabelsInNumberOrder() {
        Issue later = persistIssue(20, Issue.State.OPEN, null);
        Issue earlier = persistIssue(10, Issue.State.CLOSED, null);
        persistIssue(30, Issue.State.OPEN, null);
        PullRequest mr = new PullRequest();
        mr.setNativeId(nextNativeId());
        mr.setProviderId(Objects.requireNonNull(provider.getId()));
        mr.setNumber(7);
        mr.setTitle("MR !7");
        mr.setState(Issue.State.OPEN);
        mr.setHtmlUrl("https://gitlab.example.com/acme/web/-/merge_requests/7");
        mr.setRepository(repository);
        mr.replaceClosingIssues(Set.of(later, earlier));
        mr = pullRequestRepository.save(mr);

        // Read outside any transaction, as the projection does.
        List<Issue> closing = pullRequestRepository.findClosingIssuesById(mr.getId());

        assertThat(closing).extracting(Issue::getNumber).containsExactly(10, 20);
        assertThat(closing.get(0).getLabels()).isEmpty();
    }

    @Test
    void shouldLeaveOutAClosingIssueOfAnotherRepositoryEvenWhenItsNumberIsTakenHere() {
        Repository other = persistRepository("acme/api");
        Issue foreign = persistIssue(other, 7, Issue.State.OPEN, null);
        persistIssue(repository, 7, Issue.State.OPEN, null);
        Issue closing = persistIssue(repository, 10, Issue.State.OPEN, null);
        PullRequest mr = new PullRequest();
        mr.setNativeId(nextNativeId());
        mr.setProviderId(Objects.requireNonNull(provider.getId()));
        mr.setNumber(8);
        mr.setTitle("MR !8");
        mr.setState(Issue.State.OPEN);
        mr.setHtmlUrl("https://gitlab.example.com/acme/web/-/merge_requests/8");
        mr.setRepository(repository);
        mr.replaceClosingIssues(Set.of(foreign, closing));
        mr = pullRequestRepository.save(mr);

        List<Issue> candidates = pullRequestRepository.findClosingIssuesById(mr.getId());

        assertThat(candidates).extracting(Issue::getId).containsExactly(closing.getId());
        assertThat(pullRequestRepository.countClosingIssuesById(mr.getId())).isEqualTo(1);
    }

    private long nextNativeId() {
        return nativeIdSeq++;
    }

    private Issue persistIssue(int number, Issue.State state, @Nullable Issue parent) {
        return persistIssue(repository, number, state, parent);
    }

    private Issue persistIssue(Repository owner, int number, Issue.State state, @Nullable Issue parent) {
        Issue issue = new Issue();
        issue.setNativeId(nextNativeId());
        issue.setProviderId(Objects.requireNonNull(provider.getId()));
        issue.setNumber(number);
        issue.setTitle("Issue #" + number);
        issue.setState(state);
        issue.setHtmlUrl(owner.getHtmlUrl() + "/-/issues/" + number);
        issue.setRepository(owner);
        issue.setParentIssue(parent);
        issue.setCreatedAt(Instant.now());
        issue.setUpdatedAt(Instant.now());
        return issueRepository.save(issue);
    }
}
