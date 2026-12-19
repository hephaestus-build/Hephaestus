package de.tum.cit.aet.hephaestus.reviews.practices.reviewoutput;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.delivery.practices.review.dto.DeliveredWorkFeedbackCopyDTO;
import de.tum.cit.aet.hephaestus.delivery.practices.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.mentor.practices.feedback.FeedbackVisibilityService;
import de.tum.cit.aet.hephaestus.reviews.practices.model.Result;
import de.tum.cit.aet.hephaestus.reviews.practices.result.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.practices.result.ResultCommunicationRepository;
import de.tum.cit.aet.hephaestus.reviews.practices.result.ResultMarkRepository;
import de.tum.cit.aet.hephaestus.reviews.practices.result.ResultPresentation;
import de.tum.cit.aet.hephaestus.reviews.practices.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ResultProofPrivacyTest extends BaseUnitTest {
    @Test
    void inaccessibleProofHasAnExplicitNullWireValue() {
        var presentation = new ResultPresentation(
                mock(ResultMarkRepository.class),
                mock(ProblemRepository.class),
                mock(ProductReferenceQuery.class),
                mock(ResultCommunicationRepository.class),
                mock(FeedbackVisibilityService.class),
                new JsonMapper());
        var result =
                Result.builder().evidence(new JsonMapper().createObjectNode()).build();
        assertThat(presentation.evidence(result, false)).isNull();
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
