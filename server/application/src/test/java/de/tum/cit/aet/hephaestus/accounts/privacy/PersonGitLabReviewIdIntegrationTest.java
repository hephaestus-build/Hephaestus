package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderFixtures;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.ErasureFixtures;
import de.tum.cit.aet.hephaestus.testconfig.SchemaRowSeeder;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.Unique;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.UserRepository;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequest.GitLabMergeRequestReadiness;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequestreview.GitLabReviewReconciler;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * A GitLab approval, COMMENTED review and changes-requested review get a native ID that GitLab sync derives from the
 * reviewer's GitLab user ID. Once the reviewer is erased, no review of theirs keeps an ID derived from that user ID:
 * the ID would name who reviewed which merge request after the erasure cleared the author (#6209).
 */
class PersonGitLabReviewIdIntegrationTest extends BaseIntegrationTest {
    private static final long REVIEWER = 4242L;
    private static final long MERGE_REQUEST = 777L;
    private static final String DISCUSSION = "gid://gitlab/Discussion/6209a";
    private static final String NOTE = "gid://gitlab/Note/6209";

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private UserRepository users;

    @Autowired
    private TransactionTemplate transactions;

    @Test
    void shouldKeepNoReviewIdDerivedFromAnErasedReviewersGitLabUserId() {
        var provider = IdentityProviderFixtures.provider(
                providers, IdentityProviderType.GITLAB, "https://gitlab-" + Unique.name("review-id") + ".example.test");
        long providerId = Objects.requireNonNull(provider.getId());
        var reviewer = users.saveAndFlush(TestUserFactory.createUser(REVIEWER, "review-id-target", provider));
        var colleague = users.saveAndFlush(TestUserFactory.createUser(4343L, "review-id-colleague", provider));
        var gitHub = IdentityProviderFixtures.provider(
                providers, IdentityProviderType.GITHUB, "https://github-" + Unique.name("review-id") + ".example.test");
        var gitHubReviewer = users.saveAndFlush(TestUserFactory.createUser(REVIEWER, "review-id-target", gitHub));
        long gitHubId = Objects.requireNonNull(gitHub.getId());
        var administrator = new Account("Administrator");
        administrator.setAppRole(Account.AppRole.APP_ADMIN);
        long adminId =
                Objects.requireNonNull(accounts.saveAndFlush(administrator).getId());
        long approval = GitLabMergeRequestReadiness.generateApprovalNativeId(MERGE_REQUEST, REVIEWER);
        long commented = GitLabReviewReconciler.generateCommentedReviewNativeId(DISCUSSION, REVIEWER);
        long changesRequested = GitLabReviewReconciler.generateChangesRequestedNativeId(NOTE, REVIEWER);
        long colleagueApproval = GitLabMergeRequestReadiness.generateApprovalNativeId(MERGE_REQUEST, 4343L);
        // The seeder resolves no foreign keys, so each review is seeded without its merge request.
        transactions.executeWithoutResult(status -> {
            jdbc.execute("SET LOCAL session_replication_role = 'replica'");
            var rows = new SchemaRowSeeder(jdbc);
            rows.insert("pull_request_review", review(996901L, approval, providerId, reviewer.getId(), "APPROVED"));
            rows.insert("pull_request_review", review(996902L, commented, providerId, reviewer.getId(), "COMMENTED"));
            rows.insert(
                    "pull_request_review",
                    review(996903L, changesRequested, providerId, reviewer.getId(), "CHANGES_REQUESTED"));
            // A colleague's live approval keeps its key; the erased person's GitHub review keeps GitHub's ID.
            rows.insert(
                    "pull_request_review",
                    review(996904L, colleagueApproval, providerId, colleague.getId(), "APPROVED"));
            rows.insert("pull_request_review", review(996905L, 996905L, gitHubId, gitHubReviewer.getId(), "APPROVED"));
        });

        var service = TestErasure.of(beans).only("pull_request_review").build();
        var preview = service.preview(
                adminId,
                null,
                List.of(new PersonIdentity(providerId, "4242", null), new PersonIdentity(gitHubId, "4242", null)));
        service.requestErasure(preview.request().getId(), adminId, true, false);
        ErasureFixtures.run(service, preview.request().getId());
        assertThat(service.get(preview.request().getId()).request().getState())
                .isEqualTo(PersonDataRequest.State.COMPLETE);
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM pull_request_review WHERE id IN (996901, 996902, 996903, 996905)"
                                + " AND author_id IS NULL",
                        Long.class))
                .as("the erasure cleared each review's author")
                .isEqualTo(4L);

        var soft = new SoftAssertions();
        soft.assertThat(nativeId(996901L))
                .as("the approval's ID is -id, derived from no one")
                .isEqualTo(-996901L);
        soft.assertThat(nativeId(996902L))
                .as("the COMMENTED review's ID is -id")
                .isEqualTo(-996902L);
        soft.assertThat(nativeId(996903L))
                .as("the changes-requested review's ID is -id")
                .isEqualTo(-996903L);
        soft.assertThat(nativeId(996904L))
                .as("a colleague's live approval keeps its key")
                .isEqualTo(colleagueApproval);
        soft.assertThat(nativeId(996905L))
                .as("a GitHub review keeps the ID GitHub issued")
                .isEqualTo(996905L);
        soft.assertAll();
    }

    private static Map<String, Object> review(long id, long nativeId, long providerId, Long author, String state) {
        return Map.of("id", id, "native_id", nativeId, "provider_id", providerId, "author_id", author, "state", state);
    }

    private long nativeId(long reviewId) {
        return Objects.requireNonNull(
                jdbc.queryForObject("SELECT native_id FROM pull_request_review WHERE id=?", Long.class, reviewId));
    }
}
