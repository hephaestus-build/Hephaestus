package de.tum.cit.aet.hephaestus.ai.usage.productfeedback;

import de.tum.cit.aet.hephaestus.ai.models.LlmModelUnavailableException;
import de.tum.cit.aet.hephaestus.ai.providers.runtime.TextCallbacks;
import de.tum.cit.aet.hephaestus.ai.usage.productfeedback.drafting.ProductFeedbackDraftCalls;
import de.tum.cit.aet.hephaestus.ai.usage.productfeedback.drafting.ProductFeedbackDrafts;
import de.tum.cit.aet.hephaestus.ai.usage.productfeedback.drafting.ProductFeedbackDrafts.Subject;
import de.tum.cit.aet.hephaestus.ai.usage.runtime.RuntimePayments;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Duration;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

/**
 * The draft of a report as one text run: one model call without tools and without workspace data. The report keeps the
 * state. The run holds the prompt and the answer, and each end erases them.
 */
@Component
@ConditionalOnServerRole
@ConditionalOnProperty("hephaestus.runtime.url")
@RequiredArgsConstructor
public class ReportDraftRuns implements ProductFeedbackDrafts.Queue, TextCallbacks {
    /** An answer that arrives after the deadline can still be measured for this long. */
    private static final Duration LATE_ANSWER = Duration.ofMinutes(1);

    private final ProductFeedbackDrafts drafts;
    private final ProductFeedbackDraftCalls calls;
    private final RuntimePayments payments;
    private final RuntimeClient runtime;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate transactions;

    /** A stored event. It carries no text of the report. */
    public record Start(Subject subject) {}

    /** A stored event. The report can be gone when it arrives. */
    public record Erase(Subject subject) {}

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueue(Subject subject) {
        events.publishEvent(new Start(subject));
    }

    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public void erase(Subject subject) {
        events.publishEvent(new Erase(subject));
    }

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void start(Start start) {
        var subject = start.subject();
        var draft = held(subject, () -> waiting(subject));
        if (draft.isEmpty()) return;
        var call = draft.orElseThrow();
        var reply = runtime.startText(subject.key(), call.system(), call.user(), call.deadline());
        // The run exists already, or an erase came first.
        if (!Set.of("conflict", "gone").contains(reply.path("reason").asString(""))) confirm(reply);
    }

    @ApplicationModuleListener(propagation = Propagation.NOT_SUPPORTED)
    public void erase(Erase erase) {
        var reply = runtime.eraseText(erase.subject().key());
        confirm(reply);
        if (!reply.path("value").path("state").asString("").equals("absent"))
            throw new IllegalStateException("The runtime has not confirmed the erase of a report draft.");
    }

    private static void confirm(JsonNode reply) {
        if (!reply.path("ok").isBoolean() || !reply.path("ok").booleanValue())
            throw new IllegalStateException("The runtime refused a request for a report draft.");
    }

    /** Ends a draft that the runtime did not end in time, for example because the runtime was away. */
    @OrganizationJob
    @Scheduled(fixedDelayString = "PT30S", initialDelayString = "PT30S")
    @SchedulerLock(name = "report-draft-expiry", lockAtMostFor = "PT2M", lockAtLeastFor = "PT5S")
    @WorkspaceAgnostic("A report draft has no workspace")
    public void expire() {
        for (var subject : drafts.expired()) transactions.executeWithoutResult(_ -> end(subject, null, "deadline"));
    }

    @Override
    @OrganizationJob(OrganizationJob.Scope.CURRENT)
    public JsonNode reserve(Call call, String role, int maxInput) {
        var subject = Subject.fromKey(call.run());
        try {
            return held(
                            subject,
                            () -> waiting(subject).flatMap(draft -> {
                                var granted = payments.reserveForInstance(
                                        attempt(subject, call),
                                        draft.llmModelId(),
                                        new RuntimePayments.Draft(
                                                role,
                                                maxInput,
                                                draft.maxOutputTokens(),
                                                draft.deadline().plus(LATE_ANSWER)),
                                        () -> admitted(subject, draft.llmModelId()));
                                granted.ifPresent(reply -> {
                                    drafts.claimed(subject);
                                    if (reply.path("state").asString().equals("waiting")) drafts.deferred(subject);
                                });
                                return granted;
                            }))
                    .orElseThrow(ReportDraftRuns::denied);
        } catch (LlmModelUnavailableException unavailable) {
            throw new IllegalArgumentException("unbound", unavailable);
        }
    }

    @Override
    @OrganizationJob(OrganizationJob.Scope.CURRENT)
    public JsonNode dispatch(Call call, String lease) {
        var subject = Subject.fromKey(call.run());
        return held(
                        subject,
                        () -> waiting(subject)
                                .map(draft -> payments.dispatchForInstance(
                                        attempt(subject, call), draft.llmModelId(), lease)))
                .orElseThrow(ReportDraftRuns::denied);
    }

    @Override
    @OrganizationJob(OrganizationJob.Scope.CURRENT)
    public JsonNode settle(Call call, JsonNode body, String digest) {
        var subject = Subject.fromKey(call.run());
        return held(
                subject,
                () -> payments.settle(
                        attempt(subject, call),
                        body,
                        digest,
                        usage -> calls.count(
                                subject.feedbackId(),
                                usage.inputTokens() + usage.cacheReadTokens() + usage.cacheWriteTokens(),
                                usage.outputTokens())));
    }

    @Override
    @OrganizationJob(OrganizationJob.Scope.CURRENT)
    public void ended(String run, @Nullable String answer, @Nullable String reason) {
        var subject = Subject.fromKey(run);
        String outcome = switch (reason) {
            case null -> "completed";
            case "BUDGET_REACHED" -> "budget_blocked";
            case "MODEL_UNBOUND", "UNCERTAIN" -> "model_unavailable";
            case "TIME_LIMIT" -> "deadline";
            default -> "model_failed";
        };
        transactions.executeWithoutResult(_ -> end(subject, answer, outcome));
    }

    /** The draft while its report waits for it. A report that no model may read stops its wait here. */
    private Optional<ProductFeedbackDraftCalls.DraftCall> waiting(Subject subject) {
        var draft = calls.waiting(subject.feedbackId(), subject.generation());
        if (draft.isEmpty()) end(subject, null, "invalid_context");
        return draft;
    }

    private boolean admitted(Subject subject, long modelId) {
        var admission = calls.admitCall(subject.feedbackId(), subject.generation(), modelId);
        if (admission == ProductFeedbackDraftCalls.Admission.QUOTA_EXHAUSTED) end(subject, null, "quota_exhausted");
        return admission == ProductFeedbackDraftCalls.Admission.ADMITTED;
    }

    /** Changes nothing on a report that no longer waits for this generation, but still erases the run. */
    private void end(Subject subject, @Nullable String answer, String reason) {
        drafts.ended(subject, answer, reason);
        events.publishEvent(new Erase(subject));
    }

    /** The report comes first in the lock order, as in its erasure. */
    private <T> T held(Subject subject, Supplier<T> work) {
        return Objects.requireNonNull(transactions.execute(_ -> {
            drafts.lock(subject);
            return work.get();
        }));
    }

    private static RuntimePayments.Attempt attempt(Subject subject, Call call) {
        return new RuntimePayments.Attempt(
                null, null, subject.feedbackId(), call.call(), call.attempt(), call.inputDigest());
    }

    private static IllegalArgumentException denied() {
        return new IllegalArgumentException("denied");
    }
}
