package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.ErasedGitLabReviews;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.Pageable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A GitLab review without an author belongs to an erased reviewer: nothing can say whose review it was or whether it
 * still stands, so no reader counts it as anyone's review (#6209). The capture filters its reviews through
 * {@link ErasedGitLabReviews}; item listings and snapshots read {@link ScmWorkLookup}. A GitHub review without an author keeps its
 * place: GitHub issued its ID, and #6209 is about GitLab's derived ones.
 */
class ErasedGitLabReviewReadersIntegrationTest extends BaseIntegrationTest {
    private final long pullRequest = Unique.id();
    private final long erasedReview = Unique.id();
    private final long liveReview = Unique.id();
    private final long gitHubReview = Unique.id();

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private UserRepository users;

    @Autowired
    private PullRequestReviewRepository reviews;

    @Autowired
    private ScmWorkLookup workLookup;

    @Autowired
    private ErasedGitLabReviews erasedReviews;

    private long gitLabId;
    private long gitHubId;
    private long reviewerId;

    @BeforeEach
    void seed() {
        var gitLab = IdentityProviderFixtures.provider(
                providers, IdentityProviderType.GITLAB, "https://" + Unique.name("gitlab") + ".example.test");
        gitLabId = Objects.requireNonNull(gitLab.getId());
        gitHubId = Objects.requireNonNull(IdentityProviderFixtures.provider(
                        providers, IdentityProviderType.GITHUB, "https://" + Unique.name("github") + ".example.test")
                .getId());
        reviewerId =
                Objects.requireNonNull(users.saveAndFlush(TestUserFactory.createUser(4243L, "live-reviewer", gitLab))
                        .getId());
        transactions.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role = 'replica'");
            var rows = new SchemaRowSeeder(jdbc);
            rows.insert(
                    "issue",
                    Map.of(
                            "id",
                            pullRequest,
                            "issue_type",
                            "PULL_REQUEST",
                            "native_id",
                            pullRequest,
                            "provider_id",
                            gitLabId));
            rows.insert("pull_request_review", review(erasedReview, -erasedReview, gitLabId, null));
            rows.insert("pull_request_review", review(liveReview, liveReview, gitLabId, reviewerId));
            rows.insert("pull_request_review", review(gitHubReview, gitHubReview, gitHubId, null));
        });
    }

    @Test
    void shouldLeaveAnErasedGitLabReviewOutOfTheReviewsThatTheCaptureReads() {
        var read = transactions.execute(status -> erasedReviews
                .without(reviews.findRecentByPullRequestIdWithAuthor(
                        pullRequest, true, List.of(PullRequestReview.State.PENDING), Pageable.unpaged()))
                .stream()
                .map(PullRequestReview::getId)
                .toList());

        assertThat(read).containsExactlyInAnyOrder(liveReview, gitHubReview);
    }

    @Test
    void shouldRefuseAnErasedGitLabReviewAsGoneToSnapshotsAndDropItFromListings() {
        transactions.executeWithoutResult(status -> {
            assertThatThrownBy(() -> workLookup.review(erasedReview)).isInstanceOf(ItemCaptureException.class);
            assertThat(workLookup.review(liveReview).getId()).isEqualTo(liveReview);
            assertThat(workLookup.review(gitHubReview).getId()).isEqualTo(gitHubReview);
            assertThat(workLookup.unattributable(List.of(erasedReview, liveReview, gitHubReview)))
                    .containsExactly(erasedReview);
        });
    }

    private Map<String, Object> review(long id, long nativeId, long providerId, @Nullable Long author) {
        var row = new HashMap<String, Object>();
        row.put("id", id);
        row.put("native_id", nativeId);
        row.put("provider_id", providerId);
        row.put("pull_request_id", pullRequest);
        row.put("state", "APPROVED");
        row.put("is_dismissed", false);
        if (author != null) row.put("author_id", author);
        return row;
    }
}
