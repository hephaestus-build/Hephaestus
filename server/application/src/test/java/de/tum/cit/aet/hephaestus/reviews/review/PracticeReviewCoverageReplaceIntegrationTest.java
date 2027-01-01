package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

class PracticeReviewCoverageReplaceIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    WebTestClient http;

    Scenario scenario;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        // The workspace reads GitHub, so only a member with a linked GitHub account is eligible.
        jdbc.sql("""
                INSERT INTO identity(account_id, server_id, provider_user_key, linked_via)
                SELECT :account, id, :user, 'SIGN_IN' FROM integration_server
                WHERE type = 'GITHUB' AND server_url = 'https://github.com'
                """)
                .param("account", scenario.account().getId())
                .param("user", "coverage-" + scenario.account().getId())
                .update();
    }

    String root() {
        return "/workspaces/" + scenario.workspace().getWorkspaceSlug();
    }

    WebTestClient.ResponseSpec get(String path) {
        return http.get()
                .uri(root() + path)
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange();
    }

    @Autowired
    PracticeReviewCoverageService coverage;

    @Autowired
    ReviewSettingsService reviewSettings;

    @Autowired
    @FixtureSql.Rows
    JdbcClient jdbc;

    @Autowired
    MembershipRepository memberships;

    @Autowired
    WorkspaceRepository workspaces;

    @Autowired
    PlatformTransactionManager transactions;

    @Test
    void selectedEmptyIsDifferentFromAll() {
        ReviewSettingsFixtures.replace(
                reviewSettings,
                WorkspacePortFixtures.queries(workspaces)
                        .findById(scenario.workspace().getId())
                        .orElseThrow(),
                new WorkspaceReviewScope(ReviewScopeMode.SELECTED, ReviewScopeMode.SELECTED, List.of(), List.of()));
        assertThat(coverage.scope(WorkspacePortFixtures.queries(workspaces)
                                .findById(scenario.workspace().getId())
                                .orElseThrow())
                        .accountIds())
                .isEmpty();
        assertThat(coverage.scope(WorkspacePortFixtures.queries(workspaces)
                                .findById(scenario.workspace().getId())
                                .orElseThrow())
                        .admitsPerson(scenario.account().getId()))
                .isFalse();
        ReviewSettingsFixtures.replace(
                reviewSettings,
                WorkspacePortFixtures.queries(workspaces)
                        .findById(scenario.workspace().getId())
                        .orElseThrow(),
                WorkspaceReviewScope.ALL);
        assertThat(coverage.scope(WorkspacePortFixtures.queries(workspaces)
                                .findById(scenario.workspace().getId())
                                .orElseThrow())
                        .admitsPerson(scenario.account().getId()))
                .isTrue();
    }

    @Test
    void selectedAccountsAreStoredOnMembership() {
        ReviewSettingsFixtures.replace(
                reviewSettings,
                WorkspacePortFixtures.queries(workspaces)
                        .findById(scenario.workspace().getId())
                        .orElseThrow(),
                new WorkspaceReviewScope(
                        ReviewScopeMode.ALL,
                        ReviewScopeMode.SELECTED,
                        List.of(),
                        List.of(scenario.account().getId())));
        assertThat(coverage.scope(WorkspacePortFixtures.queries(workspaces)
                                .findById(scenario.workspace().getId())
                                .orElseThrow())
                        .accountIds())
                .containsExactly(scenario.account().getId());
        ReviewSettingsFixtures.replace(
                reviewSettings,
                WorkspacePortFixtures.queries(workspaces)
                        .findById(scenario.workspace().getId())
                        .orElseThrow(),
                WorkspaceReviewScope.ALL);
        assertThat(coverage.scope(WorkspacePortFixtures.queries(workspaces)
                                .findById(scenario.workspace().getId())
                                .orElseThrow())
                        .accountIds())
                .isEmpty();
    }

    @Test
    void foreignAccountIsRejectedWithoutChangingScope() {
        var other = data.scenario();
        assertThatThrownBy(() -> ReviewSettingsFixtures.replace(
                        reviewSettings,
                        WorkspacePortFixtures.queries(workspaces)
                                .findById(scenario.workspace().getId())
                                .orElseThrow(),
                        new WorkspaceReviewScope(
                                ReviewScopeMode.ALL,
                                ReviewScopeMode.SELECTED,
                                List.of(),
                                List.of(other.account().getId()))))
                .isInstanceOf(InvalidReviewScopeException.class);
        assertThat(coverage.scope(WorkspacePortFixtures.queries(workspaces)
                                .findById(scenario.workspace().getId())
                                .orElseThrow())
                        .personMode())
                .isEqualTo(ReviewScopeMode.ALL);
    }

    @Test
    void hiddenAndNoAiMembersAreNotEligible() {
        assertThat(coverage.eligibleAccountIds(scenario.workspace().getId()))
                .contains(scenario.account().getId());
        jdbc.sql("UPDATE membership SET hidden=true WHERE workspace_id=:ws AND account_id=:id")
                .param("ws", scenario.workspace().getId())
                .param("id", scenario.account().getId())
                .update();
        assertThat(coverage.eligibleAccountIds(scenario.workspace().getId())).isEmpty();
        jdbc.sql("UPDATE membership SET hidden=false WHERE workspace_id=:ws AND account_id=:id")
                .param("ws", scenario.workspace().getId())
                .param("id", scenario.account().getId())
                .update();
        jdbc.sql("UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=:id")
                .param("id", scenario.account().getId())
                .update();
        assertThat(coverage.eligibleAccountIds(scenario.workspace().getId())).isEmpty();
    }

    /** Neither the counts nor the answer to a scope change says whether the selected person allows AI. */
    @Test
    void shouldAnswerAScopeOfOnePersonTheSameWhateverThatPersonChose() {
        var workspace = WorkspacePortFixtures.queries(workspaces)
                .findById(scenario.workspace().getId())
                .orElseThrow();
        var onlyThem = new WorkspaceReviewScope(
                ReviewScopeMode.ALL,
                ReviewScopeMode.SELECTED,
                List.of(),
                List.of(Objects.requireNonNull(scenario.account().getId())));
        var before = coverage.preview(workspace, onlyThem, 0);
        assertThat(before.proposed().selectedPeople()).isEqualTo(1);

        jdbc.sql("UPDATE account SET ai_choice='NO_AI',ai_choice_at=now() WHERE id=:id")
                .param("id", scenario.account().getId())
                .update();

        assertThat(coverage.preview(workspace, onlyThem, 0)).isEqualTo(before);
        ReviewSettingsFixtures.replace(reviewSettings, workspace, onlyThem);
        // The choice itself still stops the review.
        assertThat(coverage.eligibleAccountIds(workspace.id())).isEmpty();
    }

    @Test
    void shouldKeepLoadedMembershipsCoherentWhenSelectionIsReplacedAndReset() {
        long workspaceId = scenario.workspace().getId();
        long accountId = Objects.requireNonNull(scenario.account().getId());
        new TransactionTemplate(transactions).executeWithoutResult(ignored -> {
            var workspace = workspaces.findById(workspaceId).orElseThrow();
            var member = memberships
                    .findById(new Membership.Id(workspaceId, accountId))
                    .orElseThrow();
            assertThat(member.isReviewSelected()).isFalse();
            ReviewSettingsFixtures.replace(
                    reviewSettings,
                    WorkspacePortFixtures.reviewWorkspace(workspace),
                    new WorkspaceReviewScope(
                            ReviewScopeMode.ALL, ReviewScopeMode.SELECTED, List.of(), List.of(accountId)));
            assertThat(member.isReviewSelected()).isTrue();
            assertThat(coverage.scope(WorkspacePortFixtures.reviewWorkspace(workspace))
                            .accountIds())
                    .containsExactly(accountId);
            ReviewSettingsFixtures.replace(
                    reviewSettings, WorkspacePortFixtures.reviewWorkspace(workspace), WorkspaceReviewScope.ALL);
            assertThat(member.isReviewSelected()).isFalse();
        });
        assertThat(coverage.scope(WorkspacePortFixtures.queries(workspaces)
                                .findById(scenario.workspace().getId())
                                .orElseThrow())
                        .accountIds())
                .isEmpty();
    }
}
