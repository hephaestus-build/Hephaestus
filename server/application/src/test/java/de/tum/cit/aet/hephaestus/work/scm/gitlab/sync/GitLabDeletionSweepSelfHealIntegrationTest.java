package de.tum.cit.aet.hephaestus.work.scm.gitlab.sync;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.StoredItem;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/**
 * Proves the reversibility the GitLab deletion sweep depends on: a tombstoned issue or merge request
 * that reappears upstream is revived by the ordinary upsert. The GitLab issue and merge-request
 * processors persist through the same shared {@code IssueRepository.upsertCore} /
 * {@code PullRequestRepository.upsertCore} that {@code GitLabDeletionSweepService} relies on, and both
 * clear {@code deleted_at} — so the next ordinary sync heals a sweep that tombstoned on bad data,
 * without operator intervention. An item that nobody edits gets no upsert: the next sweep whose complete list names its
 * ID shows it again.
 */
@Tag("integration")
class GitLabDeletionSweepSelfHealIntegrationTest extends BaseIntegrationTest {

    /** An instance of its own, so the recorded names and ids belong to this test alone. */
    private final String gitLabUrl = "https://" + Unique.name("gitlab") + ".example.test";

    private static final long PROVIDER_NATIVE = 1L;

    @Autowired
    private IssueRepository issueRepository;

    @Autowired
    private PullRequestRepository pullRequestRepository;

    @Autowired
    private RepositoryRepository repositoryRepository;

    @Autowired
    private OrganizationRepository organizationRepository;

    @Autowired
    private IdentityProviderRepository providerRepository;

    private Repository repository;
    private long providerId;

    @BeforeEach
    void setUp() {
        IdentityProvider provider =
                IdentityProviderFixtures.provider(providerRepository, IdentityProviderType.GITLAB, gitLabUrl);
        Long savedProviderId = provider.getId();
        assertNotNull(savedProviderId);
        providerId = savedProviderId;

        Organization org = new Organization();
        org.setNativeId(PROVIDER_NATIVE);
        org.setLogin("acme");
        org.setName("Acme");
        org.setAvatarUrl("");
        org.setHtmlUrl("https://gitlab.com/acme");
        org.setCreatedAt(Instant.now());
        org.setUpdatedAt(Instant.now());
        org.setProviderId(Objects.requireNonNull(provider.getId()));
        org = organizationRepository.save(org);

        repository = new Repository();
        repository.setNativeId(555L);
        repository.setName("widgets");
        repository.setNameWithOwner("acme/widgets");
        repository.setHtmlUrl("https://gitlab.com/acme/widgets");
        repository.setVisibility(Repository.Visibility.PRIVATE);
        repository.setDefaultBranch("main");
        repository.setCreatedAt(Instant.now());
        repository.setUpdatedAt(Instant.now());
        repository.setPushedAt(Instant.now());
        repository.setOrganization(org);
        repository.setProviderId(Objects.requireNonNull(provider.getId()));
        repository = repositoryRepository.save(repository);
    }

    @Test
    void tombstonedIssueIsRevivedWhenTheUpstreamUpsertSeesItAgain() {
        int number = 5;
        upsertIssue(number);
        assertThat(visible(issueRepository.findStoredIssues(repository.getId())))
                .containsExactly(number);

        int tombstoned = issueRepository.tombstoneIssuesByRepositoryIdAndNumbers(
                repository.getId(), List.of(number), Instant.now());
        assertThat(tombstoned).isEqualTo(1);
        assertThat(visible(issueRepository.findStoredIssues(repository.getId())))
                .isEmpty();

        // Upstream hands the issue back through the ordinary upsert path.
        upsertIssue(number);

        assertThat(visible(issueRepository.findStoredIssues(repository.getId())))
                .containsExactly(number);
    }

