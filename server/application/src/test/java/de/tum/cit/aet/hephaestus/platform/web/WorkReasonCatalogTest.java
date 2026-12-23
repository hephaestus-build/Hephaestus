package de.tum.cit.aet.hephaestus.platform.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.agentruns.run.AgentRunStopReason;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.mentor.contact.ContactPolicy;
import de.tum.cit.aet.hephaestus.mentor.conversation.ConversationTurn;
import de.tum.cit.aet.hephaestus.mentor.feedback.thread.FeedbackThreadStopReason;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAttempt;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEvent;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorRequest;
import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackStopReason;
import de.tum.cit.aet.hephaestus.platform.metrics.WorkReason;
import de.tum.cit.aet.hephaestus.platform.metrics.WorkReason.Conclusion;
import de.tum.cit.aet.hephaestus.reviews.job.FeedbackProducerReason;
import de.tum.cit.aet.hephaestus.reviews.job.ReviewJobCancellationReason;
import de.tum.cit.aet.hephaestus.reviews.spi.CandidateRefusal;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewStopReason;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewWithholdings;
import de.tum.cit.aet.hephaestus.reviews.spi.ScriptStopReason;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class WorkReasonCatalogTest {
    @Test
    void shouldRegisterEveryWorkEnding() {
        var registered = EnumSet.noneOf(WorkReason.class);
        register(registered, ActionStopReason.values());
        register(registered, AgentRunStopReason.values());
        for (var reason : ConversationTurn.FailureReason.values()) registered.add(reason.workReason());
        register(registered, MentorRequest.EndReason.values());
        register(registered, MentorAttempt.EndReason.values());
        register(registered, MentorEvent.Reason.values());
        register(registered, ReviewJobCancellationReason.values());
        // These two values describe old rows only. HistoryOnlyValuesTest keeps them out of new work.
        var currentReviewReasons = EnumSet.complementOf(
                EnumSet.of(ReviewStopReason.LEGACY_FAILURE, ReviewStopReason.LEGACY_SCOPE_UNKNOWN));
        for (var reason : currentReviewReasons) registered.add(WorkReason.valueOf(reason.name()));
        register(registered, ScriptStopReason.values());
        register(registered, FeedbackStopReason.values());
        register(registered, CandidateRefusal.values());
        for (var reason : FeedbackThreadStopReason.values()) registered.add(reason.workReason());
        for (var code : ReviewWithholdings.DELIBERATE)
            registered.add(WorkReason.valueOf(code.toUpperCase(Locale.ROOT)));
        registered.add(WorkReason.COPY_AUTHORITY_UNAVAILABLE);

        // Only these producer decisions can withhold feedback for a team at the seal.
        register(
                registered,
                FeedbackProducerReason.TEAM_MENTORING_OFF,
                FeedbackProducerReason.NOT_REQUESTED,
                FeedbackProducerReason.NO_CURRENT_TEAM,
                FeedbackProducerReason.TEAM_AI_NOT_PERMITTED,
                FeedbackProducerReason.EVENT_MISMATCH);

        // An allowed route or a wait with a retry time does not end the work.
        var endings = EnumSet.complementOf(EnumSet.of(
                ContactPolicy.Reason.ELIGIBLE,
                ContactPolicy.Reason.SLACK_REPLY,
                ContactPolicy.Reason.BEFORE_SLOT,
                ContactPolicy.Reason.OUTSIDE_ACTIVE_HOURS,
                ContactPolicy.Reason.IDLE_ONLY,
                ContactPolicy.Reason.ANSWER_DELAY,
                ContactPolicy.Reason.QUIET_HOURS,
                ContactPolicy.Reason.NOTIFICATION_SPACING));
        for (var ending : endings) registered.add(WorkReason.valueOf(ending.name()));
        assertThat(registered).isEqualTo(EnumSet.allOf(WorkReason.class));
    }

    private static void register(Set<WorkReason> reasons, Enum<?>... endings) {
        for (var ending : endings) reasons.add(WorkReason.valueOf(ending.name()));
    }

    @Test
    void shouldKeepRefusalsFailuresAndUnknownEffectsDistinct() {
        assertThat(WorkReason.TEAM_AI_NOT_PERMITTED.conclusion()).isEqualTo(Conclusion.WITHHELD);
        assertThat(WorkReason.DUPLICATE.conclusion()).isEqualTo(Conclusion.WITHHELD);
        assertThat(WorkReason.DIVERTED.conclusion()).isEqualTo(Conclusion.WITHHELD);
        assertThat(WorkReason.PREPARATION_FAILED.conclusion()).isEqualTo(Conclusion.FAILED);
        assertThat(ConversationTurn.FailureReason.UNKNOWN.workReason().conclusion())
                .isEqualTo(Conclusion.FAILED);
        assertThat(ConversationTurn.FailureReason.CONTEXT_ERASED.workReason().conclusion())
                .isEqualTo(Conclusion.CANCELLED);
        assertThat(WorkReason.DELIVERY_UNCONFIRMED.conclusion()).isEqualTo(Conclusion.UNKNOWN);
        assertThat(WorkReason.PROVIDER_REFUSED.conclusion()).isEqualTo(Conclusion.FAILED);
        assertThat(FeedbackThreadStopReason.FAILED.workReason().conclusion()).isEqualTo(Conclusion.UNKNOWN);
        assertThat(FeedbackThreadStopReason.UNAVAILABLE.workReason().conclusion())
                .isEqualTo(Conclusion.WITHHELD);
        assertThat(WorkReason.REPLACED.conclusion()).isEqualTo(Conclusion.CANCELLED);
        assertThat(WorkReason.NOTHING_NEW.conclusion()).isEqualTo(Conclusion.NOTHING_TO_DO);
        assertThat(WorkReason.COMPLETED.conclusion()).isEqualTo(Conclusion.DONE);
    }

    @Test
    void shouldConcludeAnUnknownEffectForTheSameReasonsAsDelivery() {
        for (var reason : ActionStopReason.values())
            assertThat(reason.outcomeUnknown())
                    .as(reason.name())
                    .isEqualTo(WorkReason.valueOf(reason.name()).conclusion() == Conclusion.UNKNOWN);
    }

    @Test
    void shouldGiveEachReasonOneConclusionAndFixedTextInEveryReleaseLanguage() {
        for (var language : Set.of("en", "de")) verify(MentoringCopy.catalog(language));
    }

    @Test
    void shouldRejectMissingAndBlankTextEvenWhenEnglishHasAFallback() {
        var german = new HashMap<>(MentoringCopy.catalog("de"));
        String key = WorkReason.WRITE_UNCONFIRMED.label().code();
        german.remove(key);
        assertThatThrownBy(() -> verify(german))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining(key);
        german.put(key, " ");
        assertThatThrownBy(() -> verify(german))
                .isInstanceOf(AssertionError.class)
                .hasMessageContaining(key);
    }

    private static void verify(Map<String, String> catalog) {
        var expected = Arrays.stream(WorkReason.values())
                .map(reason -> {
                    assertThat(reason.conclusion()).isNotNull();
                    String key = reason.label().code();
                    assertThat(catalog.get(key)).as(key).isNotBlank();
                    return key;
                })
                .toList();
        assertThat(expected).doesNotHaveDuplicates();
        var actual = catalog.keySet().stream()
                .filter(key -> key.startsWith("work.reason."))
                .collect(Collectors.toSet());
        assertThat(actual).containsExactlyInAnyOrderElementsOf(expected);
    }
}
