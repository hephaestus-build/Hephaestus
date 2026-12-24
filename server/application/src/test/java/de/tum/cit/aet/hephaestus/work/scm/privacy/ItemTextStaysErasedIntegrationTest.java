package de.tum.cit.aet.hephaestus.work.scm.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ErasureRequestRows;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataContributor;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonScope;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.work.itemevent.ItemEventPersonDataCatalog;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.issue.GitHubIssueProcessor;
import de.tum.cit.aet.hephaestus.work.scm.github.issue.dto.GitHubIssueDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.issuecomment.GitHubIssueCommentProcessor;
import de.tum.cit.aet.hephaestus.work.scm.github.issuecomment.dto.GitHubIssueCommentEventDTO.GitHubCommentDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequest.GitHubPullRequestProcessor;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequest.dto.GitHubPullRequestDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequestreview.GitHubPullRequestReviewProcessor;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequestreview.dto.GitHubPullRequestReviewEventDTO.GitHubReviewDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequestreviewcomment.GitHubPullRequestReviewCommentProcessor;
import de.tum.cit.aet.hephaestus.work.scm.github.pullrequestreviewcomment.dto.GitHubPullRequestReviewCommentEventDTO.GitHubReviewCommentDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.user.dto.GitHubUserDTO;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * An erased person's item text stays erased on a provider refresh (#6208). The conflict upsert carries the mark that
 * the insert trigger sets on the proposed row, a marked row stays redacted whatever a refresh names, and the
 * restricted-identity sweep marks an author write that raced the erasure. A live person's item keeps its text.
 */
class ItemTextStaysErasedIntegrationTest extends BaseIntegrationTest {
    private static final long ORGANIZATION_ID = 962080001L;
    private static final long REPOSITORY_ID = 962080002L;
    private static final long ERASED_ID = 962080003L;
    private static final long OTHER_ID = 962080004L;
    private static final Instant CREATED = Instant.parse("2026-11-01T10:00:00Z");
    private static final Instant FIRST = Instant.parse("2026-11-02T10:00:00Z");
    private static final Instant SECOND = Instant.parse("2026-11-03T10:00:00Z");
    private static final Instant THIRD = Instant.parse("2026-11-04T10:00:00Z");
    private static final String TITLE = "The pull request title";
    private static final String BODY = "The pull request body";
    private static final String URL = "https://github.com/erased-text-org/repo/pull/";

    @Autowired
    private GitHubPullRequestProcessor pullRequests;

    @Autowired
    private GitHubIssueProcessor issues;

    @Autowired
    private GitHubIssueCommentProcessor comments;

    @Autowired
    private GitHubPullRequestReviewProcessor reviews;

    @Autowired
    private GitHubPullRequestReviewCommentProcessor reviewComments;

    @Autowired
    private IssueRepository issueRows;

    @Autowired
    private ScmPersonDataCatalog catalog;

    @Autowired
    private ItemEventPersonDataCatalog itemEventCatalog;

    @Autowired
    private ErasureRequestRows requestRows;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private OrganizationRepository organizations;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private UserRepository users;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private JdbcTemplate jdbc;

    private IdentityProvider gitHub;
    private Repository repository;
    private Workspace workspace;

    @BeforeEach
    void setUp() {
        gitHub = IdentityProviderFixtures.provider(
                providers, IdentityProviderType.GITHUB, "https://" + Unique.name("github") + ".example.test");
        var organization = new Organization();
        organization.setNativeId(ORGANIZATION_ID);
        organization.setLogin("erased-text-org");
        organization.setName("Erased text org");
        organization.setAvatarUrl("https://avatars.githubusercontent.com/u/" + ORGANIZATION_ID);
        organization.setCreatedAt(CREATED);
        organization.setUpdatedAt(CREATED);
        organization.setHtmlUrl("https://github.com/erased-text-org");
        organization.setProviderId(Objects.requireNonNull(gitHub.getId()));
        organization = organizations.save(organization);

        repository = new Repository();
        repository.setNativeId(REPOSITORY_ID);
        repository.setName("repo");
        repository.setNameWithOwner("erased-text-org/repo");
        repository.setHtmlUrl("https://github.com/erased-text-org/repo");
        repository.setVisibility(Repository.Visibility.PUBLIC);
        repository.setDefaultBranch("main");
        repository.setCreatedAt(CREATED);
        repository.setUpdatedAt(CREATED);
        repository.setPushedAt(CREATED);
        repository.setOrganization(organization);
        repository.setProviderId(Objects.requireNonNull(gitHub.getId()));
        repository = repositories.save(repository);

        workspace = new Workspace();
        workspace.setWorkspaceSlug(Unique.slug("erased-text"));
        workspace.setDisplayName("Erased text");
        workspace.resume();
        workspace.setOrganizationId(organization.getId());
        workspace.setAccountLogin(Unique.name("erased-text-org"));
        workspace.setAccountType(AccountType.ORG);
        workspace = workspaces.save(workspace);
    }