    @Test
    void shouldShowOnlyTheHiddenIssueWithTheListedId() {
        upsertIssue(5);
        upsertMergeRequest(5);
        Instant hiddenAt = Instant.now().minusSeconds(60);
        issueRepository.tombstoneIssuesByRepositoryIdAndNumbers(repository.getId(), List.of(5), hiddenAt);
        issueRepository.tombstonePullRequestsByRepositoryIdAndNumbers(repository.getId(), List.of(5), hiddenAt);
        Instant beforeListing = Instant.now();

        assertThat(issueRepository.findStoredIssues(repository.getId()))
                .singleElement()
                .satisfies(item -> {
                    assertThat(item.nativeId()).isEqualTo(1005L);
                    assertThat(item.deletedAt()).isNotNull();
                });
        assertThat(issueRepository.findStoredPullRequests(repository.getId()))
                .extracting(StoredItem::nativeId)
                .containsExactly(2005L);
        // GitLab gave the number 5 to a new issue: another ID, so the list does not name the hidden one.
        assertThat(issueRepository.showIssues(repository.getId(), providerId, List.of(7777L), beforeListing))
                .isZero();
        assertThat(issueRepository.showIssues(repository.getId(), providerId, List.of(1005L, 2005L), beforeListing))
                .isEqualTo(1);

        assertThat(visible(issueRepository.findStoredIssues(repository.getId())))
                .containsExactly(5);
        assertThat(visible(issueRepository.findStoredPullRequests(repository.getId())))
                .isEmpty();
        assertThat(issueRepository.showPullRequests(
                        repository.getId(), providerId, List.of(1005L, 2005L), beforeListing))
                .isEqualTo(1);
        assertThat(visible(issueRepository.findStoredPullRequests(repository.getId())))
                .containsExactly(5);
    }

    @Test
    void shouldKeepAConfidentialIssueHiddenWhenAListNamesItsId() {
        upsertIssue(5);
        issueRepository.tombstoneConfidentialIssue(
                Objects.requireNonNull(repository.getId()),
                5,
                providerId,
                1005L,
                null,
                Instant.now().minusSeconds(60));
        Instant beforeListing = Instant.now();

        assertThat(issueRepository.findStoredIssues(repository.getId()))
                .extracting(StoredItem::confidential)
                .containsExactly(true);
        assertThat(issueRepository.showIssues(repository.getId(), providerId, List.of(1005L), beforeListing))
                .isZero();
        assertThat(visible(issueRepository.findStoredIssues(repository.getId())))
                .isEmpty();
    }

    @Test
    void shouldKeepAnIssueHiddenThatWasHiddenWhileTheListWasRead() {
        upsertIssue(5);
        Instant beforeListing = Instant.now().minusSeconds(60);
        issueRepository.tombstoneIssuesByRepositoryIdAndNumbers(repository.getId(), List.of(5), Instant.now());

        assertThat(issueRepository.showIssues(repository.getId(), providerId, List.of(1005L), beforeListing))
                .isZero();
        assertThat(visible(issueRepository.findStoredIssues(repository.getId())))
                .isEmpty();
    }

    @Test
    void tombstonedMergeRequestIsRevivedWhenTheUpstreamUpsertSeesItAgain() {
        int number = 7;
        upsertMergeRequest(number);
        assertThat(visible(issueRepository.findStoredPullRequests(repository.getId())))
                .containsExactly(number);

        int tombstoned = issueRepository.tombstonePullRequestsByRepositoryIdAndNumbers(
                repository.getId(), List.of(number), Instant.now());
        assertThat(tombstoned).isEqualTo(1);
        assertThat(visible(issueRepository.findStoredPullRequests(repository.getId())))
                .isEmpty();

        upsertMergeRequest(number);

        assertThat(visible(issueRepository.findStoredPullRequests(repository.getId())))
                .containsExactly(number);
    }

