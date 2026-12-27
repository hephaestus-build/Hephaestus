package de.tum.cit.aet.hephaestus.mentor.review;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewLookupData;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;

class DeliveredWorkFeedbackControllerIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    WebTestClient http;

    @Autowired
    ReviewLookupData lookup;

    @Autowired
    ProductReferenceQuery references;

    @Autowired
    JdbcClient jdbc;

    Scenario scenario;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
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

    @Test
    void shouldResolveTheReviewedItemWhenTheFeedbackAddressShowsAGitHubTab() {
        var item = lookup.work(scenario.workspace(), IdentityProviderType.GITHUB, true);
        var reference = Objects.requireNonNull(
                references.items(item.workspaceId(), List.of(item.itemId())).get(item.itemId()));
        http.get()
                .uri(b -> b.path(root() + "/practices/feedback/on-work")
                        .queryParam("url", reference.url() + "/files?tab=checks")
                        .build())
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.item.id")
                .isEqualTo(Long.toString(item.itemId()))
                .jsonPath("$.feedback.length()")
                .isEqualTo(0);
    }

    @Test
    void shouldLabelEachDeliveredCopyByItsKind() {
        var item = lookup.work(scenario.workspace(), IdentityProviderType.GITHUB, true);
        var reference = Objects.requireNonNull(
                references.items(item.workspaceId(), List.of(item.itemId())).get(item.itemId()));
        var url = Objects.requireNonNull(reference.url());
        var result = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        var feedback = UUID.randomUUID();
        var copy = FeedbackIds.copy(feedback, FeedbackCopyKind.SUMMARY, 0);
        var at = Timestamp.from(Instant.now());
        jdbc.sql(
                        "INSERT INTO"
                                + " feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,created_at,delivered_at)"
                                + " VALUES(:id,:ws,:review,:item,(SELECT kind FROM item WHERE id=:item AND workspace_id=:ws),:developer,'ON_WORK','DELIVERED','Review this change.',:at,:at)")
                .param("id", feedback)
                .param("ws", item.workspaceId())
                .param("review", result.getReviewId())
                .param("item", item.itemId())
                .param("developer", scenario.account().getId())
                .param("at", at)
                .update();
        JdbcClient.create(PostgreSQLTestContainer.ownerJdbc())
                .sql("""
                WITH sample (id,workspace_id,feedback_id,kind,position,state,write_key,write_marker,write_started_at,external_ref,external_url,posted_at,created_at) AS (
                 VALUES (CAST(:id AS uuid),:ws,CAST(:feedback AS uuid),'SUMMARY',0,'POSTED',:key,:marker,CAST(:at AS timestamptz),'copy-1',:url,CAST(:at AS timestamptz),CAST(:at AS timestamptz))
                ), stored AS (
                 INSERT INTO feedback_copy (id,workspace_id,feedback_id,kind,position,created_at)
                 SELECT id,workspace_id,feedback_id,kind,position,created_at FROM sample RETURNING id
                )
                INSERT INTO comment_placement (copy_id,workspace_id,owner_id,wanted,seen,state,write_key,write_marker,write_started_at,external_ref,external_url,posted_at)
                SELECT id,workspace_id,feedback_id,'PRESENT','PRESENT',
                       state,write_key,write_marker,write_started_at,external_ref,external_url,posted_at FROM sample JOIN stored USING(id)
                """)
                .param("id", copy)
                .param("ws", item.workspaceId())
                .param("feedback", feedback)
                .param("key", copy.toString())
                .param("marker", FeedbackTestMarkers.copyMarker(copy))
                .param("at", at)
                .param("url", url + "#issuecomment-1")
                .update();

        http.get()
                .uri(b -> b.path(root() + "/practices/feedback/on-work")
                        .queryParam("url", url)
                        .build())
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.feedback[0].copies[0].kindLabel.code")
                .isEqualTo("feedback.copy-kind.summary")
                .jsonPath("$.feedback[0].copies[0].kindLabel.text")
                .isEqualTo("Summary");
    }

    @Test
    void unmatchedPageLeavesOutTheItemAndReturnsEmptyFeedback() {
        http.get()
                .uri(b -> b.path(root() + "/practices/feedback/on-work")
                        .queryParam("url", "https://github.com/unknown/project/pull/1")
                        .build())
                .headers(h -> h.setBearerAuth(ReviewIntegrationData.memberToken(scenario)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.item")
                .doesNotExist()
                .jsonPath("$.feedback.length()")
                .isEqualTo(0);
    }

    @Test
    void lookupRequiresAuthentication() {
        http.get()
                .uri(b -> b.path(root() + "/practices/feedback/on-work")
                        .queryParam("url", "https://github.com/owner/project/pull/1")
                        .build())
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
    }
}
