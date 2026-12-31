package de.tum.cit.aet.hephaestus.mentoring.review;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.mentoring.feedback.dto.DeliveredWorkFeedbackItemDTO;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData.Scenario;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.annotation.Transactional;

@Transactional
class DeliveredWorkFeedbackRepositoryIntegrationTest extends BaseIntegrationTest {
    @Autowired
    ReviewIntegrationData data;

    @Autowired
    WebTestClient http;

    Scenario scenario;

    long scenarioAccountId;

    @BeforeEach
    void setUp() {
        databaseTestUtils.cleanDatabase();
        scenario = data.scenario();
        scenarioAccountId = Objects.requireNonNull(scenario.account().getId());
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
    DeliveredWorkFeedbackRepository ledger;

    @Autowired
    JdbcClient jdbc;

    @Test
    void confirmedCopyRemainsVisibleWhenItsSiblingWriteIsUnconfirmed() {
        var result = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        var feedback = feedback(result, "UNCONFIRMED");
        copy(result, feedback, 0, true);
        copy(result, feedback, 1, false);
        var metadata = read(result);
        assertThat(metadata).singleElement().satisfies(f -> {
            assertThat(f.id()).isEqualTo(feedback);
            assertThat(f.copies()).hasSize(1);
            assertThat(f.copies().getFirst().externalRef()).isEqualTo("comment-0");
        });
    }

    @Test
    void shouldLinkOnlyTheRemainingCommentsAndOmitTheLastOneWhenGone() {
        var result = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        var feedback = feedback(result, "DELIVERED");
        copy(result, feedback, 0, true);
        copy(result, feedback, 1, true);
        for (int position = 0; position < 2; position++) {
            jdbc.sql(
                            "UPDATE comment_placement SET seen='GONE' WHERE workspace_id=:ws AND owner_id=:feedback AND external_ref=:ref")
                    .param("ws", result.getWorkspaceId())
                    .param("feedback", feedback)
                    .param("ref", "comment-" + position)
                    .update();
            if (position == 0)
                assertThat(read(result).getFirst().copies())
                        .singleElement()
                        .satisfies(copy -> assertThat(copy.externalRef()).isEqualTo("comment-1"));
            else assertThat(read(result)).isEmpty();
        }
    }

    @Test
    void aWriteFenceWithoutReceiptDoesNotClaimDelivery() {
        var result = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        var feedback = feedback(result, "UNCONFIRMED");
        copy(result, feedback, 0, false);
        assertThat(read(result)).isEmpty();
    }

    @Test
    void replacedFeedbackIsOmittedEvenWhenItHasAConfirmedCopy() {
        var result = data.result(scenario, ResultOutcome.NOT_MET, Instant.now());
        var feedback = feedback(result, "REPLACED");
        copy(result, feedback, 0, true);
        assertThat(read(result)).isEmpty();
    }

    List<DeliveredWorkFeedbackItemDTO> read(Result result) {
        long ws = result.getWorkspaceId();
        var pieces = ledger.delivered(ws, scenarioAccountId, result.getItemId());
        if (pieces.isEmpty()) return List.of();
        var ids = pieces.stream()
                .map(DeliveredWorkFeedbackRepository.DeliveredRow::getId)
                .toList();
        return DeliveredWorkFeedbackRepository.describe(pieces, ledger.copies(ws, ids), Map.of());
    }

    UUID feedback(Result result, String state) {
        var id = UUID.randomUUID();
        jdbc.sql("INSERT INTO"
                        + " feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,stop_reason,body,checks,created_at,delivered_at)"
                        + " VALUES(:id,:ws,:review,:item,(SELECT kind FROM item WHERE id=:item AND workspace_id=:ws),:developer,'ON_WORK',:state,CASE WHEN :state='UNCONFIRMED' THEN 'DELIVERY_UNCONFIRMED' END,'Recorded"
                        + " feedback','{}'::jsonb,:at,CASE WHEN :state='DELIVERED' THEN CAST(:at AS timestamptz) END)")
                .param("id", id)
                .param("ws", result.getWorkspaceId())
                .param("review", result.getReviewId())
                .param("item", result.getItemId())
                .param("developer", scenarioAccountId)
                .param("state", state)
                .param("at", Timestamp.from(result.getRecordedAt()))
                .update();
        jdbc.sql("INSERT INTO text_source(id,workspace_id,feedback_id,result_id,person_account_id,ordinal)"
                        + " VALUES(:id,:ws,:feedback,:result,:developer,0)")
                .param("id", UUID.randomUUID())
                .param("ws", result.getWorkspaceId())
                .param("feedback", id)
                .param("result", result.getId())
                .param("developer", scenarioAccountId)
                .update();
        return id;
    }

    void copy(Result result, UUID feedback, int position, boolean posted) {
        var id = UUID.randomUUID();
        jdbc.sql("""
            WITH added AS (
                INSERT INTO feedback_copy(id,workspace_id,feedback_id,kind,position,created_at)
                VALUES(:id,:ws,:feedback,'SUMMARY',:position,:at)
                RETURNING id,workspace_id,feedback_id
            )
            INSERT INTO comment_placement(copy_id,workspace_id,owner_id,wanted,seen,state,write_started_at,write_key,write_marker,external_ref,external_url,posted_at)
            SELECT id,workspace_id,feedback_id,'PRESENT',:seen,:state,:at,:key,:marker,:ref,:url,:posted FROM added
            """)
                .param("seen", posted ? "PRESENT" : "UNKNOWN")
                .param("id", id)
                .param("ws", result.getWorkspaceId())
                .param("feedback", feedback)
                .param("position", position)
                .param("state", posted ? "POSTED" : "WRITE_STARTED")
                .param("at", Timestamp.from(result.getRecordedAt()))
                .param("key", id.toString())
                .param("marker", FeedbackTestMarkers.copyMarker(id))
                .param("ref", posted ? "comment-" + position : null)
                .param("url", posted ? "https://example.test/comment/" + position : null)
                .param("posted", posted ? Timestamp.from(result.getRecordedAt()) : null)
                .update();
    }
}
