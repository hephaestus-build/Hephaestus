package de.tum.cit.aet.hephaestus.integration.scm.domain.item;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.IdentityProvider;
import de.tum.cit.aet.hephaestus.connections.integration.core.connection.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.integration.core.connection.IdentityProviderType;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequestreview.ErasedGitLabReviews;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.integration.scm.domain.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.integration.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.work.integration.core.spi.ItemCaptureException;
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
    private static final long PULL_REQUEST = 996950L;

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
        databaseTestUtils.cleanDatabase();
        var gitLab = providers.saveAndFlush(
                new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.readers.example.test"));
        gitLabId = Objects.requireNonNull(gitLab.getId());
        gitHubId = Objects.requireNonNull(providers
                .saveAndFlush(new IdentityProvider(IdentityProviderType.GITHUB, "https://github.readers.example.test"))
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
                            PULL_REQUEST,
                            "issue_type",
                            "PULL_REQUEST",
                            "native_id",
                            PULL_REQUEST,
                            "provider_id",
                            gitLabId));
            rows.insert("pull_request_review", review(996951L, -996951L, gitLabId, null));
            rows.insert("pull_request_review", review(996952L, 996952L, gitLabId, reviewerId));
            rows.insert("pull_request_review", review(996953L, 996953L, gitHubId, null));
        });
    }

    @Test
    void shouldLeaveAnErasedGitLabReviewOutOfTheReviewsThatTheCaptureReads() {
        var read = transactions.execute(status -> erasedReviews
                .without(reviews.findRecentByPullRequestIdWithAuthor(
                        PULL_REQUEST, List.of(PullRequestReview.State.PENDING), Pageable.unpaged()))
                .stream()
                .map(PullRequestReview::getId)
                .toList());

        assertThat(read).containsExactlyInAnyOrder(996952L, 996953L);
    }

    @Test
    void shouldRefuseAnErasedGitLabReviewAsGoneToSnapshotsAndDropItFromListings() {
        transactions.executeWithoutResult(status -> {
            assertThatThrownBy(() -> workLookup.review(996951L)).isInstanceOf(ItemCaptureException.class);
            assertThat(workLookup.review(996952L).getId()).isEqualTo(996952L);
            assertThat(workLookup.review(996953L).getId()).isEqualTo(996953L);
            assertThat(workLookup.unattributable(List.of(996951L, 996952L, 996953L)))
                    .containsExactly(996951L);
        });
    }

    private static Map<String, Object> review(long id, long nativeId, long providerId, @Nullable Long author) {
        var row = new HashMap<String, Object>();
        row.put("id", id);
        row.put("native_id", nativeId);
        row.put("provider_id", providerId);
        row.put("pull_request_id", PULL_REQUEST);
        row.put("state", "APPROVED");
        row.put("is_dismissed", false);
        if (author != null) row.put("author_id", author);
        return row;
    }
}
