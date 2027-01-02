package de.tum.cit.aet.hephaestus.reviews.history.dto;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.actions.spi.FeedbackCopyKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.context.queries.ItemRefDTO;
import de.tum.cit.aet.hephaestus.platform.web.LabelDTO;
import de.tum.cit.aet.hephaestus.reviews.checks.dto.PracticeLabels;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.CheckOutcome;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.ReviewRequestStatus;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.Severity;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.UnverifiableReason;
import de.tum.cit.aet.hephaestus.reviews.findings.dto.ProblemSummaryDTO;
import de.tum.cit.aet.hephaestus.reviews.requests.dto.ReviewRequestOutcomeDTO;
import de.tum.cit.aet.hephaestus.reviews.review.spi.Currentness;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewKind;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewOrigin;
import de.tum.cit.aet.hephaestus.reviews.review.spi.ReviewStatus;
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
                        every(CheckOutcome.class, PracticeLabels::outcome),
                        every(Severity.class, PracticeLabels::severity),
                        every(Currentness.class, value -> PracticeLabels.currentness(value, null, null)),
                        every(
                                UnverifiableReason.class,
                                reason -> PracticeLabels.currentness(Currentness.UNVERIFIABLE, reason, null)),
                        every(UnverifiableReason.class, PracticeLabels::unverifiableReason),
                        every(ReviewStatus.class, PracticeLabels::reviewStatus),
                        every(ReviewOrigin.class, PracticeLabels::reviewOrigin),
                        every(FeedbackCopyKind.class, FeedbackCopyKind::label),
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
    void shouldSayCannotVerifyNowWithTheTimeOfTheWorkWhenTheWorkCannotBeRead() {
        var capturedAt = Instant.parse("2026-01-02T03:04:05Z");

        var label =
                PracticeLabels.currentness(Currentness.UNVERIFIABLE, UnverifiableReason.WORK_UNREADABLE, capturedAt);

        assertThat(label.code()).isEqualTo("practice.currentness.cannot-verify-now");
        assertThat(label.text()).isEqualTo("Cannot verify now");
        assertThat(label.params())
                .containsExactly(
                        Map.entry("capturedAt", new LabelDTO.LabelParamDTO("instant", null, capturedAt, null, null)));
    }

    @Test
    void shouldSayUnverifiedCheckWhenTheRecordIsMissing() {
        var label =
                PracticeLabels.currentness(Currentness.UNVERIFIABLE, UnverifiableReason.RECORD_MISSING, Instant.now());

        assertThat(label.code()).isEqualTo("practice.currentness.unverifiable");
        assertThat(label.text()).isEqualTo("Unverified check");
        assertThat(label.params()).isNull();
    }

    @Test
    void shouldNameAReviewStatusAsTheDeveloperSurfaceDoes() {
        assertThat(PracticeLabels.reviewStatus(ReviewStatus.QUEUED).text()).isEqualTo("Waiting");
        assertThat(PracticeLabels.reviewStatus(ReviewStatus.COMPLETE).text()).isEqualTo("Completed");
    }

    @Test
    void shouldNameTheEnumValueInTheCodeWhenLabellingAnOutcome() {
        assertThat(PracticeLabels.outcome(CheckOutcome.NOT_MET).code()).isEqualTo("practice.outcome.not-met");
        assertThat(PracticeLabels.outcome(CheckOutcome.NOT_MET).text()).isEqualTo("Not met");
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
                new ItemRefDTO("1", "github.pull_request", null, null, ProviderReference.UNAVAILABLE),
                null,
                ReviewOrigin.REQUEST,
                ReviewStatus.PARTIAL,
                Instant.now(),
                null,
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
