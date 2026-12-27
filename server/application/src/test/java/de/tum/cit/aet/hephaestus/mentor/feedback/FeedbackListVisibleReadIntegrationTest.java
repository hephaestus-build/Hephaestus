package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentor.feedback.dto.FeedbackCopyCountsDTO;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.model.ResultFacts;
import de.tum.cit.aet.hephaestus.reviews.result.FeedbackViews;
import de.tum.cit.aet.hephaestus.reviews.result.ResultFactsQuery;
import de.tum.cit.aet.hephaestus.reviews.result.ResultVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.review.TeamContent;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.MockSecurityContextUtils;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.QueryPlans;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.data.domain.PageRequest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.context.SecurityContextHolder;
import tools.jackson.databind.ObjectMapper;

class FeedbackListVisibleReadIntegrationTest extends BaseIntegrationTest {
    private static final Instant AT = Instant.parse("2026-01-01T00:00:00Z");
    private static final FeedbackQueryFilter ALL =
            new FeedbackQueryFilter(null, null, null, null, null, null, null, null, null, null, null, null, null, null);

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private FeedbackBasisRepository basisRows;

    @Autowired
    private ResultFactsQuery results;

    @Autowired
    private FeedbackViews views;

    @Autowired
    private FeedbackQueryRepository queries;

    @Autowired
    private ProductReferenceQuery references;

    @Autowired
    private FeedbackCopyRepository copies;

    @Autowired
    private FeedbackVisibilityService visibility;

    @Autowired
    private Practices practices;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private SqlReadMeasurement reads;

    @Autowired
    private QueryPlans plans;

    @Autowired
    private JdbcClient jdbc;

    @BeforeEach
    void clean() {
        databaseTestUtils.cleanDatabase();
    }

    @AfterEach
    void clearAuthentication() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void shouldKeepPrivateAndPartlyPermittedTextHiddenAndCountCopies() {
        var scenario = data.scenario();
        authenticate(scenario);
        var permitted = data.operationalResult(scenario, ResultOutcome.NOT_MET, AT);
        var denied = data.result(data.onOtherWork(scenario), ResultOutcome.NOT_MET, AT.plusSeconds(1));
        var visibleId = feedback(permitted, FeedbackDestination.ON_WORK, "a".repeat(241));
        var hiddenId = feedback(denied, FeedbackDestination.ON_WORK, "Hidden feedback");
        var copyOnlyId = feedback(denied, FeedbackDestination.ON_WORK, null);
        copy(copyOnlyId, scenario.workspace().getId(), FeedbackCopyState.PLANNED, 0, "Kept copy");
        var pageId = feedback(permitted, FeedbackDestination.PRACTICE_PAGE, "Private page text");
        var conversationId = feedback(permitted, FeedbackDestination.CONVERSATION, "Private conversation text");
        var mixedId = feedback(permitted, FeedbackDestination.ON_WORK, "Mixed evidence");
        basis(mixedId, denied, 1);
        int position = 0;
        for (var entry : Map.of(
                        FeedbackCopyState.PLANNED,
                        1,
                        FeedbackCopyState.WRITE_STARTED,
                        2,
                        FeedbackCopyState.POSTED,
                        3,
                        FeedbackCopyState.FAILED,
                        4,
                        FeedbackCopyState.WITHHELD,
                        5,
                        FeedbackCopyState.RETRACTED,
                        6)
                .entrySet()) {
            for (int index = 0; index < entry.getValue(); index++)
                copy(visibleId, scenario.workspace().getId(), entry.getKey(), position++, "Copy text");
        }
        var policy = mock(ResultVisibilityPolicy.class);
        when(policy.permitsHistory(
                        eq(scenario.workspace().getId()),
                        anyCollection(),
                        eq(SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)))
                .thenReturn(Set.of(permitted.getId()));
        var query = query(policy);

        var measured = reads.measure(
                () -> query.list(scenario.workspace().getId(), ALL, PageRequest.of(0, 32), TeamContent.NONE));

        var byId = measured.value().getContent().stream().collect(Collectors.toMap(row -> row.id(), row -> row));
        var visible = Objects.requireNonNull(byId.get(visibleId));
        assertThat(visible.bodyPreview()).isEqualTo("a".repeat(240));
        assertThat(visible.bodyTruncated()).isTrue();
        assertThat(visible.textHidden()).isFalse();
        assertThat(visible.copyCounts()).isEqualTo(new FeedbackCopyCountsDTO(1, 2, 3, 4, 5, 6));
        assertThat(byId).doesNotContainKey(conversationId);
        for (var id : List.of(hiddenId, copyOnlyId, mixedId, pageId)) {
            var hidden = Objects.requireNonNull(byId.get(id));
            assertThat(hidden.bodyPreview()).isNull();
            assertThat(hidden.textHidden()).isTrue();
            assertThat(hidden.bodyTruncated()).isFalse();
        }
        assertThat(Objects.requireNonNull(byId.get(mixedId)).resultCount())
                .as("the withheld personal result hides the text and is not counted")
                .isEqualTo(1);
        assertThat(Objects.requireNonNull(byId.get(copyOnlyId)).copyCounts().planned())
                .isEqualTo(1);
        assertThat(plans.fullScans(measured.sql())).isEmpty();
    }

