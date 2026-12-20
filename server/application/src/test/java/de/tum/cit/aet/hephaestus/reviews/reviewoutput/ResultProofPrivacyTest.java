package de.tum.cit.aet.hephaestus.reviews.reviewoutput;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.delivery.review.dto.DeliveredWorkFeedbackCopyDTO;
import de.tum.cit.aet.hephaestus.delivery.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.reviews.model.Result;
import de.tum.cit.aet.hephaestus.reviews.result.ProblemRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultCommunicationRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultFeedback;
import de.tum.cit.aet.hephaestus.reviews.result.ResultMarkRepository;
import de.tum.cit.aet.hephaestus.reviews.result.ResultPresentation;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.reviews.spi.HostCoverage;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.swagger.v3.core.converter.ModelConverters;
import java.io.IOException;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.databind.json.JsonMapper;

class ResultProofPrivacyTest extends BaseUnitTest {
    private final JsonMapper json = new JsonMapper();
    private final ResultPresentation presentation = new ResultPresentation(
            mock(ResultMarkRepository.class),
            mock(ProblemRepository.class),
            mock(ProductReferenceQuery.class),
            mock(ResultCommunicationRepository.class),
            mock(ResultFeedback.class),
            json);

    @Test
    void theCoverageSchemaExcludesTheStoredSelection() {
        var schemas = new ModelConverters().readAll(HostCoverage.class);
        assertThat(schemas).doesNotContainKey("DiffReviewScope");
        assertThat(schemas.get("HostCoverage").getProperties())
                .containsKey("receipts")
                .doesNotContainKeys("scope", "scopeRequired");
    }

    @Test
    void resultDetailsKeepTheReceiptsButLeaveTheScopeInStorage() throws IOException {
        var stored = json.readTree(new ClassPathResource("practice-results/scoped-met.json").getContentAsByteArray())
                .path("coverage");
        var result = Result.builder().coverage(stored).build();
        var projected = json.valueToTree(presentation.coverage(result, true));

        assertThat(projected.has("scope")).isFalse();
        assertThat(projected.has("scopeRequired")).isFalse();
        assertThat(projected.path("receipts")).isEqualTo(stored.path("receipts"));
        assertThat(stored.has("scope")).isTrue();
        assertThat(presentation.coverage(result, false)).isNull();
    }

    @Test
    void inaccessibleProofHasAnExplicitNullWireValue() {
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