    /**
     * Case 1: an unmarked pull request with a stored URL gets the erased author by the conflict upsert. It is marked
     * and redacted, URL included, and a later refresh that names no author keeps it so. The row is read before the
     * commit, which wakes the sweep, so the upsert alone did it.
     */
    @Test
    void shouldRedactAnUnmarkedPullRequestWhoseRefreshNamesItsErasedAuthorAndKeepItSo() {
        pullRequests.process(pullRequest(21, FIRST, person(ERASED_ID), null), context());
        long id = itemId(21);
        assertThat(item(id)).containsEntry("title", TITLE).containsEntry("html_url", URL + 21);

        transactions.executeWithoutResult(status -> {
            restrict(ERASED_ID);
            pullRequests.process(pullRequest(21, SECOND, person(ERASED_ID), null), context());
            assertRedacted(id, "the refresh that names the erased author");
        });

        pullRequests.process(pullRequest(21, THIRD, null, null), context());

        assertRedacted(id, "a later refresh that names no author");
    }

    /**
     * The issue upsert carries the mark of a refresh that names an erased author to a row stored with no author. The row
     * is redacted and marked, so a later refresh that names no author keeps it so.
     */
    @Test
    void shouldMarkAnAuthorlessIssueWhoseRefreshNamesItsErasedAuthorAndKeepItSo() {
        upsertIssue(31, 962_080_031L, null, TITLE);
        long id = itemId(31);
        assertThat(item(id)).containsEntry("title", TITLE).containsEntry("authored_text_erased", false);
        restrict(ERASED_ID);
        long erased = user(ERASED_ID);

        upsertIssue(31, 962_080_031L, erased, TITLE);

        assertRedacted(id, "the refresh that names the erased author");
        upsertIssue(31, 962_080_031L, null, TITLE);
        assertRedacted(id, "a later refresh that names no author");
    }

    /**
     * The tombstone insert stores a row only for an erased person whom the mirror does not hold. A live person gets no
     * row, and a row that the mirror holds already stays as it is.
     */
    @Test
    void shouldStoreATombstoneOnlyForAnErasedPersonWhomTheMirrorNeverHeld() {
        long provider = Objects.requireNonNull(gitHub.getId());
        long held = 962_080_005L;
        long heldRow = user(held);

        // Read before the commit: a sweep pass that sees the restriction tombstones the held row too.
        transactions.executeWithoutResult(status -> {
            restrict(ERASED_ID);
            restrict(held);
            users.storeErasedTombstone(OTHER_ID, provider);
            users.storeErasedTombstone(ERASED_ID, provider);
            users.storeErasedTombstone(held, provider);

            assertThat(users.findByNativeIdAndProviderId(OTHER_ID, provider))
                    .as("a live person")
                    .isEmpty();
            assertTombstone(ERASED_ID);
            assertThat(jdbc.queryForMap(
                            "SELECT id,login FROM \"user\" WHERE native_id=? AND provider_id=?", held, provider))
                    .as("a row the mirror holds")
                    .containsEntry("id", heldRow)
                    .containsEntry("login", "erased-text-" + held);
        });
    }

    /**
     * An erasure before this release left the redaction and the upgrade marked it. A refresh that names another person,
     * such as GitHub's ghost account, keeps the text redacted: the mark cannot tell whose text it was.
     */
    @Test
    void shouldKeepAnErasedPullRequestRedactedWhenARefreshNamesAnotherPerson() {
        pullRequests.process(pullRequest(22, FIRST, person(ERASED_ID), null), context());
        long id = itemId(22);
        erase(userId(ERASED_ID), "issue");
        assertRedacted(id, "the erasure");

        pullRequests.process(pullRequest(22, SECOND, person(OTHER_ID), null), context());

        assertRedacted(id, "a refresh that names another person");
    }

