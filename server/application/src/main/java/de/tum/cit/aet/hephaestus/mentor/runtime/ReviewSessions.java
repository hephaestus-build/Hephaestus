package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.mentor.spi.FeedbackDraft;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageCompositions;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewModelCalls;
import de.tum.cit.aet.hephaestus.mentor.spi.SealedReviewRef;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions;
import de.tum.cit.aet.hephaestus.mentor.spi.WorkPlaceCompositions.CheckRefusal;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnAgentRuntime;
import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackState;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/**
 * The sessions of a sealed review's mentor attempt for {@link MentorReviewRunner}: the model calls of one session and the
 * check of each answer, and the person's practice page. Each session comes to a {@link Step} or to a {@link Refused}
 * call. What that means for the attempt, and what the commit keeps, the runner decides.
 */
@Component
@ConditionalOnAgentRuntime
@RequiredArgsConstructor
class ReviewSessions {
    /** How often one session asks again after an answer that the check refused or gave advice on. */
    static final int CORRECTIONS = 2;

    private final ReviewModelCalls calls;
    private final PracticePageCompositions pages;

    /**
     * The person's practice-page session, or null when the page has nothing to decide. The caller builds it only after
     * the work place's call, and it reads nothing of that call: the shared wording never depends on the person's private
     * feedback (ADR 0160, amendment of 2026-12-14, item 6).
     *
     * @param call the model call of the page's prompt
     */
    @Nullable
    Asked page(SealedReviewRef review, long account, Function<ReviewModelCalls.Prompt, ReviewModelCalls.Call> call) {
        PracticePageCompositions.@Nullable Session session =
                pages.prompt(review, account).orElse(null);
        return switch (session) {
            case null -> null;
            case PracticePageCompositions.Session.Quiet(List<FeedbackDraft> drafts) ->
                new Step(ReviewOutcome.NOTHING_TO_SAY, drafts, null);
            case PracticePageCompositions.Session.Open(PracticePageCompositions.Prompt prompt) ->
                ask(
                        call.apply(prompt),
                        arguments -> pages.call(review, account, prompt, prompt.toolName(), arguments),
                        drafts -> drafts.stream().allMatch(draft -> draft.state() == FeedbackState.WITHHELD));
        };
    }

    /**
     * The model call of a session, then the check of its answer. An answer that the check refused for what it says, or
     * one without the tool call, is asked for again with the reasons, at most {@link #CORRECTIONS} times. An answer that
     * the check accepted with advice is asked for once more. It stands if the next one is no better, but not when the
     * public history changed meanwhile. When the gateway refuses a call for a correction, the {@link Refused} call keeps
     * what the answer before it came to.
     *
     * @param quiet whether the checked drafts say nothing
     */
    Asked ask(
            ReviewModelCalls.Call first,
            Function<String, WorkPlaceCompositions.Check> check,
            Predicate<List<FeedbackDraft>> quiet) {
        var call = first;
        var answer = calls.ask(call);
        @Nullable Step cut = null;
        if (answer instanceof ReviewModelCalls.Answer.Cut) {
            // A reasoning model that spent the output limit on its reasoning would spend it again on the same
            // prompt, so the second call is lean. The limit itself never grows.
            call = call.asLean();
            cut = Step.of(ReviewOutcome.OUTPUT_LIMIT);
            answer = calls.ask(call);
        }
        var checked = checked(answer, check);
        var asked = asked(call, answer, checked, cut, quiet);
        for (int left = CORRECTIONS; left > 0; left--) {
            boolean accepted = checked instanceof WorkPlaceCompositions.Check.Checked;
            var correction = correction(first.prompt(), answer, checked, accepted || left == 1);
            if (correction == null || !(asked instanceof Step stands)) break;
            call = call.asking(correction);
            answer = calls.ask(call);
            checked = checked(answer, check);
            asked = asked(call, answer, checked, stands, quiet);
            if (accepted)
                return checked instanceof WorkPlaceCompositions.Check.Checked || outdated(checked) ? asked : stands;
        }
        return asked;
    }