    /** ADR 0125: only feedback on the work names its developer, as the work itself does. */
    @Test
    void shouldNameTheDeveloperOnlyOnFeedbackOnTheWork() {
        var scenario = data.scenario();
        authenticate(scenario);
        long ws = scenario.workspace().getId();
        var result = data.result(scenario, ResultOutcome.NOT_MET, AT);
        var onWork = feedback(result, FeedbackDestination.ON_WORK, "Feedback on the work");
        var page = feedback(result, FeedbackDestination.PRACTICE_PAGE, "Private page text");
        var conversation = feedback(result, FeedbackDestination.CONVERSATION, "Private conversation text");
        var policy = mock(ResultVisibilityPolicy.class);
        when(policy.permitsHistory(eq(ws), anyCollection(), eq(SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)))
                .thenReturn(Set.of(result.getId()));

        var byId = query(policy).list(ws, ALL, PageRequest.of(0, 32), TeamContent.NONE).getContent().stream()
                .collect(Collectors.toMap(row -> row.id(), row -> row));

        assertThat(Objects.requireNonNull(byId.get(onWork)).person())
                .as("approving feedback on the work authorizes a comment to that person")
                .isNotNull();
        assertThat(Objects.requireNonNull(byId.get(page)).person()).isNull();
        assertThat(byId).doesNotContainKey(conversation);
    }

    @Test
    void shouldKeepVisibleFeedbackReadsBoundedAsThePageGrows() {
        var scenario = data.scenario();
        authenticate(scenario);
        for (int index = 0; index < 2; index++)
            feedback(
                    data.result(data.onOtherWork(scenario), ResultOutcome.NOT_MET, AT.plusSeconds(index)),
                    FeedbackDestination.ON_WORK,
                    "Visible feedback");
        var policy = mock(ResultVisibilityPolicy.class);
        when(policy.permitsHistory(
                        eq(scenario.workspace().getId()),
                        anyCollection(),
                        eq(SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)))
                .thenAnswer(invocation -> {
                    Collection<ResultFacts> rows = invocation.getArgument(1);
                    return rows.stream().map(ResultFacts::id).collect(Collectors.toSet());
                });
        var query = query(policy);
        var small = reads.measure(
                () -> query.list(scenario.workspace().getId(), ALL, PageRequest.of(0, 32), TeamContent.NONE));
        for (int index = 2; index < 8; index++) {
            var work = data.onOtherWork(scenario);
            var developer = data.member(scenario.workspace().getId());
            feedback(
                    data.result(
                            new ReviewIntegrationData.Scenario(
                                    work.workspace(), developer, work.practice(), work.item()),
                            ResultOutcome.NOT_MET,
                            AT.plusSeconds(index)),
                    FeedbackDestination.ON_WORK,
                    "Visible feedback");
        }

        var larger = reads.measure(
                () -> query.list(scenario.workspace().getId(), ALL, PageRequest.of(0, 32), TeamContent.NONE));

        assertThat(small.value().getContent()).hasSize(2);
        assertThat(larger.value().getContent()).hasSize(8).allSatisfy(row -> {
            assertThat(row.bodyPreview()).isEqualTo("Visible feedback");
            assertThat(row.textHidden()).isFalse();
            assertThat(row.resultCount()).as("a personal result").isZero();
        });
        assertThat(larger.cost().statements())
                .as("small=%s, larger=%s", small.cost(), larger.cost())
                .isEqualTo(small.cost().statements());
        assertThat(plans.fullScans(small.sql())).isEmpty();
        assertThat(plans.fullScans(larger.sql())).isEmpty();
    }