    /**
     * D4': a refresh that names no merger keeps the stored live one, and one that names an erased merger clears it.
     * The author is live, so the item keeps its text and stays unmarked.
     */
    @Test
    void shouldKeepALiveMergerUntilARefreshNamesAnErasedMerger() {
        pullRequests.process(pullRequest(23, FIRST, person(OTHER_ID), person(OTHER_ID)), context());
        long id = itemId(23);
        long other = userId(OTHER_ID);
        pullRequests.process(pullRequest(23, SECOND, person(OTHER_ID), null), context());
        assertThat(item(id))
                .as("a refresh without a merger keeps the stored one")
                .containsEntry("merged_by_id", other);
        // The erased person's mirror row exists, as an erasure leaves it.
        user(ERASED_ID);

        transactions.executeWithoutResult(status -> {
            restrict(ERASED_ID);
            pullRequests.process(pullRequest(23, THIRD, person(OTHER_ID), person(ERASED_ID)), context());
            assertThat(item(id))
                    .as("an erased merger replaces the stored live one, and the merger trigger clears it")
                    .containsEntry("merged_by_id", null)
                    .containsEntry("author_id", other)
                    .containsEntry("title", TITLE)
                    .containsEntry("authored_text_erased", false);
        });
    }

    /** Case 11: a live person's pull request keeps the text and URL of each refresh. */
    @Test
    void shouldKeepTheTextOfALivePersonsPullRequestOnEachRefresh() {
        pullRequests.process(pullRequest(24, FIRST, person(OTHER_ID), null), context());
        long id = itemId(24);
        pullRequests.process(pullRequest(24, SECOND, null, null), context());

        assertThat(item(id))
                .containsEntry("author_id", userId(OTHER_ID))
                .containsEntry("title", TITLE)
                .containsEntry("body", BODY)
                .containsEntry("html_url", URL + 24)
                .containsEntry("authored_text_erased", false);
    }

