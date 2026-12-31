package de.tum.cit.aet.hephaestus.reviews.reviewoutput;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.actions.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentoring.feedback.dto.DeliveredWorkFeedbackCopyDTO;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.problem.ProblemRecords;
import de.tum.cit.aet.hephaestus.reviews.problem.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.problem.SightingRepository;
import de.tum.cit.aet.hephaestus.reviews.result.EvidenceRepository;
import de.tum.cit.aet.hephaestus.reviews.result.NotReadLines;
import de.tum.cit.aet.hephaestus.reviews.result.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.result.ResultCommunicationRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultFeedback;
import de.tum.cit.aet.hephaestus.reviews.result.ResultMarkRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultPresentation;
import de.tum.cit.aet.hephaestus.reviews.result.ResultProofMapper;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.WorkflowFacts;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ResultProofPrivacyTest extends BaseUnitTest {
    private final JsonMapper json = new JsonMapper();
    private final ResultPresentation presentation = new ResultPresentation(
            mock(ResultMarkRepository.class),
            mock(SightingRepository.class),
            mock(ProblemRepository.class),
            mock(ProblemRecords.class),
            mock(EvidenceRepository.class),
            mock(ResultProofMapper.class),
            mock(ProductReferenceQuery.class),
            mock(ResultCommunicationRepository.class),
            mock(ResultFeedback.class),
            mock(NotReadLines.class),
            json);

    @Test
    void readFactsRequireAccessToTheResult() {
        assertThat(presentation.facts(Result.builder().build(), true)).isNull();
        var facts = WorkflowFacts.empty();
        var result = Result.builder().facts(json.valueToTree(facts)).build();
        assertThat(presentation.facts(result, true)).isEqualTo(facts);
        assertThat(presentation.facts(result, false)).isNull();
    }

    @Test
    void inaccessibleProofHasAnExplicitNullWireValue() {
        var result = Result.builder()
                .workspaceId(1)
                .recordedSourceKinds(new String[] {"scm.pull-request.diff"})
                .build();
        assertThat(presentation.evidence(result, false, QuoteAccess.CLOSED)).isNull();
    }

    @Test
    void missingFeedbackBodyIsNotRecoveredFromRuntimeOutput() {
        var copy = new DeliveredWorkFeedbackCopyDTO(
                UUID.randomUUID(), FeedbackCopyKind.SUMMARY, "copy-1", null, null, null, null, null, Instant.EPOCH);
        var tree = new JsonMapper().valueToTree(copy);
        assertThat(tree.has("body")).isFalse();
        assertThat(tree.path("externalRef").asString()).isEqualTo("copy-1");
    }
}
