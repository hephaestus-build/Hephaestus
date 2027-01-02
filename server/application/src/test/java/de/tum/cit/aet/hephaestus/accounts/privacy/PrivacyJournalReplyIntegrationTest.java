package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.Feedback;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.FeedbackResponseRequestDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceController;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackResolution;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.reactive.server.WebTestClient;

/** A reply that writes no synchronous fact never waits for the journal bucket, even while the bucket is unreachable. */
@Tag("integration")
class PrivacyJournalReplyIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @MockitoBean
    private PrivacyJournalObjectStore bucket;

    @Autowired
    private WebTestClient client;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private ReviewIntegrationData reviews;

    @Autowired
    private FeedbackRepository feedback;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    private ConnectionRepository connections;

    @Test
    void shouldNotWaitForAnUnreachableBucketOnASettingChange() {
        when(bucket.store(any(), any())).thenReturn(false);
        var accountId = Objects.requireNonNull(
                accounts.saveAndFlush(new Account("Test account")).getId());
        client.post()
                .uri("/user/settings")
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + accountId))
                .bodyValue(Map.of("practiceFeedbackDeliveryEnabled", false))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.practiceFeedbackDeliveryEnabled")
                .isEqualTo(false);
        verifyNoInteractions(bucket);
    }

    @Test
    void shouldNotWaitForAnUnreachableBucketOnADisagreement() {
        when(bucket.store(any(), any())).thenReturn(false);
        var scenario = reviews.scenario();
        var check = reviews.check(scenario, CheckOutcome.NOT_MET, Instant.now());
        // The response fence admits a developer with a provider identity.
        var developer = persistUser("journal-disagreer");
        ensureMembership(scenario.workspace(), developer, WorkspaceRole.MEMBER);
        var developerId = accountId(developer);
        var delivered = feedback.saveAndFlush(Feedback.builder()
                .id(UUID.randomUUID())
                .workspaceId(scenario.workspace().getId())
                .reviewId(check.getReviewId())
                .itemKind(scenario.item().getKind().value())
                .itemId(scenario.item().getId())
                .developerId(developerId)
                .destination(FeedbackDestination.PRACTICE_PAGE)
                .state(FeedbackState.DELIVERED)
                .body("Add a focused regression test.")
                .createdAt(Instant.now())
                .deliveredAt(Instant.now())
                .build());

        client.put()
                .uri(
                        "/workspaces/{slug}/practices/feedback/{feedbackId}/response",
                        scenario.workspace().getWorkspaceSlug(),
                        delivered.getId())
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + developerId))
                .bodyValue(new FeedbackResponseRequestDTO(
                        null, FeedbackResolution.DISAGREE, "The test already covers this case.", null, null, null))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.resolution")
                .isEqualTo("DISAGREE");
        verifyNoInteractions(bucket);
    }

    @Test
    void shouldNotWaitForAnUnreachableBucketOnACorrection() {
        when(bucket.store(any(), any())).thenReturn(false);
        var scenario = reviews.scenario();
        var check = reviews.operationalCheck(scenario, CheckOutcome.NOT_MET, Instant.now());

        client.post()
                .uri(
                        "/workspaces/{slug}/practices/reviews/checks/{checkId}/marks",
                        scenario.workspace().getWorkspaceSlug(),
                        check.getId())
                .headers(headers -> headers.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(Map.of("kind", "INCORRECT", "reason", "The check read the wrong file"))
                .exchange()
                .expectStatus()
                .isCreated()
                .expectBody()
                .jsonPath("$.kind")
                .isEqualTo("INCORRECT");
        verifyNoInteractions(bucket);
    }

    /** The answer waits for a limited number of records. A deletion that erased everything must not answer 503. */
    @Test
    void shouldConfirmEveryRecordOfADeletionThatEndsManyConnections() {
        when(bucket.store(any(), any())).thenReturn(true);
        var owner = persistUser("journal-deletion-owner");
        var workspace = createWorkspace("journal-gone", "Journal gone", "journal-gone", AccountType.ORG, owner);
        var live = new Connection(
                workspace.getId(), IntegrationKind.GITLAB, new GitLabConfig("https://gitlab.example.test", 41L, null));
        ConnectionFixtures.reachState(live, ConnectionState.ACTIVE);
        connections.saveAndFlush(live);
        for (int earlier = 0; earlier < 6; earlier++) {
            var removed = ConnectionFixtures.slack(
                    workspace.getId(), new SlackConfig("T-gone-" + earlier, "Engineering", null));
            ConnectionFixtures.removeAndKeepData(removed, Instant.now().plus(Duration.ofDays(6)));
            connections.saveAndFlush(removed);
        }

        client.delete()
                .uri("/workspaces/{slug}", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + accountId(owner)))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        AuditedRequestCheck.acceptBulk(WorkspaceController.class, "purgeWorkspace", 2);

        assertThat(jdbc.queryForList(
                        "SELECT kind FROM privacy_journal WHERE refs->>'workspaceId' = ? AND shipped_at IS NOT NULL",
                        String.class,
                        workspace.getId().toString()))
                .hasSize(10)
                .contains(
                        "WORKSPACE_DELETION_REQUESTED", "CONNECTION_REMOVED", "CONNECTION_ERASED", "WORKSPACE_PURGED");
    }
}
