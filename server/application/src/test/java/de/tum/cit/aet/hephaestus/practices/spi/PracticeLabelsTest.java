package de.tum.cit.aet.hephaestus.practices.spi;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.core.web.LabelDTO;
import de.tum.cit.aet.hephaestus.integration.core.api.ItemRefDTO;
import de.tum.cit.aet.hephaestus.integration.core.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.practices.result.dto.ProblemSummaryDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewRefDTO;
import de.tum.cit.aet.hephaestus.practices.review.dto.ReviewRequestOutcomeDTO;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

@Tag("unit")
class PracticeLabelsTest {

    private static Map<String, String> catalog(String language) {
        try (var input = new ClassPathResource("copy/mentoring." + language + ".json").getInputStream()) {
            return JsonMapper.shared().readValue(input, new TypeReference<Map<String, String>>() {});
        } catch (IOException error) {
            throw new UncheckedIOException(error);
        }
    }

    private static <E extends Enum<E>> Stream<LabelDTO> every(Class<E> type, Function<E, LabelDTO> label) {
        return Arrays.stream(type.getEnumConstants()).map(label);
    }

    @Test
    void shouldGiveEveryWordACatalogEntryInBothLanguagesWhenAnEnumGainsAValue() {
        var english = catalog("en");
        var german = catalog("de");

        var labels = Stream.of(
                        every(ResultOutcome.class, PracticeLabels::outcome),
                        every(Severity.class, PracticeLabels::severity),
                        every(Currentness.class, PracticeLabels::currentness),
                        every(UnverifiableReason.class, PracticeLabels::unverifiableReason),
                        every(ReviewStatus.class, PracticeLabels::reviewStatus),
                        every(ReviewOrigin.class, PracticeLabels::reviewOrigin),
                        every(FeedbackCopyKind.class, PracticeLabels::feedbackCopyKind),
                        every(ReviewRequestStatus.class, PracticeLabels::reviewRequestStatus),
                        every(ReviewRequestReason.class, PracticeLabels::reviewRequestReason),
                        Stream.of(PracticeLabels.requestNotAllowed()))
                .flatMap(Function.identity())
                .toList();

        assertThat(labels).isNotEmpty();
        for (var label : labels) {
            assertThat(english).containsEntry(label.code(), label.text());
            assertThat(german).containsKey(label.code());
            assertThat(label.text()).isNotBlank();
        }
    }

    @Test
    void shouldNameTheEnumValueInTheCodeWhenLabellingAnOutcome() {
        assertThat(PracticeLabels.outcome(ResultOutcome.NOT_MET).code()).isEqualTo("practice.outcome.not-met");
        assertThat(PracticeLabels.outcome(ResultOutcome.NOT_MET).text()).isEqualTo("Not met");
    }

    @Test
    void shouldLabelTheStatusAndTheRefusalReasonOfAReviewRequest() {
        var refused =
                new ReviewRequestOutcomeDTO(ReviewRequestStatus.REFUSED, null, ReviewRequestReason.COOLDOWN_ACTIVE);
        var submitted = new ReviewRequestOutcomeDTO(ReviewRequestStatus.SUBMITTED, UUID.randomUUID(), null);

        assertThat(refused.statusLabel().code()).isEqualTo("review-request.status.refused");
        assertThat(refused.reasonLabel()).isNotNull();
        assertThat(refused.reasonLabel().code()).isEqualTo("review-request.reason.cooldown-active");
        assertThat(refused.reasonLabel().text())
                .isEqualTo("The work was reviewed recently, so it waits before another review.");
        assertThat(submitted.statusLabel().code()).isEqualTo("review-request.status.submitted");
        assertThat(submitted.reasonLabel()).isNull();
    }

    @Test
    void shouldLabelAReviewByItsStatusAndOrigin() {
        var ref = new ReviewRefDTO(
                UUID.randomUUID(),
                ReviewKind.ITEM,
                new ItemRefDTO("1", "scm.pull_request", null, null, "#1", "Add login", null, "octo/app", null, null),
                null,
                ReviewOrigin.REQUEST,
                ReviewStatus.PARTIAL,
                Instant.now(),
                null);

        assertThat(ref.statusLabel().code()).isEqualTo("review.status.partial");
        assertThat(ref.originLabel().code()).isEqualTo("review.origin.request");
    }

    @Test
    void shouldLabelAProblemBySeverity() {
        var problems =
                List.of(new ProblemSummaryDTO(UUID.randomUUID(), Severity.CRITICAL, "The change drops the error."));

        assertThat(problems.getFirst().severityLabel().code()).isEqualTo("practice.severity.critical");
    }
}