    // Substitute only the policy without adding a Spring context for this visibility matrix.
    private FeedbackListReadQuery query(ResultVisibilityPolicy policy) {
        var snapshots = new FeedbackBasisRead(basisRows, results, policy, views);
        return new FeedbackListReadQuery(queries, snapshots, references, copies, visibility, practices, mapper);
    }

    private void authenticate(ReviewIntegrationData.Scenario scenario) {
        SecurityContextHolder.setContext(MockSecurityContextUtils.createSecurityContext(
                Objects.requireNonNull(scenario.account().getId()).toString(), new String[0], "feedback-reader-token"));
    }

    private UUID feedback(Result result, FeedbackDestination destination, @Nullable String body) {
        var id = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,created_at,delivered_at)
            VALUES(:id,:ws,:review,:item,(SELECT kind FROM item WHERE id=:item AND workspace_id=:ws),:developer,:destination,'DELIVERED',:body,:at,:at)
            """)
                .param("id", id)
                .param("ws", result.getWorkspaceId())
                .param("review", result.getReviewId())
                .param("item", result.getItemId())
                .param("developer", result.getDeveloperId())
                .param("destination", destination.name())
                .param("body", body)
                .param("at", Timestamp.from(result.getRecordedAt()))
                .update();
        basis(id, result, 0);
        return id;
    }

    private void basis(UUID feedbackId, Result result, int ordinal) {
        jdbc.sql("""
            INSERT INTO text_source(id,workspace_id,feedback_id,result_id,person_account_id,ordinal)
            VALUES(:id,:ws,:feedback,:result,:developer,:ordinal)
            """)
                .param("id", UUID.randomUUID())
                .param("ws", result.getWorkspaceId())
                .param("feedback", feedbackId)
                .param("result", result.getId())
                .param("developer", result.getDeveloperId())
                .param("ordinal", ordinal)
                .update();
    }

    private void copy(UUID feedbackId, long workspaceId, FeedbackCopyState state, int position, String body) {
        JdbcClient.create(PostgreSQLTestContainer.ownerJdbc())
                .sql("""
                WITH sample (id,workspace_id,feedback_id,kind,position,path,body,state,created_at,write_started_at,posted_at) AS (
                 VALUES (CAST(:id AS uuid),:ws,CAST(:feedback AS uuid),'FILE_NOTE',CAST(:position AS integer),'src/Example.java',:body,:state,CAST(:at AS timestamptz),CAST(:started AS timestamptz),CAST(:posted AS timestamptz))
                ), stored AS (
                 INSERT INTO feedback_copy (id,workspace_id,feedback_id,kind,position,path,body,created_at)
                 SELECT id,workspace_id,feedback_id,kind,position,path,body,created_at FROM sample RETURNING id
                )
                INSERT INTO comment_placement (copy_id,workspace_id,owner_id,wanted,seen,state,write_started_at,posted_at)
                SELECT id,workspace_id,feedback_id,'PRESENT',CASE state WHEN 'POSTED' THEN 'PRESENT' WHEN 'RETRACTED' THEN 'GONE' WHEN 'WRITE_STARTED' THEN 'UNKNOWN' ELSE 'NOTHING' END,
                       state,write_started_at,posted_at FROM sample JOIN stored USING(id)
                """)
                .param("id", UUID.randomUUID())
                .param("ws", workspaceId)
                .param("feedback", feedbackId)
                .param("position", position)
                .param("body", body)
                .param("state", state.name())
                .param("at", Timestamp.from(AT.plusSeconds(10)))
                .param("started", state == FeedbackCopyState.WRITE_STARTED ? Timestamp.from(AT.plusSeconds(10)) : null)
                .param(
                        "posted",
                        state == FeedbackCopyState.POSTED || state == FeedbackCopyState.RETRACTED
                                ? Timestamp.from(AT.plusSeconds(10))
                                : null)
                .update();
    }
}
