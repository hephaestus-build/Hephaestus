package de.tum.cit.aet.hephaestus.mentor.feedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyState;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackIds;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.review.CopyAssignment;
import de.tum.cit.aet.hephaestus.reviews.review.CopyAssignments;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewIntegrationData;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import de.tum.cit.aet.hephaestus.reviews.spi.ResultOutcome;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.web.server.ResponseStatusException;

class FeedbackCopyCleanupCustodyIntegrationTest extends AbstractFeedbackIntegrationTest {
    private static final UUID FIRST = new UUID(0, 0);

    @Autowired
    FeedbackCopyCleanupCustody custody;

    @Autowired
    ReviewIntegrationData data;

    @Autowired
    FeedbackCopiedIdentities copiedIdentities;

    @Autowired
    CopyAssignments assignments;

    @Test
    void shouldUseOwnThenCitedReceiptsAndOnlyLocalResultsWhenRetentionDeletesTheOwnJob() {
        var scenario = data.scenario();
        var own = data.result(scenario, ResultOutcome.MET, AT);
        var cited = data.result(data.onOtherWork(scenario), ResultOutcome.MET, AT);
        var other = data.result(data.onOtherWork(scenario), ResultOutcome.MET, AT);
        var foreign = data.result(data.scenario(), ResultOutcome.MET, AT);
        var ownJob = receipt(own, "own");
        receipt(cited, "cited");
        receipt(foreign, "foreign");
        copiedByResult(other, "local");
        copiedByResult(foreign, "foreign");
        long ws = own.getWorkspaceId();
        var ids = List.of(cited.getId(), foreign.getId(), own.getId(), cited.getId());

        assertThat(assignments.own(ws, foreign.getReviewId())).isEmpty();
        assertThat(assignments.cited(ws, List.of(foreign.getId()))).isEmpty();
        var vouched = copiedIdentities.of(ws, own.getReviewId(), null, ids);
        assertThat(vouched.complete()).isFalse();
        assertThat(vouched.people()).containsExactly(person("own"), person("cited"));

        jdbc.update("DELETE FROM review_job WHERE workspace_id=? AND id=?", ws, ownJob);
        assertThat(assignments.own(ws, own.getReviewId())).containsExactly(new CopyAssignment(null, own.getId()));
        var fallback = copiedIdentities.of(ws, own.getReviewId(), null, ids);
        assertThat(fallback.complete()).isFalse();
        assertThat(fallback.people()).containsExactly(person("cited"), person("local"));

        var nobody = copiedIdentities.of(ws, own.getReviewId(), List.of(), ids);
        assertThat(nobody.complete()).isTrue();
        assertThat(nobody.people()).isEmpty();
    }

    private static PersonCopyIdentity person(String subject) {
        return new PersonCopyIdentity("GITHUB", "https://github.com", subject, null);
    }

    private UUID receipt(Result result, String subject) {
        var job = data.job(result);
        jdbc.update(
                "UPDATE review_item SET job_id=? WHERE workspace_id=? AND (workspace_id,review_id,practice_id,item_id)=(SELECT workspace_id,review_id,practice_id,item_id FROM result WHERE id=?)",
                job,
                result.getWorkspaceId(),
                result.getId());
        jdbc.update(
                "INSERT INTO person_evidence_copy(id,workspace_id,job_id,state,payload)"
                        + " VALUES (?,?,?,'READY',CAST(? AS jsonb))",
                UUID.randomUUID(),
                result.getWorkspaceId(),
                job,
                mapper.writeValueAsString(Map.of("dependencies", "COMPLETE", "identities", List.of(person(subject)))));
        return job;
    }

    private void copiedByResult(Result result, String subject) {
        var identity = person(subject);
        jdbc.update(
                """
                INSERT INTO review_item_copied_identity
                    (workspace_id,review_id,practice_id,item_id,provider_type,provider_origin,subject)
                VALUES (?,?,?,?,?,?,?)
                """,
                result.getWorkspaceId(),
                result.getReviewId(),
                result.getPracticeId(),
                result.getItemId(),
                identity.providerType(),
                identity.providerOrigin(),
                identity.subject());
    }

    @Test
    void shouldRetainUnknownCopyCustodyUntilAReceiptOrProvedAbsenceExists() {
        var parent = piece(FeedbackDestination.ON_WORK, FeedbackState.UNCONFIRMED, null);
        var copy = summary(parent, FeedbackCopyState.WRITE_STARTED);
        assertThatThrownBy(() -> custody.requireAcknowledged(workspace.getId(), List.of(parent.getId())))
                .isInstanceOf(ResponseStatusException.class)
                .as("the refusal names the copy, its feedback, review and workspace, and the delivery check")
                .hasMessageContaining("Feedback copy " + copy.getId())
                .hasMessageContaining("of feedback " + parent.getId())
                .hasMessageContaining("in review " + parent.getReviewId())
                .hasMessageContaining("(workspace " + workspace.getId() + ")")
                .hasMessageContaining("select Check delivery");
        assertThat(feedback.expiredIds(workspace.getId(), AT, FIRST, 100))
                .as("retention reads the same rule")
                .doesNotContain(parent.getId());
        assertThat(copies.findById(copy.getId())).isPresent();
        copies.recordAbsent(workspace.getId(), parent.getId(), copy.getId(), "Exact provider readback");
        assertThatCode(() -> custody.requireAcknowledged(workspace.getId(), List.of(parent.getId())))
                .doesNotThrowAnyException();
        assertThat(feedback.expiredIds(workspace.getId(), AT, FIRST, 100)).contains(parent.getId());
    }

    @Test
    void shouldEraseACopyThatTheProviderNeverTookAndTheGateThenWithheld() {
        var parent = piece(FeedbackDestination.ON_WORK, FeedbackState.UNCONFIRMED, null);
        var copy = summary(parent, FeedbackCopyState.WRITE_STARTED);
        copies.withholdNotWritten(
                workspace.getId(), parent.getId(), copy.getId(), FeedbackStopReason.REVIEWED_VERSION_CHANGED.name());

        assertThatCode(() -> custody.requireAcknowledged(workspace.getId(), List.of(parent.getId())))
                .doesNotThrowAnyException();
        assertThat(feedback.expiredIds(workspace.getId(), AT, FIRST, 100)).contains(parent.getId());
    }

    /** Only a conversation copy that a receipt settled passes with an error; a provider write still needs custody. */
    @Test
    void shouldRetainAnUnknownProviderWriteAlsoWhenItRecordedAnError() {
        var parent = piece(FeedbackDestination.ON_WORK, FeedbackState.UNCONFIRMED, null);
        var id = FeedbackIds.copy(parent.getId(), FeedbackCopyKind.SUMMARY, 0);
        copies.saveAndFlush(FeedbackCopy.builder()
                .id(id)
                .workspaceId(workspace.getId())
                .feedbackId(parent.getId())
                .kind(FeedbackCopyKind.SUMMARY)
                .position(0)
                .state(FeedbackCopyState.WRITE_STARTED)
                .writeKey(id.toString())
                .writeMarker(FeedbackTestMarkers.copyMarker(id))
                .writeStartedAt(AT)
                .lastError("The provider did not answer")
                .createdAt(AT)
                .build());

        assertThatThrownBy(() -> custody.requireAcknowledged(workspace.getId(), List.of(parent.getId())))
                .isInstanceOf(ResponseStatusException.class);
        assertThat(feedback.expiredIds(workspace.getId(), AT, FIRST, 100)).doesNotContain(parent.getId());
    }
}
