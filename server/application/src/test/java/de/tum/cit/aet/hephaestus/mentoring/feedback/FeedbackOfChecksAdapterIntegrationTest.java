package de.tum.cit.aet.hephaestus.mentoring.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.actions.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentoring.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.check.CheckFactsQuery;
import de.tum.cit.aet.hephaestus.reviews.check.CheckVisibilityPolicy;
import de.tum.cit.aet.hephaestus.reviews.check.FeedbackViews;
import de.tum.cit.aet.hephaestus.reviews.check.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackOfChecks.Copy;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackOfChecks.CopyState;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackOfChecks.Kind;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackOfChecks.OnPracticePage;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackOfChecks.OnWork;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackOfChecks.Piece;
import de.tum.cit.aet.hephaestus.reviews.review.FeedbackOfChecks.State;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

class FeedbackOfChecksAdapterIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private ReviewFeedbackRead decisions;

    private static final Instant AT = Instant.parse("2026-01-01T00:00:00Z");
    private static final String URL = "https://github.com/example/repository/pull/1#comment-1";

    @Autowired
    private ReviewIntegrationData data;

    @Autowired
    private FeedbackRepository feedback;

    @Autowired
    private FeedbackBasisRepository basisRows;

    @Autowired
    private CheckFactsQuery checks;

    @Autowired
    private FeedbackViews views;

    @Autowired
    private FeedbackCopyRepository copies;

    @Autowired
    @FixtureSql.Rows
    private JdbcClient jdbc;

    @BeforeEach
    void clean() {
        databaseTestUtils.cleanDatabase();
    }

    @Test
    void shouldFollowAResultToTheCommentOnTheWork() {
        var scenario = data.scenario();
        var check = data.operationalCheck(scenario, CheckOutcome.NOT_MET, AT);
        var id = feedback(check, FeedbackDestination.ON_WORK, "Say why the change is needed.");
        copy(id, check, 0, FeedbackCopyState.POSTED, null, null);

        assertThat(read(Set.of(check), check))
                .containsExactly(new OnWork(
                        id,
                        List.of(check.getId()),
                        State.DELIVERED,
                        AT,
                        "Say why the change is needed.",
                        false,
                        List.of(new Copy(Kind.FILE_NOTE, CopyState.POSTED, AT, URL))));
    }

    @Test
    void shouldTellOfAPracticePageOnlyThatItWasPrepared() {
        var scenario = data.scenario();
        var check = data.operationalCheck(scenario, CheckOutcome.NOT_MET, AT);
        var id = feedback(check, FeedbackDestination.PRACTICE_PAGE, "Private words");
        var before = read(Set.of(check), check);

        respond(id, check, "DISAGREE");
        withdraw(id, check);

        assertThat(before).containsExactly(new OnPracticePage(id, List.of(check.getId())));
        assertThat(read(Set.of(check), check))
                .as("what the person does with a private card changes nothing for staff")
                .isEqualTo(before);
    }

    @Test
    void shouldKeepAConversationOut() {
        var scenario = data.scenario();
        var check = data.operationalCheck(scenario, CheckOutcome.NOT_MET, AT);
        feedback(check, FeedbackDestination.ON_WORK, "Words on the work");
        var before = read(Set.of(check), check);

        feedback(check, FeedbackDestination.CONVERSATION, "Private words");

        assertThat(before).hasSize(1);
        assertThat(read(Set.of(check), check)).isEqualTo(before);
    }

    @Test
    void shouldBringNoFeedbackForAResultThatStaffMayNotRead() {
        var scenario = data.scenario();
        var shared = data.operationalCheck(scenario, CheckOutcome.NOT_MET, AT);
        var personal = data.check(data.onOtherWork(scenario), CheckOutcome.NOT_MET, AT.plusSeconds(1));
        var mixed = feedback(shared, FeedbackDestination.ON_WORK, "Rests on both");
        basis(mixed, personal, 1);
        feedback(personal, FeedbackDestination.PRACTICE_PAGE, "Private words");
        var permitted = Set.of(shared, personal);

        assertThat(read(permitted, personal)).isEmpty();
        assertThat(read(permitted, shared, personal))
                .singleElement()
                .satisfies(piece -> assertThat(piece.checkIds()).containsExactly(shared.getId()));
    }

    @Test
    void shouldSayThatWordsAreHiddenWhileAnyEvidenceBehindThemIsWithheld() {
        var scenario = data.scenario();
        var shown = data.operationalCheck(scenario, CheckOutcome.NOT_MET, AT);
        var withheld = data.operationalCheck(data.onOtherWork(scenario), CheckOutcome.NOT_MET, AT.plusSeconds(1));
        var mixed = feedback(shown, FeedbackDestination.ON_WORK, "Rests on both");
        basis(mixed, withheld, 1);

        assertThat(onWork(read(Set.of(shown), shown))).satisfies(piece -> {
            assertThat(piece.text()).isNull();
            assertThat(piece.textHidden()).isTrue();
        });
    }

    @Test
    void shouldLeaveNoGapWhereAPrivateReasonStoppedAComment() {
        var scenario = data.scenario();
        var check = data.operationalCheck(scenario, CheckOutcome.NOT_MET, AT);
        var partly = feedback(check, FeedbackDestination.ON_WORK, "Partly posted");
        copy(partly, check, 0, FeedbackCopyState.POSTED, null, null);
        var before = read(Set.of(check), check);

        copy(partly, check, 1, FeedbackCopyState.WITHHELD, FeedbackStopReason.REACTED_DISAGREE, null);

        assertThat(onWork(before).copies()).hasSize(1);
        assertThat(read(Set.of(check), check)).isEqualTo(before);
    }

    @Test
    void shouldNotShowTheWordsOrCommentsThatAPrivateReasonStopped() {
        var scenario = data.scenario();
        var check = data.operationalCheck(scenario, CheckOutcome.NOT_MET, AT);
        var id = feedback(check, FeedbackDestination.ON_WORK, "Not sent");
        jdbc.sql("UPDATE feedback SET state='WITHHELD',stop_reason='REACTED_DISAGREE',delivered_at=NULL WHERE id=:id")
                .param("id", id)
                .update();
        copy(id, check, 0, FeedbackCopyState.WITHHELD, FeedbackStopReason.REACTED_DISAGREE, null);

        assertThat(read(Set.of(check), check))
                .containsExactly(new OnWork(id, List.of(check.getId()), State.WITHHELD, null, null, false, List.of()));
    }

    /** Only a comment that is on the work now has a link, and a comment that no read found may have been there. */
    @Test
    void shouldNameTheStateOfEachComment() {
        var scenario = data.scenario();
        var check = data.operationalCheck(scenario, CheckOutcome.NOT_MET, AT);
        var id = feedback(check, FeedbackDestination.ON_WORK, "Words");
        copy(id, check, 0, FeedbackCopyState.PLANNED, null, null);
        copy(id, check, 1, FeedbackCopyState.WRITE_STARTED, null, null);
        copy(id, check, 2, FeedbackCopyState.POSTED, null, null);
        copy(id, check, 3, FeedbackCopyState.FAILED, null, null);
        copy(id, check, 4, FeedbackCopyState.FAILED, null, FeedbackCopyReadback.UNKNOWN);
        copy(id, check, 5, FeedbackCopyState.RETRACTED, null, null);
        copy(id, check, 6, FeedbackCopyState.RETRACTED, null, FeedbackCopyReadback.TRANSIENT);
        copy(id, check, 7, FeedbackCopyState.FAILED, null, FeedbackCopyReadback.ABSENT);

        var shown = onWork(read(Set.of(check), check)).copies();

        assertThat(shown)
                .extracting(Copy::state)
                .containsExactly(
                        CopyState.WAITING,
                        CopyState.UNKNOWN,
                        CopyState.POSTED,
                        CopyState.NOT_POSTED,
                        CopyState.UNKNOWN,
                        CopyState.REMOVED,
                        CopyState.UNKNOWN,
                        CopyState.UNKNOWN);
        assertThat(shown).filteredOn(copy -> copy.url() != null).hasSize(1);
    }

    @Test
    void shouldKeepAWithdrawnCommentPostedUntilItsRemovalIsConfirmed() {
        var scenario = data.scenario();
        var check = data.operationalCheck(scenario, CheckOutcome.NOT_MET, AT);
        var id = feedback(check, FeedbackDestination.ON_WORK, "Words");
        copy(id, check, 0, FeedbackCopyState.POSTED, null, null);

        withdraw(id, check);

        assertThat(onWork(read(Set.of(check), check)).copies())
                .containsExactly(new Copy(Kind.FILE_NOTE, CopyState.POSTED, AT, URL));

        PostgreSQLTestContainer.ownerJdbc().update("UPDATE comment_placement SET seen='GONE' WHERE owner_id=?", id);
        assertThat(onWork(read(Set.of(check), check)).copies())
                .containsExactly(new Copy(Kind.FILE_NOTE, CopyState.REMOVED, AT, null));

        JdbcClient.create(PostgreSQLTestContainer.ownerJdbc())
                .sql("UPDATE comment_placement SET state='RETRACTED' WHERE owner_id=:id")
                .param("id", id)
                .update();

        assertThat(onWork(read(Set.of(check), check)).copies())
                .containsExactly(new Copy(Kind.FILE_NOTE, CopyState.REMOVED, AT, null));
    }

    @Test
    void shouldNameOnlyTheResultsAskedForOnAPracticePage() {
        var scenario = data.scenario();
        var asked = data.operationalCheck(scenario, CheckOutcome.NOT_MET, AT);
        var other = data.operationalCheck(data.onOtherWork(scenario), CheckOutcome.NOT_MET, AT.plusSeconds(1));
        var id = feedback(asked, FeedbackDestination.PRACTICE_PAGE, "Private words");
        basis(id, other, 1);

        assertThat(read(Set.of(asked, other), asked)).containsExactly(new OnPracticePage(id, List.of(asked.getId())));
    }

    @Autowired
    private FeedbackQuotes quotes;

    private List<Piece> read(Set<ReviewCheck> permitted, ReviewCheck... asked) {
        var policy = mock(CheckVisibilityPolicy.class);
        when(policy.permitsHistory(
                        eq(asked[0].getWorkspaceId()),
                        anyCollection(),
                        eq(SourceUsePurpose.PRACTICE_FEEDBACK_DELIVERY)))
                .thenReturn(permitted.stream().map(ReviewCheck::getId).collect(Collectors.toSet()));
        return new FeedbackOfChecksAdapter(
                        feedback, new FeedbackBasisRead(basisRows, checks, policy, views), copies, decisions, quotes)
                .forStaff(
                        asked[0].getWorkspaceId(),
                        Arrays.stream(asked).map(ReviewCheck::getId).toList(),
                        QuoteAccess.CLOSED);
    }

    private static OnWork onWork(List<Piece> pieces) {
        assertThat(pieces).hasSize(1);
        return (OnWork) pieces.getFirst();
    }

    private UUID feedback(ReviewCheck check, FeedbackDestination destination, String body) {
        var id = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO feedback(id,workspace_id,review_id,item_id,item_kind,person_account_id,destination,state,body,created_at,delivered_at)
            VALUES(:id,:ws,:review,:item,(SELECT kind FROM item WHERE id=:item AND workspace_id=:ws),:developer,:destination,'DELIVERED',:body,:at,:at)
            """)
                .param("id", id)
                .param("ws", check.getWorkspaceId())
                .param("review", check.getReviewId())
                .param("item", check.getItemId())
                .param("developer", check.getAboutAccountId())
                .param("destination", destination.name())
                .param("body", body)
                .param("at", Timestamp.from(AT))
                .update();
        basis(id, check, 0);
        return id;
    }

    private void basis(UUID feedbackId, ReviewCheck check, int ordinal) {
        jdbc.sql("""
            INSERT INTO text_source(id,workspace_id,feedback_id,check_id,person_account_id,ordinal)
            VALUES(:id,:ws,:feedback,:check,:developer,:ordinal)
            """)
                .param("id", UUID.randomUUID())
                .param("ws", check.getWorkspaceId())
                .param("feedback", feedbackId)
                .param("check", check.getId())
                .param("developer", check.getAboutAccountId())
                .param("ordinal", ordinal)
                .update();
    }

    private void copy(
            UUID feedbackId,
            ReviewCheck check,
            int position,
            FeedbackCopyState state,
            @Nullable FeedbackStopReason reason,
            @Nullable FeedbackCopyReadback readback) {
        boolean posted = state == FeedbackCopyState.POSTED || state == FeedbackCopyState.RETRACTED;
        boolean started = posted || state == FeedbackCopyState.WRITE_STARTED || readback != null;
        JdbcClient.create(PostgreSQLTestContainer.ownerJdbc())
                .sql("""
                WITH sample (id,workspace_id,feedback_id,kind,position,path,body,state,stop_reason,readback,external_ref,external_url,created_at,write_started_at,posted_at) AS (
                 VALUES (CAST(:id AS uuid),:ws,CAST(:feedback AS uuid),'FILE_NOTE',CAST(:position AS integer),'src/Example.java','Copy text',:state,:reason,:readback,:ref,:url,CAST(:at AS timestamptz),CAST(:started AS timestamptz),CAST(:posted AS timestamptz))
                ), stored AS (
                 INSERT INTO feedback_copy (id,workspace_id,feedback_id,kind,position,path,body,created_at,stop_reason)
                 SELECT id,workspace_id,feedback_id,kind,position,path,body,created_at,CASE WHEN state='WITHHELD' OR stop_reason NOT IN ('DELIVERY_UNCONFIRMED','WRITTEN_BY_ANOTHER_ACCOUNT') THEN stop_reason END FROM sample RETURNING id
                )
                INSERT INTO comment_placement (copy_id,workspace_id,owner_id,wanted,seen,state,stop_reason,readback,external_ref,external_url,write_started_at,posted_at)
                SELECT id,workspace_id,feedback_id,'PRESENT',CASE state WHEN 'POSTED' THEN 'PRESENT' WHEN 'RETRACTED' THEN 'GONE' WHEN 'WRITE_STARTED' THEN 'UNKNOWN' ELSE 'NOTHING' END,
                       state,CASE WHEN state<>'WITHHELD' AND stop_reason IN ('DELIVERY_UNCONFIRMED','WRITTEN_BY_ANOTHER_ACCOUNT') THEN stop_reason END,readback,external_ref,external_url,write_started_at,posted_at FROM sample JOIN stored USING(id)
                """)
                .param("id", UUID.randomUUID())
                .param("ws", check.getWorkspaceId())
                .param("feedback", feedbackId)
                .param("position", position)
                .param("state", state.name())
                .param("reason", reason == null ? null : reason.name())
                .param("readback", readback == null ? null : readback.name())
                .param("ref", posted ? "comment-" + position : null)
                .param("url", posted ? URL : null)
                .param("at", Timestamp.from(AT))
                .param("started", started ? Timestamp.from(AT) : null)
                .param("posted", posted ? Timestamp.from(AT) : null)
                .update();
    }

    private void respond(UUID feedbackId, ReviewCheck check, String resolution) {
        jdbc.sql("""
            INSERT INTO feedback_response(id,workspace_id,feedback_id,resolution,comment,created_at)
            VALUES(:id,:ws,:feedback,:resolution,'Private answer',:at)
            """)
                .param("id", UUID.randomUUID())
                .param("ws", check.getWorkspaceId())
                .param("feedback", feedbackId)
                .param("resolution", resolution)
                .param("at", Timestamp.from(AT))
                .update();
    }

    private void withdraw(UUID feedbackId, ReviewCheck check) {
        jdbc.sql("""
            INSERT INTO feedback_decision(id,workspace_id,feedback_id,action,actor_account_id,note,decided_at)
            VALUES(:id,:ws,:feedback,'WITHDRAW',:actor,'Private note',:at)
            """)
                .param("id", UUID.randomUUID())
                .param("ws", check.getWorkspaceId())
                .param("feedback", feedbackId)
                .param("actor", check.getAboutAccountId())
                .param("at", Timestamp.from(AT))
                .update();
    }
}