    /** Whether another review commented on the work since the prompt was read, so no answer to that prompt can be sent. */
    private static boolean outdated(WorkPlaceCompositions.@Nullable Check checked) {
        return checked instanceof WorkPlaceCompositions.Check.Refused refused
                && refused.reason() == WorkPlaceCompositions.CheckRefusal.PUBLIC_HISTORY_CHANGED;
    }

    private static Asked asked(
            ReviewModelCalls.Call call,
            ReviewModelCalls.Answer answer,
            WorkPlaceCompositions.@Nullable Check checked,
            @Nullable Step earlier,
            Predicate<List<FeedbackDraft>> quiet) {
        return switch (answer) {
            case ReviewModelCalls.Answer.Refused refused -> new Refused(call, refused, earlier);
            case ReviewModelCalls.Answer.NoCall _ -> Step.of(ReviewOutcome.ANSWER_INVALID);
            case ReviewModelCalls.Answer.Cut _ -> Step.of(ReviewOutcome.OUTPUT_LIMIT);
            case ReviewModelCalls.Answer.Called(String _, String model) ->
                switch (Objects.requireNonNull(checked)) {
                    case WorkPlaceCompositions.Check.Refused refused ->
                        new Step(ReviewOutcome.CHECK_REFUSED, List.of(), refused.reason());
                    case WorkPlaceCompositions.Check.Checked(String _, List<FeedbackDraft> drafts, List<String> _) ->
                        new Step(
                                quiet.test(drafts) ? ReviewOutcome.NOTHING_TO_SAY : ReviewOutcome.SUBMITTED,
                                drafts.stream()
                                        .map(draft -> composedBy(draft, model))
                                        .toList(),
                                null);
                };
        };
    }

    private static WorkPlaceCompositions.@Nullable Check checked(
            ReviewModelCalls.Answer answer, Function<String, WorkPlaceCompositions.Check> check) {
        return answer instanceof ReviewModelCalls.Answer.Called(String arguments, String _)
                ? check.apply(arguments)
                : null;
    }

    /** What to ask after an answer; null when it stands, or when no other answer could pass. */
    private static @Nullable CorrectionPrompt correction(
            ReviewModelCalls.Prompt prompt,
            ReviewModelCalls.Answer answer,
            WorkPlaceCompositions.@Nullable Check checked,
            boolean last) {
        return switch (answer) {
            case ReviewModelCalls.Answer.NoCall _ -> new CorrectionPrompt(prompt, null, List.of(), false, last);
            case ReviewModelCalls.Answer.Called(String arguments, String _)
            when checked instanceof WorkPlaceCompositions.Check.Refused refused && refused.correctable() ->
                new CorrectionPrompt(prompt, arguments, refused.errors(), false, last);
            case ReviewModelCalls.Answer.Called(String arguments, String _)
            when checked instanceof WorkPlaceCompositions.Check.Checked accepted
                    && !accepted.advice().isEmpty() ->
                new CorrectionPrompt(prompt, arguments, accepted.advice(), true, last);
            default -> null;
        };
    }

    /** The draft builder names the sealed job's model; the words are the mentor's model's. */
    private static FeedbackDraft composedBy(FeedbackDraft draft, String model) {
        return new FeedbackDraft(
                draft.id(),
                draft.workspaceId(),
                draft.reviewId(),
                draft.itemId(),
                draft.developerId(),
                draft.destination(),
                draft.state(),
                draft.stopReason(),
                draft.body(),
                draft.basis(),
                draft.copies(),
                draft.checks(),
                draft.composition(),
                draft.page(),
                model,
                draft.copiedPeople(),
                draft.edit());
    }

    /** What one session of the review came to. */
    sealed interface Asked {}

    /**
     * A session's outcome code and the drafts that a commit submits for it.
     *
     * @param refusal the step that refused the answer, with {@code CHECK_REFUSED} only
     */
    record Step(
            ReviewOutcome outcome,
            List<FeedbackDraft> drafts,
            @Nullable CheckRefusal refusal) implements Asked {
        static Step of(ReviewOutcome outcome) {
            return new Step(outcome, List.of(), null);
        }
    }

    /**
     * The gateway refused a call of the session.
     *
     * @param earlier what the answer before the call came to; null when the call was the session's first
     */
    record Refused(
            ReviewModelCalls.Call call,
            ReviewModelCalls.Answer.Refused answer,
            @Nullable Step earlier) implements Asked {}
}
