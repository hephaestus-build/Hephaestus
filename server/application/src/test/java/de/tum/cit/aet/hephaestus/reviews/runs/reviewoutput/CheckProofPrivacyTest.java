package de.tum.cit.aet.hephaestus.reviews.runs.reviewoutput;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.context.commands.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.DeliveredWorkFeedbackCopyDTO;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckCommunicationRepository;
import de.tum.cit.aet.hephaestus.reviews.checks.CheckFeedback;
import de.tum.cit.aet.hephaestus.reviews.checks.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.checks.model.ReviewCheck;
import de.tum.cit.aet.hephaestus.reviews.disputes.CheckMarkRepository;
import de.tum.cit.aet.hephaestus.reviews.evidence.EvidenceRepository;
import de.tum.cit.aet.hephaestus.reviews.findings.CheckProofMapper;
import de.tum.cit.aet.hephaestus.reviews.findings.FindingRepository;
import de.tum.cit.aet.hephaestus.reviews.findings.ProblemRecords;
import de.tum.cit.aet.hephaestus.reviews.findings.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.runs.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.CheckPresentation;
import de.tum.cit.aet.hephaestus.reviews.runs.checks.NotReadLines;
import de.tum.cit.aet.hephaestus.reviews.workflows.spi.WorkflowFacts;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class CheckProofPrivacyTest extends BaseUnitTest {
    private final JsonMapper json = new JsonMapper();
    private final CheckPresentation presentation = new CheckPresentation(
            mock(CheckMarkRepository.class),
            mock(FindingRepository.class),
            mock(ProblemRepository.class),
            mock(ProblemRecords.class),
            mock(EvidenceRepository.class),
            mock(CheckProofMapper.class),
            mock(ProductReferenceQuery.class),
            mock(CheckCommunicationRepository.class),
            mock(OwnerScope.class),
            mock(CheckFeedback.class),
            mock(NotReadLines.class),
            json);

    @Test
    void readFactsRequireAccessToTheCheck() {
        assertThat(presentation.facts(ReviewCheck.builder().build(), true)).isNull();
        var facts = WorkflowFacts.empty();
        var check = ReviewCheck.builder().facts(json.valueToTree(facts)).build();
        assertThat(presentation.facts(check, true)).isEqualTo(facts);
        assertThat(presentation.facts(check, false)).isNull();
    }

    @Test
    void inaccessibleProofHasAnExplicitNullWireValue() {
        var check = ReviewCheck.builder()
                .workspaceId(1)
                .recordedSourceKinds(new String[] {"scm.pull-request.diff"})
                .build();
        assertThat(presentation.evidence(check, false, QuoteAccess.CLOSED)).isNull();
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