    /**
     * GitLab keeps issue IIDs and merge-request IIDs in <em>separate</em> per-project namespaces, both
     * starting at 1, so an issue #5 and an MR !5 routinely coexist — and both live in the single
     * {@code issue} table under the discriminator. Tombstoning a deleted issue #5 must not reach across
     * the discriminator and hide the live merge request that shares the IID: a type-blind
     * {@code UPDATE issue SET deleted_at ... WHERE repository_id = ? AND number IN (?)} tombstones both,
     * and the MR then stays hidden until the next daily upsert revives it (~24h). The tombstone query
     * must scope on {@code TYPE(i) = Issue}.
     */
    @Test
    void tombstoningACollidingIssueIidDoesNotHideTheMergeRequestWithTheSameIid() {
        int iid = 5;
        upsertIssue(iid);
        upsertMergeRequest(iid);
        assertThat(visible(issueRepository.findStoredIssues(repository.getId())))
                .containsExactly(iid);
        assertThat(visible(issueRepository.findStoredPullRequests(repository.getId())))
                .containsExactly(iid);

        // Issue #5 was deleted upstream; the issue sweep computed missing=[5] and tombstones the ISSUE.
        int tombstoned = issueRepository.tombstoneIssuesByRepositoryIdAndNumbers(
                repository.getId(), List.of(iid), Instant.now());

        assertThat(tombstoned).isEqualTo(1);
        assertThat(visible(issueRepository.findStoredIssues(repository.getId())))
                .isEmpty();
        // The merge request in the other namespace must remain live.
        assertThat(visible(issueRepository.findStoredPullRequests(repository.getId())))
                .containsExactly(iid);
    }

    /** The symmetric direction: sweeping a deleted MR !5 must not hide a live issue #5. */
    @Test
    void tombstoningACollidingMergeRequestIidDoesNotHideTheIssueWithTheSameIid() {
        int iid = 5;
        upsertIssue(iid);
        upsertMergeRequest(iid);

        int tombstoned = issueRepository.tombstonePullRequestsByRepositoryIdAndNumbers(
                repository.getId(), List.of(iid), Instant.now());

        assertThat(tombstoned).isEqualTo(1);
        assertThat(visible(issueRepository.findStoredPullRequests(repository.getId())))
                .isEmpty();
        assertThat(visible(issueRepository.findStoredIssues(repository.getId())))
                .containsExactly(iid);
    }

    /**
     * The GitLab sub-issue / dependency sync services key rows by IID. With issue #5 and MR !5 both
     * present, the type-scoped {@code findAllIssuesByRepositoryId} must return only the issue — never
     * the colliding merge request — so a caller building an IID map cannot mistake the merge request for
     * the issue of the same number. (A polymorphic {@code findAllByRepository_Id} returns both.)
     */
    @Test
    void findAllIssuesByRepositoryIdExcludesACollidingMergeRequest() {
        int iid = 5;
        upsertIssue(iid);
        upsertMergeRequest(iid);

        var issues = issueRepository.findAllIssuesByRepositoryId(repository.getId());

        assertThat(issues).extracting(Issue::getNumber).containsExactly(iid);
        assertThat(issues).noneMatch(Issue::isPullRequest);
    }

    private void upsertIssue(int number) {
        Instant now = Instant.now();
        issueRepository.upsertCore(
                1000L + number,
                providerId,
                number,
                "Issue " + number,
                "body",
                "OPEN",
                null,
                "https://gitlab.com/acme/widgets/-/issues/" + number,
                null,
                null,
                0,
                now,
                now,
                now,
                null,
                repository.getId(),
                null,
                null,
                null,
                null,
                null,
                null,
                /* sameItemOnly= */ true);
    }

    private void upsertMergeRequest(int number) {
        Instant now = Instant.now();
        pullRequestRepository.upsertCore(
                2000L + number,
                providerId,
                number,
                "MR " + number,
                "body",
                "OPEN",
                null,
                "https://gitlab.com/acme/widgets/-/merge_requests/" + number,
                null,
                null,
                0,
                now,
                now,
                now,
                null,
                repository.getId(),
                null,
                null,
                false,
                false,
                0,
                0,
                0,
                0,
                null,
                null,
                null,
                "feature",
                "main",
                null,
                null,
                null,
                null,
                /* sameItemOnly= */ true);
    }

    private static List<Integer> visible(List<StoredItem> stored) {
        return stored.stream()
                .filter(item -> item.deletedAt() == null)
                .map(StoredItem::number)
                .toList();
    }
}