    /**
     * D9': a GitLab write at the same number with another native ID changes nothing, so the old row keeps its text and
     * its mark state. The insert trigger empties the proposed row of the erased author, and nothing is written.
     */
    @Test
    void shouldLeaveAnotherItemsRowAloneAtTheSameNumber() {
        long other = user(OTHER_ID);
        long erased = user(ERASED_ID);
        assertThat(upsertIssue(31, 962_080_101L, other, "The first item")).isOne();
        restrict(ERASED_ID);

        assertThat(upsertIssue(31, 962_080_102L, erased, "Another item at the number"))
                .as("sameItemOnly refuses the other item")
                .isZero();

        long id = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM issue WHERE repository_id = ? AND number = 31 AND issue_type = 'ISSUE'",
                Long.class,
                repository.getId()));
        assertThat(item(id))
                .containsEntry("author_id", other)
                .containsEntry("title", "The first item")
                .containsEntry("authored_text_erased", false);
    }

    /**
     * D11: an author row that a write stored before the restriction committed is marked and redacted by one sweep pass.
     * Each case holds the erased person in one item text table only, so that table alone makes them a candidate. The
     * other person's row keeps its author and text.
     */
    @ParameterizedTest(name = "{0}")
    @ValueSource(
            strings = {"issue", "milestone", "issue_comment", "pull_request_review", "pull_request_review_comment"})
    void shouldMarkTheItemTextOfARacingAuthorWriteInOnePass(String table) {
        long erased = user(ERASED_ID);
        long other = user(OTHER_ID);
        jdbc.update("UPDATE \"user\" SET login = 'erased:' || id WHERE id = ?", erased);
        long erasedRow = Unique.id();
        long otherRow = Unique.id();
        seedAuthoredRow(table, 200, erasedRow, erased);
        seedAuthoredRow(table, 300, otherRow, other);
        var sweep = new ScmRestrictedIdentitySweep(
                jdbc,
                catalog,
                itemEventCatalog,
                new ErasedPeopleOf(Objects.requireNonNull(gitHub.getId()), requestRows),
                Objects.requireNonNull(transactions.getTransactionManager()),
                new SimpleMeterRegistry(),
                Clock.systemUTC());
        restrict(ERASED_ID);

        sweep.repairAll();

        String author = AUTHOR_COLUMNS.get(table);
        String text = TEXT_COLUMNS.get(table);
        assertThat(jdbc.queryForMap(
                        "SELECT " + author + " AS author, " + text + " AS text, authored_text_erased FROM " + table
                                + " WHERE id = ?",
                        erasedRow))
                .as("the erased person's %s", table)
                .containsEntry("author", null)
                .containsEntry("text", null)
                .containsEntry("authored_text_erased", true);
        assertThat(jdbc.queryForMap(
                        "SELECT " + author + " AS author, " + text + " AS text, authored_text_erased FROM " + table
                                + " WHERE id = ?",
                        otherRow))
                .as("the other person's %s", table)
                .containsEntry("author", other)
                .containsEntry("text", "Text " + otherRow)
                .containsEntry("authored_text_erased", false);
        assertThat(sweep.repairAll())
                .as("a second pass finds nothing to repair")
                .isZero();
    }

    /**
     * The mark line of the conflict upsert: a row stored with no author gets a refresh that names the erased person,
     * whose mirror row exists. The insert trigger marks the proposed row, and the upsert carries that mark, so a later
     * refresh that names no author keeps the row redacted.
     */
    @Test
    void shouldCarryTheMarkOfARefreshThatNamesAnErasedAuthorToARowStoredWithoutOne() {
        pullRequests.process(pullRequest(25, FIRST, null, null), context());
        long id = itemId(25);
        assertThat(item(id)).containsEntry("author_id", null).containsEntry("title", TITLE);
        user(ERASED_ID);
        restrict(ERASED_ID);

        pullRequests.process(pullRequest(25, SECOND, person(ERASED_ID), null), context());
        assertRedacted(id, "the refresh that names the erased author");

        pullRequests.process(pullRequest(25, THIRD, null, null), context());
        assertRedacted(id, "a later refresh that names no author");
    }

    /**
     * An erased person whom the mirror never held opens a pull request. The write stores their tombstone and names it,
     * so the item trigger removes the text as for any erased author: with no row, the text stayed under no author.
     */
    @Test
    void shouldRedactThePullRequestOfAnErasedPersonWhomTheMirrorNeverHeld() {
        restrict(ERASED_ID);

        pullRequests.process(pullRequest(41, FIRST, person(ERASED_ID), null), context());

        assertRedacted(itemId(41), "the first write");
        assertTombstone(ERASED_ID);
    }

    /** The same on the issue path. */
    @Test
    void shouldRedactTheIssueOfAnErasedPersonWhomTheMirrorNeverHeld() {
        restrict(ERASED_ID);

        var author = new GitHubUserDTO(
                ERASED_ID,
                ERASED_ID,
                "erased-person",
                "https://avatars.example.com/erased-person",
                "https://github.com/erased-person",
                "Erased Person",
                "erased-person@example.com");
        issues.process(issue(42, author), context());

        assertRedacted(itemId(42), "the first write");
        assertTombstone(ERASED_ID);
    }

    /** The same on the issue comment path. */
    @Test
    void shouldRedactTheCommentOfAnErasedPersonWhomTheMirrorNeverHeld() {
        issues.process(issue(43, person(OTHER_ID)), context());
        restrict(ERASED_ID);

        comments.process(
                new GitHubCommentDTO(
                        962_080_430L, "IC_6208_43", URL + "43#comment", BODY, person(ERASED_ID), "NONE", FIRST, FIRST),
                43,
                context());

        assertTextRow("issue_comment", 962_080_430L);
        assertTombstone(ERASED_ID);
    }

    /** The same on the review path. */
    @Test
    void shouldRedactTheReviewOfAnErasedPersonWhomTheMirrorNeverHeld() {
        pullRequests.process(pullRequest(44, FIRST, person(OTHER_ID), null), context());
        restrict(ERASED_ID);

        reviews.process(
                new GitHubReviewDTO(
                        962_080_440L,
                        "PRR_6208_44",
                        BODY,
                        "commented",
                        URL + "44#review",
                        person(ERASED_ID),
                        FIRST,
                        "a".repeat(40),
                        FIRST,
                        FIRST,
                        false),
                itemId(44),
                context());

        assertTextRow("pull_request_review", 962_080_440L);
        assertTombstone(ERASED_ID);
    }

    /** The same on the review comment path. */
    @Test
    void shouldRedactTheReviewCommentOfAnErasedPersonWhomTheMirrorNeverHeld() {
        pullRequests.process(pullRequest(45, FIRST, person(OTHER_ID), null), context());
        restrict(ERASED_ID);

        reviewComments.processCreated(
                new GitHubReviewCommentDTO(
                        962_080_450L,
                        "PRRC_6208_45",
                        "@@ -1 +1 @@",
                        "README.md",
                        BODY,
                        URL + "45#discussion",
                        person(ERASED_ID),
                        FIRST,
                        FIRST,
                        null,
                        "a".repeat(40),
                        "a".repeat(40),
                        "NONE",
                        1,
                        1,
                        null,
                        null,
                        "RIGHT",
                        null,
                        null,
                        false),
                Objects.requireNonNull(repository.getId()),
                45,
                context());

        assertTextRow("pull_request_review_comment", 962_080_450L);
        assertTombstone(ERASED_ID);
    }

    /**
     * A review stored with no author, as an earlier release or a person the mirror never held could leave one, takes the
     * author that a later payload names. When that person is erased, the update keeps no words and marks the row.
     */
    @Test
    void shouldRedactAnAuthorlessReviewWhenAnUpdateNamesAnErasedAuthor() {
        pullRequests.process(pullRequest(47, FIRST, person(OTHER_ID), null), context());
        reviews.process(review(962_080_470L, 47, null, FIRST), itemId(47), context());
        assertThat(jdbc.queryForMap("SELECT author_id,body FROM pull_request_review WHERE native_id=?", 962_080_470L))
                .containsEntry("author_id", null)
                .containsEntry("body", BODY);
        restrict(ERASED_ID);

        reviews.process(review(962_080_470L, 47, person(ERASED_ID), SECOND), itemId(47), context());

        assertTextRow("pull_request_review", 962_080_470L);
        assertTombstone(ERASED_ID);
    }

    /** The same for an edited review comment. */
    @Test
    void shouldRedactAnAuthorlessReviewCommentWhenAnEditNamesAnErasedAuthor() {
        pullRequests.process(pullRequest(48, FIRST, person(OTHER_ID), null), context());
        reviewComments.processCreated(
                reviewComment(962_080_480L, 48, null, FIRST),
                Objects.requireNonNull(repository.getId()),
                48,
                context());
        assertThat(jdbc.queryForMap(
                        "SELECT author_id,body FROM pull_request_review_comment WHERE native_id=?", 962_080_480L))
                .containsEntry("author_id", null)
                .containsEntry("body", BODY);
        restrict(ERASED_ID);

        reviewComments.processEdited(reviewComment(962_080_480L, 48, person(ERASED_ID), SECOND), itemId(48), context());

        assertTextRow("pull_request_review_comment", 962_080_480L);
        assertTombstone(ERASED_ID);
    }

    /** A stored author stays: an update that names an erased person instead neither moves nor redacts the review. */
    @Test
    void shouldKeepTheStoredAuthorOfAReviewWhenAnUpdateNamesAnErasedPerson() {
        pullRequests.process(pullRequest(49, FIRST, person(OTHER_ID), null), context());
        reviews.process(review(962_080_490L, 49, person(OTHER_ID), FIRST), itemId(49), context());
        restrict(ERASED_ID);

        reviews.process(review(962_080_490L, 49, person(ERASED_ID), SECOND), itemId(49), context());

        assertLiveTextRow("pull_request_review", 962_080_490L);
    }

    /** The same for an edited review comment. */
    @Test
    void shouldKeepTheStoredAuthorOfAReviewCommentWhenAnEditNamesAnErasedPerson() {
        pullRequests.process(pullRequest(50, FIRST, person(OTHER_ID), null), context());
        reviewComments.processCreated(
                reviewComment(962_080_500L, 50, person(OTHER_ID), FIRST),
                Objects.requireNonNull(repository.getId()),
                50,
                context());
        restrict(ERASED_ID);

        reviewComments.processEdited(reviewComment(962_080_500L, 50, person(ERASED_ID), SECOND), itemId(50), context());

        assertLiveTextRow("pull_request_review_comment", 962_080_500L);
    }

    /** A marked review takes no author from a payload, such as GitHub's ghost account, so its event names none. */
    @Test
    void shouldNameNoAuthorInTheEventOfAMarkedReviewWhoseUpdateNamesAnotherPerson() {
        pullRequests.process(pullRequest(51, FIRST, person(OTHER_ID), null), context());
        restrict(ERASED_ID);
        reviews.process(review(962_080_510L, 51, person(ERASED_ID), FIRST), itemId(51), context());
        assertTextRow("pull_request_review", 962_080_510L);

        var updated = reviews.process(review(962_080_510L, 51, person(OTHER_ID), SECOND), itemId(51), context());

        assertThat(Objects.requireNonNull(updated).getAuthor())
                .as("the event is built from this review")
                .isNull();
        assertThat(updated.getBody())
                .as("the review that the caller gets holds no words either")
                .isNull();
        assertTextRow("pull_request_review", 962_080_510L);
    }

    /** The same for a marked comment and a marked review comment. */
    @Test
    void shouldNameNoAuthorInTheEventOfAMarkedCommentWhoseUpdateNamesAnotherPerson() {
        issues.process(issue(52, person(OTHER_ID)), context());
        pullRequests.process(pullRequest(53, FIRST, person(OTHER_ID), null), context());
        restrict(ERASED_ID);
        comments.process(comment(962_080_520L, person(ERASED_ID), FIRST), 52, context());
        reviewComments.processCreated(
                reviewComment(962_080_530L, 53, person(ERASED_ID), FIRST),
                Objects.requireNonNull(repository.getId()),
                53,
                context());

        var comment = comments.process(comment(962_080_520L, person(OTHER_ID), SECOND), 52, context());
        var reviewComment = reviewComments.processEdited(
                reviewComment(962_080_530L, 53, person(OTHER_ID), SECOND), itemId(53), context());

        assertThat(Objects.requireNonNull(comment).getAuthor())
                .as("the comment's event is built from it")
                .isNull();
        assertThat(comment.getBody()).isNull();
        assertThat(Objects.requireNonNull(reviewComment).getAuthor())
                .as("the review comment's event is built from it")
                .isNull();
        assertThat(reviewComment.getBody()).isNull();
        assertTextRow("issue_comment", 962_080_520L);
        assertTextRow("pull_request_review_comment", 962_080_530L);
    }

    /**
     * A comment on an issue that the mirror does not hold yet creates the issue from the comment's payload. The issue's
     * erased author gets their tombstone and the stub keeps no words, while the live commenter keeps theirs.
     */
    @Test
    void shouldStoreTheParentStubOfAnErasedPersonWithoutItsWords() {
        restrict(ERASED_ID);

        comments.processWithParentCreation(
                new GitHubCommentDTO(
                        962_080_460L, "IC_6208_46", URL + "46#comment", BODY, person(OTHER_ID), "NONE", FIRST, FIRST),
                issue(46, person(ERASED_ID)),
                context());

        assertRedacted(itemId(46), "the stub write");
        assertTombstone(ERASED_ID);
        assertThat(jdbc.queryForMap("SELECT author_id,body FROM issue_comment WHERE native_id=?", 962_080_460L))
                .as("the live commenter's comment")
                .containsEntry("author_id", userId(OTHER_ID))
                .containsEntry("body", BODY);
    }

    /** An erased person who merges or receives work is no author, so the mirror stores no row for them. */
    @Test
    void shouldStoreNoRowForAnErasedPersonWhoIsNotTheAuthor() {
        restrict(ERASED_ID);

        pullRequests.process(pullRequest(48, FIRST, person(OTHER_ID), person(ERASED_ID)), context());

        assertThat(jdbc.queryForObject("SELECT title FROM issue WHERE id=?", String.class, itemId(48)))
                .as("the live author's pull request")
                .isNotEqualTo("Erased work");
        assertThat(users.findByNativeIdAndProviderId(ERASED_ID, Objects.requireNonNull(gitHub.getId())))
                .as("no row for the erased merger")
                .isEmpty();
    }

    /** The row holds the provider's user ID and no value of the payload. */
    private void assertTombstone(long nativeId) {
        Map<String, @Nullable Object> row = jdbc.queryForMap(
                "SELECT * FROM \"user\" WHERE native_id=? AND provider_id=?", nativeId, gitHub.getId());
        assertThat(row)
                .containsEntry("login", "erased:" + row.get("id"))
                .containsEntry("type", "USER")
                .containsEntry("avatar_url", "")
                .containsEntry("html_url", "");
        assertThat(row.entrySet())
                .as("the columns that hold a value")
                .filteredOn(column -> column.getValue() != null && !"".equals(column.getValue()))
                .extracting(Map.Entry::getKey)
                .containsExactlyInAnyOrder("id", "native_id", "provider_id", "login", "type");
    }

    /** A comment, review or review comment row that keeps its live author and their text, without the mark. */
    private void assertLiveTextRow(String table, long nativeId) {
        assertThat(jdbc.queryForMap(
                        "SELECT author_id,body,authored_text_erased FROM " + table + " WHERE native_id=?", nativeId))
                .as("the live person's %s", table)
                .containsEntry("author_id", userId(OTHER_ID))
                .containsEntry("body", BODY)
                .containsEntry("authored_text_erased", false);
    }

    /** A comment, review or review comment row that keeps no author and no text, and carries the mark. */
    private void assertTextRow(String table, long nativeId) {
        assertThat(jdbc.queryForMap(
                        "SELECT author_id,body,authored_text_erased FROM " + table + " WHERE native_id=?", nativeId))
                .as("the erased person's %s", table)
                .containsEntry("author_id", null)
                .containsEntry("body", null)
                .containsEntry("authored_text_erased", true);
    }

    /** The author or creator column of each item text table. */
    private static final Map<String, String> AUTHOR_COLUMNS = Map.of(
            "issue", "author_id",
            "milestone", "creator_id",
            "issue_comment", "author_id",
            "pull_request_review", "author_id",
            "pull_request_review_comment", "author_id");

    /** The authored text column of each item text table that the erasure empties. */
    private static final Map<String, String> TEXT_COLUMNS = Map.of(
            "issue", "body",
            "milestone", "description",
            "issue_comment", "body",
            "pull_request_review", "body",
            "pull_request_review_comment", "body");

    /**
     * One row of the item text table for the person, under the replica role so foreign keys are not checked. The person
     * is not restricted yet, so the author triggers admit the row, as for a write that raced the erasure.
     */
    private void seedAuthoredRow(String table, int number, long id, long person) {
        long provider = Objects.requireNonNull(gitHub.getId());
        long repositoryId = Objects.requireNonNull(repository.getId());
        String text = "Text " + id;
        Map<String, Object> row = switch (table) {
            case "issue" ->
                Map.of(
                        "id", id,
                        "native_id", id,
                        "provider_id", provider,
                        "repository_id", repositoryId,
                        "number", number,
                        "issue_type", "ISSUE",
                        "state", "OPEN",
                        "title", text,
                        "body", text,
                        "author_id", person);
            case "milestone" ->
                Map.of(
                        "id", id,
                        "native_id", id,
                        "provider_id", provider,
                        "repository_id", repositoryId,
                        "number", number,
                        "state", "OPEN",
                        "title", text,
                        "description", text,
                        "creator_id", person);
            case "pull_request_review" ->
                Map.of(
                        "id", id,
                        "native_id", id,
                        "provider_id", provider,
                        "state", "COMMENTED",
                        "body", text,
                        "author_id", person);
            case "pull_request_review_comment" ->
                Map.of(
                        "id", id,
                        "native_id", id,
                        "provider_id", provider,
                        "thread_id", Unique.id(),
                        "body", text,
                        "author_id", person);
            default -> Map.of("id", id, "native_id", id, "provider_id", provider, "body", text, "author_id", person);
        };
        transactions.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role = 'replica'");
            new SchemaRowSeeder(jdbc).insert(table, row);
        });
    }

    private void assertRedacted(long id, String after) {
        assertThat(item(id))
                .as("after %s", after)
                .containsEntry("author_id", null)
                .containsEntry("title", "Erased work")
                .containsEntry("body", null)
                .containsEntry("html_url", null)
                .containsEntry("authored_text_erased", true);
    }

    private int upsertIssue(int number, long nativeId, @Nullable Long authorId, String title) {
        return Objects.requireNonNull(transactions.execute(status -> issueRows.upsertCore(
                nativeId,
                Objects.requireNonNull(gitHub.getId()),
                number,
                title,
                "The body of " + title,
                "OPEN",
                null,
                "https://gitlab.example.test/issues/" + nativeId,
                false,
                null,
                0,
                Instant.now(),
                CREATED,
                FIRST,
                authorId,
                Objects.requireNonNull(repository.getId()),
                null,
                null,
                null,
                null,
                null,
                null,
                true)));
    }

    private ProcessingContext context() {
        return ProcessingContext.forSync(workspace.getId(), repository, IdentityProviderType.GITHUB);
    }

    /** Installs the restriction an admitted erasure writes, then runs the erasure's own stores of the given names. */
    private void erase(long userId, String... storeNames) {
        var identity = new PersonIdentity(Objects.requireNonNull(gitHub.getId()), Long.toString(ERASED_ID), null);
        PersonScope scope = new PersonScope(null, List.of(identity), List.of(userId));
        transactions.executeWithoutResult(status -> {
            restrict(ERASED_ID);
            for (String name : storeNames) {
                PersonDataContributor store = catalog.contributors().stream()
                        .filter(contributor -> contributor.store().equals(name))
                        .findFirst()
                        .orElseThrow();
                store.erase(store.select(scope), scope);
            }
        });
    }

    private GitHubPullRequestDTO pullRequest(
            int number, Instant updatedAt, @Nullable GitHubUserDTO author, @Nullable GitHubUserDTO mergedBy) {
        boolean merged = mergedBy != null;
        return new GitHubPullRequestDTO(
                962_080_000L + number,
                null,
                "PR_6208_" + number,
                number,
                TITLE,
                BODY,
                merged ? "closed" : "open",
                URL + number,
                CREATED,
                updatedAt,
                merged ? FIRST : null,
                merged ? FIRST : null,
                mergedBy,
                null,
                false,
                merged,
                null,
                false,
                0,
                0,
                0,
                1,
                0,
                0,
                author,
                List.of(),
                List.of(),
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                false,
                null,
                null,
                null,
                null);
    }

    private GitHubIssueDTO issue(int number, GitHubUserDTO author) {
        return new GitHubIssueDTO(
                962_080_000L + number,
                null,
                "I_6208_" + number,
                number,
                TITLE,
                BODY,
                "open",
                null,
                URL + number,
                0,
                CREATED,
                FIRST,
                null,
                false,
                author,
                List.of(),
                null,
                null,
                null,
                null,
                null,
                null);
    }

    private static GitHubReviewDTO review(long id, int number, @Nullable GitHubUserDTO author, Instant at) {
        return new GitHubReviewDTO(
                id,
                "PRR_" + id,
                BODY,
                "commented",
                URL + number + "#review",
                author,
                at,
                "a".repeat(40),
                at,
                at,
                false);
    }

    private static GitHubCommentDTO comment(long id, GitHubUserDTO author, Instant updatedAt) {
        return new GitHubCommentDTO(id, "IC_6208_" + id, URL + "52#comment", BODY, author, "NONE", FIRST, updatedAt);
    }

    private static GitHubReviewCommentDTO reviewComment(
            long id, int number, @Nullable GitHubUserDTO author, Instant at) {
        return new GitHubReviewCommentDTO(
                id,
                "PRRC_" + id,
                "@@ -1 +1 @@",
                "README.md",
                BODY,
                URL + number + "#discussion",
                author,
                at,
                at,
                null,
                "a".repeat(40),
                "a".repeat(40),
                "NONE",
                1,
                1,
                null,
                null,
                "RIGHT",
                null,
                null,
                false);
    }

    private static GitHubUserDTO person(long nativeId) {
        String login = nativeId == ERASED_ID ? "erased-person" : "other-person";
        return new GitHubUserDTO(nativeId, nativeId, login, null, "https://github.com/" + login, null, null);
    }

    private long user(long nativeId) {
        return users.findByNativeIdAndProviderId(nativeId, Objects.requireNonNull(gitHub.getId()))
                .map(User::getId)
                .orElseGet(() -> Objects.requireNonNull(jdbc.queryForObject(
                        "INSERT INTO \"user\"(native_id,provider_id,login,type) VALUES (?,?,?,'USER') RETURNING id",
                        Long.class,
                        nativeId,
                        gitHub.getId(),
                        "erased-text-" + nativeId)));
    }

    private void restrict(long nativeId) {
        jdbc.update(
                "INSERT INTO identity_restriction(id,provider_id,provider_user_key,provider_team_id,kind)"
                        + " VALUES (?,?,?,'','ERASED')",
                UUID.randomUUID(),
                gitHub.getId(),
                Long.toString(nativeId));
    }

    private long itemId(int number) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT id FROM issue WHERE repository_id=? AND number=?", Long.class, repository.getId(), number));
    }

    private long userId(long nativeId) {
        return users.findByNativeIdAndProviderId(nativeId, Objects.requireNonNull(gitHub.getId()))
                .map(User::getId)
                .orElseThrow();
    }

    private Map<String, @Nullable Object> item(long id) {
        return jdbc.queryForMap(
                "SELECT author_id,merged_by_id,title,body,html_url,authored_text_erased FROM issue WHERE id=?", id);
    }
}
