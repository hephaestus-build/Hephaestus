package de.tum.cit.aet.hephaestus.integration.slack.conversation;

import com.slack.api.model.block.ActionsBlock;
import com.slack.api.model.block.LayoutBlock;
import com.slack.api.model.block.SectionBlock;
import com.slack.api.model.block.composition.MarkdownTextObject;
import com.slack.api.model.block.composition.PlainTextObject;
import com.slack.api.model.block.element.ButtonElement;
import de.tum.cit.aet.hephaestus.core.action.ActionAdapter;
import de.tum.cit.aet.hephaestus.core.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.core.action.ActionEnded;
import de.tum.cit.aet.hephaestus.core.action.ActionKind;
import de.tum.cit.aet.hephaestus.core.action.ActionResult;
import de.tum.cit.aet.hephaestus.core.action.ActionState;
import de.tum.cit.aet.hephaestus.core.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.core.action.ActionVariants;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.security.MissingCredentialKeyException;
import de.tum.cit.aet.hephaestus.integration.core.connection.ModelLinkHosts;
import de.tum.cit.aet.hephaestus.integration.slack.SlackHephaestusUiLinks;
import de.tum.cit.aet.hephaestus.integration.slack.domain.SlackTs;
import de.tum.cit.aet.hephaestus.integration.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.integration.slack.messaging.SlackSendException;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectIntent;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectKind;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectOutcome;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectRef;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorEffectProof;
import de.tum.cit.aet.hephaestus.mentor.spi.ObservationTarget;
import de.tum.cit.aet.hephaestus.mentor.spi.Proof;
import de.tum.cit.aet.hephaestus.mentor.spi.ProofRefusal;
import de.tum.cit.aet.hephaestus.mentor.spi.ProviderObservation;
import de.tum.cit.aet.hephaestus.mentor.spi.RenderProjection;
import de.tum.cit.aet.hephaestus.mentor.spi.RetractReason;
import de.tum.cit.aet.hephaestus.mentor.spi.Route;
import de.tum.cit.aet.hephaestus.workspace.spi.WorkspaceSummaryQuery;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * Posts a mentor effect on its pinned Slack DM route, or deletes the post of an earlier one for a retraction, after the
 * runtime's proof before the provider work and again at the write fence. The copy of each fixed line lives here, keyed by the effect's kind. Notification text never holds an answer's words.
 */
@Component
@ConditionalOnServerRole
class MentorSlackEffectAdapter implements ActionAdapter {
    private static final Duration RETRY_DELAY = Duration.ofSeconds(2);
    private static final int PROOF_TIMEOUT_SECONDS = 2;
    private static final int READBACK_PAGES = 3;
    private static final String RECEIPT = "Hephaestus received your message.";
    private static final String NOTICE = "Slack may retain and export this DM, including Hephaestus replies.";
    private static final String CONTINUATION = "Continue this in Hephaestus.";
    private static final String ANSWERED = "Hephaestus replied.";
    private static final String OPEN_IN_APP = "mentor_open_in_app";
    private static final Duration DELETED_QUESTION_AGE_LIMIT = Duration.ofHours(24);
    // A retraction waits for its original to settle, for up to days, and nobody waits for it.
    private static final Duration RETRACT_WAIT = Duration.ofMinutes(1);
    private static final Duration SILENCED_WAIT = Duration.ofMinutes(5);

    private final ObjectProvider<SlackMessageService> messages;
    private final ObjectProvider<SlackHephaestusUiLinks> links;
    private final ObjectProvider<MentorEffectProof> runtime;
    private final ModelLinkHosts linkHosts;
    private final WorkspaceSummaryQuery workspaces;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final TransactionTemplate proofs;

    MentorSlackEffectAdapter(
            ObjectProvider<SlackMessageService> messages,
            ObjectProvider<SlackHephaestusUiLinks> links,
            ObjectProvider<MentorEffectProof> runtime,
            ModelLinkHosts linkHosts,
            WorkspaceSummaryQuery workspaces,
            ObjectMapper mapper,
            Clock clock,
            PlatformTransactionManager transactions) {
        this.messages = messages;
        this.links = links;
        this.runtime = runtime;
        this.linkHosts = linkHosts;
        this.workspaces = workspaces;
        this.mapper = mapper;
        this.clock = clock;
        this.proofs = new TransactionTemplate(transactions);
        this.proofs.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
        this.proofs.setTimeout(PROOF_TIMEOUT_SECONDS);
    }

    record Payload(UUID effectId) {}

    private record Rendered(List<LayoutBlock> blocks, String fallback) {}

    /**
     * Why a retraction deleted nothing, as the code its settlement records. All but the first two are Slack's own error
     * codes, in upper case.
     */
    private enum DeleteRefusal {
        TOO_OLD,
        NO_CONNECTION,
        ACCOUNT_INACTIVE,
        CANT_DELETE_MESSAGE,
        CHANNEL_NOT_FOUND,
        COMPLIANCE_EXPORTS_PREVENT_DELETION,
        INVALID_AUTH,
        IS_ARCHIVED,
        MISSING_SCOPE,
        NOT_IN_CHANNEL,
        TOKEN_REVOKED,
        OTHER;

        static DeleteRefusal of(String slackError) {
            return Arrays.stream(values())
                    .filter(code -> code.name().toLowerCase(Locale.ROOT).equals(slackError))
                    .findFirst()
                    .orElse(OTHER);
        }
    }

    /** The send boundary of one write: the same proof again, then the durable write marker. */
    private static final class WireFence implements BooleanSupplier {
        private final ActionAttempt attempt;
        private final MentorEffectProof proof;
        private final ProviderObservation observation;
        private final Proof.Allowed allowed;
        private boolean admitted;
        private boolean contended;
        private @Nullable ProofRefusal refusal;

        private WireFence(
                ActionAttempt attempt,
                MentorEffectProof proof,
                ProviderObservation observation,
                Proof.Allowed allowed) {
            this.attempt = attempt;
            this.proof = proof;
            this.observation = observation;
            this.allowed = allowed;
        }

        @Override
        public boolean getAsBoolean() {
            try {
                admitted = attempt.fence().beginWrite(() -> {
                    var changed = changed(allowed, proof.check(allowed.intent().ref(), observation));
                    changed.ifPresent(reason -> refusal = reason);
                    return changed.isEmpty();
                });
                return admitted;
            } catch (PessimisticLockingFailureException contention) {
                contended = true;
                return false;
            }
        }
    }

    @Override
    public ActionKind kind() {
        return ActionKind.MENTOR_EFFECT;
    }

    @Override
    public ActionVariants variants() {
        return runtime.getIfAvailable() == null ? ActionVariants.none() : ActionVariants.one(Payload.class);
    }

    @Override
    public ActionResult execute(ActionAttempt attempt) {
        var proof = runtime.getIfAvailable();
        if (proof == null) return new ActionResult.Abandoned();
        var payload = mapper.treeToValue(attempt.payload(), Payload.class);
        var ref = new EffectRef(payload.effectId());
        ObservationTarget target;
        try {
            target = proof.observationTarget(ref).orElse(null);
        } catch (PessimisticLockingFailureException contention) {
            return contention(attempt);
        }
        if (target == null || target.leaseEpoch() != attempt.epoch()) return new ActionResult.Abandoned();
        var route = target.route();
        if (!ref.equals(target.ref()) || !Objects.equals(attempt.workspaceId(), route.workspaceId())) {
            return refused(attempt, ProofRefusal.OBSERVATION_MISMATCH);
        }
        if (target.kind() == EffectKind.RETRACT) return retract(attempt, proof, target);

        Instant observedAt = clock.instant();
        var slack = messages.getIfAvailable();
        var bound = slack == null ? null : slack.bind(route).orElse(null);
        if (bound == null || !bound.observesAskerInDm()) {
            return refused(attempt, ProofRefusal.READERS_UNPROVEN);
        }
        var observed = new ProviderObservation(
                ref,
                route.fingerprint(),
                route.nativeAskerId(),
                Set.of(route.nativeAskerId()),
                target.readerEpoch(),
                observedAt);
        return proved(
                attempt, proof, target, observed, RETRY_DELAY, allowed -> post(attempt, proof, bound, observed, allowed));
    }

    /** Runs {@code then} under the proof of the claimed effect, or ends the attempt as the proof says. */
    private ActionResult proved(
            ActionAttempt attempt,
            MentorEffectProof proof,
            ObservationTarget target,
            ProviderObservation observed,
            Duration wait,
            Function<Proof.Allowed, ActionResult> then) {
        var ref = target.ref();
        Proof checked;
        try {
            checked = proofs.execute(status -> proof.check(ref, observed));
        } catch (PessimisticLockingFailureException contention) {
            return contention(attempt);
        }
        if (checked instanceof Proof.Refused refusal) return refused(attempt, refusal.reason(), wait);
        if (!(checked instanceof Proof.Allowed allowed)) return new ActionResult.Abandoned();
        var intent = allowed.intent();
        if (!intent.route().equals(target.route())
                || !intent.ref().equals(ref)
                || intent.kind() != target.kind()
                || !intent.key().equals(attempt.idempotencyKey())) {
            return refused(attempt, ProofRefusal.OBSERVATION_MISMATCH);
        }
        return then.apply(allowed);
    }

    private ActionResult post(
            ActionAttempt attempt,
            MentorEffectProof proof,
            SlackMessageService.BoundRoute bound,
            ProviderObservation observed,
            Proof.Allowed allowed) {
        var intent = allowed.intent();
        if (intent.marker().isBlank()) return unconfirmed();

        try {
            var found = bound.readPost(intent.marker(), READBACK_PAGES);
            if (found.more()) return unconfirmed();
            if (found.ts().size() == 1) return new ActionResult.Done(found.ts().getFirst());
            if (!found.ts().isEmpty()) return unconfirmed();
        } catch (SlackSendException unavailable) {
            return unreadable(attempt, intent.deadline(), unavailable);
        }
        if (attempt.writeStarted()) {
            // The complete history proves that the post is absent. A deferral refunds this readback and clears the
            // write marker, so the next send passes admission again.
            return canWait(intent.deadline(), RETRY_DELAY)
                    ? new ActionResult.Defer(RETRY_DELAY)
                    : new ActionResult.Cancelled(ActionStopReason.ABSENT);
        }
        if (allowed.render().kind() != intent.kind()) return refused(attempt, ProofRefusal.OBSERVATION_MISMATCH);
        var rendered = render(intent, allowed.render()).orElse(null);
        if (rendered == null) return new ActionResult.Cancelled(ActionStopReason.NOT_CONFIGURED);
        return write(
                attempt,
                new WireFence(attempt, proof, observed, allowed),
                admit -> bound.post(rendered.blocks(), rendered.fallback(), intent.marker(), admit)
                        .ts());
    }

    /** A history that Slack did not give proves nothing: read it again while Slack may still give it, else give up. */
    private ActionResult unreadable(ActionAttempt attempt, Instant deadline, SlackSendException failure) {
        Duration delay = retryDelay(failure);
        if ((!failure.isRateLimited() && !failure.isOutcomeUnknown()) || !canWait(deadline, delay))
            return unconfirmed();
        return attempt.writeStarted() ? new ActionResult.Reread(delay) : new ActionResult.Retry(delay);
    }

    /**
     * Deletes the post that the original effect made on this route: at its receipt, or else where readback finds its
     * marker. It reads neither the asker nor the question, which may both be gone, and shows nobody anything, so it
     * proves no readers.
     */
    private ActionResult retract(ActionAttempt attempt, MentorEffectProof proof, ObservationTarget target) {
        var route = target.route();
        var observed = new ProviderObservation(
                target.ref(),
                route.fingerprint(),
                route.nativeAskerId(),
                Set.of(),
                target.readerEpoch(),
                clock.instant());
        return proved(attempt, proof, target, observed, RETRACT_WAIT, allowed -> {
            if (!(allowed.render() instanceof RenderProjection.Retract retract)) {
                return refused(attempt, ProofRefusal.OBSERVATION_MISMATCH);
            }
            var ts = retract.originalProviderRef();
            if (ts != null && tooOld(retract.reason(), ts)) return kept(attempt, DeleteRefusal.TOO_OLD);
            var slack = messages.getIfAvailable();
            Optional<SlackMessageService.BoundRoute> binding;
            try {
                binding = slack == null ? Optional.empty() : slack.bind(route);
            } catch (MissingCredentialKeyException missing) {
                // An operator restores the key, and the same token reads again.
                return waitFor(attempt, allowed.intent().deadline(), SILENCED_WAIT, ActionStopReason.NOT_CONFIGURED);
            }
            if (binding.isEmpty()) return kept(attempt, DeleteRefusal.NO_CONNECTION);
            var bound = binding.get();
            if (ts == null) {
                SlackMessageService.Matches found;
                try {
                    found = bound.readPost(retract.originalMarker(), READBACK_PAGES);
                } catch (SlackSendException unavailable) {
                    return unreadable(attempt, allowed.intent().deadline(), unavailable);
                }
                if (found.more() || found.ts().size() > 1) return unconfirmed();
                if (found.ts().isEmpty()) return new ActionResult.Cancelled(ActionStopReason.ABSENT);
                ts = found.ts().getFirst();
                if (tooOld(retract.reason(), ts)) return kept(attempt, DeleteRefusal.TOO_OLD);
            }
            return delete(attempt, new WireFence(attempt, proof, observed, allowed), bound, ts);
        });
    }

    /** A deleted question keeps a reply that is older than the limit; an erasure has no limit. */
    private boolean tooOld(RetractReason reason, String ts) {
        if (reason != RetractReason.QUESTION_DELETED) return false;
        var posted = SlackTs.toInstant(ts);
        return posted == null || posted.plus(DELETED_QUESTION_AGE_LIMIT).isBefore(clock.instant());
    }

    /** The post stays. After a started delete it may also be gone, so no code can be claimed. */
    private static ActionResult kept(ActionAttempt attempt, DeleteRefusal code) {
        if (attempt.writeStarted()) return unconfirmed();
        return new ActionResult.Cancelled(ActionStopReason.REJECTED, code);
    }

    /**
     * Deleting twice is harmless: Slack answers {@code message_not_found} the second time. A lost response is therefore
     * tried again within the action's attempts, and the last one leaves it unconfirmed.
     */
    private ActionResult delete(
            ActionAttempt attempt, WireFence fence, SlackMessageService.BoundRoute bound, String ts) {
        try {
            bound.delete(ts, fence);
            return new ActionResult.Done(ts);
        } catch (SlackSendException failure) {
            if (fence.contended) return contention(attempt);
            if (fence.refusal != null) return refused(attempt, fence.refusal, RETRACT_WAIT);
            var code = failure.slackError();
            var deadline = fence.allowed.intent().deadline();
            if ("not_admitted".equals(code)) return new ActionResult.Abandoned();
            if ("message_not_found".equals(code)) return new ActionResult.Cancelled(ActionStopReason.ABSENT);
            if ("silent_mode_engaged".equals(code)) {
                return waitFor(attempt, deadline, SILENCED_WAIT, ActionStopReason.SILENCED);
            }
            boolean mayHaveWritten = attempt.writeStarted() || fence.admitted;
            if (failure.isRateLimited()) {
                Duration after = retryDelay(failure);
                if (!canWait(deadline, after)) return stop(attempt, ActionStopReason.EXPIRED);
                if (attempt.writeStarted()) return new ActionResult.Reread(after);
                return fence.admitted ? new ActionResult.Retry(after) : new ActionResult.Defer(after);
            }
            // Slack can also throttle without an HTTP 429.
            if (failure.isOutcomeUnknown() || "ratelimited".equals(code) || "rate_limited".equals(code)) {
                if (!canWait(deadline, RETRY_DELAY)) {
                    return mayHaveWritten ? unconfirmed() : new ActionResult.Cancelled(ActionStopReason.EXPIRED);
                }
                return mayHaveWritten ? new ActionResult.Reread(RETRY_DELAY) : new ActionResult.Retry(RETRY_DELAY);
            }
            return new ActionResult.Cancelled(ActionStopReason.REJECTED, DeleteRefusal.of(code));
        }
    }

    /** Waits while the deadline allows, else ends for the reason the wait had. */
    private ActionResult waitFor(ActionAttempt attempt, Instant deadline, Duration wait, ActionStopReason ending) {
        if (!canWait(deadline, wait)) return stop(attempt, ending);
        return attempt.writeStarted() ? new ActionResult.Reread(wait) : new ActionResult.Defer(wait);
    }

    private static ActionResult stop(ActionAttempt attempt, ActionStopReason reason) {
        return attempt.writeStarted() ? unconfirmed() : new ActionResult.Cancelled(reason);
    }

    /**
     * The effect's post; empty when it links into Hephaestus and this instance has no web address, or for an unprompted
     * notice, which has no copy here.
     */
    private Optional<Rendered> render(EffectIntent intent, RenderProjection projection) {
        return switch (projection) {
            case RenderProjection.Answer answer -> answer(intent, answer);
            case RenderProjection.Retract retract -> throw new IllegalStateException("A retraction posts nothing");
            case RenderProjection.FixedText fixed ->
                switch (fixed.kind()) {
                    case RECEIPT -> Optional.of(line(RECEIPT));
                    case RETENTION_NOTICE -> notice(intent.route());
                    case UNPROMPTED_NOTICE -> Optional.empty();
                    case CONTINUATION ->
                        openInApp(intent).map(open -> {
                            var blocks = new ArrayList<>(SlackConversationPosts.markdown(CONTINUATION, Set.of()));
                            blocks.add(open);
                            return new Rendered(List.copyOf(blocks), CONTINUATION);
                        });
                    case TERMINAL_FAILURE -> Optional.of(line(SlackConversationPosts.FAILED_REPLY));
                    case ANSWER, RETRACT -> throw new IllegalStateException(fixed.kind() + " has no fixed text");
                };
        };
    }

    private static Rendered line(String text) {
        return new Rendered(SlackConversationPosts.markdown(text, Set.of()), text);
    }

    private Optional<Rendered> notice(Route route) {
        var ui = links.getIfAvailable();
        String settings = ui == null ? "" : ui.userSettingsUrl();
        if (settings.isBlank()) return Optional.empty();
        var blocks = new ArrayList<>(SlackConversationPosts.markdown(NOTICE, Set.of()));
        blocks.add(SectionBlock.builder()
                .text(MarkdownTextObject.builder()
                        .text("<" + settings + "#slack-dm-binding-" + route.connectionId()
                                + "|Use my personal context in Slack DMs>")
                        .build())
                .build());
        return Optional.of(new Rendered(List.copyOf(blocks), NOTICE));
    }

    private Optional<Rendered> answer(EffectIntent intent, RenderProjection.Answer answer) {
        long workspace = intent.route().workspaceId();
        var blocks = new ArrayList<>(SlackConversationPosts.answer(answer.text(), linkHosts.forWorkspace(workspace)));
        if (answer.appContinuation()) {
            var open = openInApp(intent).orElse(null);
            if (open == null) return Optional.empty();
            blocks.add(open);
        }
        blocks.addAll(SlackConversationPosts.aiLabelBlocks(workspaces
                .findById(workspace)
                .map(WorkspaceSummaryQuery.WorkspaceSummary::displayName)
                .orElse(null)));
        return Optional.of(new Rendered(List.copyOf(blocks), ANSWERED));
    }

    /** The button that opens the effect's request in the app; the app checks the reader's access again. */
    private Optional<LayoutBlock> openInApp(EffectIntent intent) {
        var ui = links.getIfAvailable();
        var request = Objects.requireNonNull(intent.request(), "Only a notice has no request");
        String url = ui == null ? "" : ui.mentorRequestUrl(request.requestId());
        if (url.isBlank()) return Optional.empty();
        return Optional.of(ActionsBlock.builder()
                .elements(List.of(ButtonElement.builder()
                        .actionId(OPEN_IN_APP)
                        .text(PlainTextObject.builder().text("Open in app").build())
                        .url(url)
                        .build()))
                .build());
    }

    private ActionResult write(
            ActionAttempt attempt, WireFence fence, Function<BooleanSupplier, String> send) {
        try {
            var receipt = send.apply(fence);
            return new ActionResult.Done(receipt);
        } catch (SlackSendException failure) {
            if (fence.contended) return contention(attempt);
            if (fence.refusal != null) return refused(attempt, fence.refusal);
            var deadline = fence.allowed.intent().deadline();
            if ("not_admitted".equals(failure.slackError())) return new ActionResult.Abandoned();
            if ("silent_mode_engaged".equals(failure.slackError())) {
                return new ActionResult.Cancelled(ActionStopReason.SILENCED);
            }
            if (failure.isRateLimited()) {
                Duration after = retryDelay(failure);
                if (!canWait(deadline, after)) {
                    return new ActionResult.Cancelled(ActionStopReason.EXPIRED);
                }
                return fence.admitted
                        ? new ActionResult.Retry(after)
                        : new ActionResult.Defer(after);
            }
            if (!failure.isOutcomeUnknown()) return new ActionResult.Failed(ActionStopReason.REJECTED);
            boolean canRetry = canWait(deadline, RETRY_DELAY);
            if (fence.admitted)
                return canRetry ? new ActionResult.Reread(RETRY_DELAY) : unconfirmed();
            return canRetry
                    ? new ActionResult.Retry(RETRY_DELAY)
                    : new ActionResult.Cancelled(ActionStopReason.EXPIRED);
        }
    }

    /** Why the proof at the write fence no longer allows the rendered post; empty when it is the same proof. */
    private static Optional<ProofRefusal> changed(Proof.Allowed rendered, Proof current) {
        if (current instanceof Proof.Refused denied) return Optional.of(denied.reason());
        if (current instanceof Proof.Allowed allowed
                && rendered.render() instanceof RenderProjection.Answer before
                && allowed.render() instanceof RenderProjection.Answer after
                && !before.textDigest().equals(after.textDigest())) {
            return Optional.of(ProofRefusal.VERSION_STALE);
        }
        return rendered.equals(current) ? Optional.empty() : Optional.of(ProofRefusal.AUTHORIZATION_CHANGED);
    }

    private static Duration retryDelay(SlackSendException failure) {
        return failure.isRateLimited()
                ? Duration.ofMillis(failure.retryAfterMillis()).plusMillis(999).truncatedTo(ChronoUnit.SECONDS)
                : RETRY_DELAY;
    }

    private boolean canWait(Instant deadline, Duration delay) {
        return delay.compareTo(Duration.between(clock.instant(), deadline)) < 0;
    }

    private static ActionResult contention(ActionAttempt attempt) {
        return attempt.writeStarted() ? new ActionResult.Reread(RETRY_DELAY) : new ActionResult.Defer(RETRY_DELAY);
    }

    private static ActionResult refused(ActionAttempt attempt, ProofRefusal reason) {
        return refused(attempt, reason, RETRY_DELAY);
    }

    private static ActionResult refused(ActionAttempt attempt, ProofRefusal reason, Duration wait) {
        // These pass with time: the effect is released, the person's notice is delivered, or the next attempt reads
        // Slack again. The effect's deadline ends the wait.
        if (reason == ProofRefusal.HELD
                || reason == ProofRefusal.NOTICE_UNCONFIRMED
                || reason == ProofRefusal.OBSERVATION_STALE) {
            return attempt.writeStarted() ? new ActionResult.Reread(wait) : new ActionResult.Defer(wait);
        }
        if (attempt.writeStarted()) return unconfirmed();
        return new ActionResult.Cancelled(
                reason == ProofRefusal.DEADLINE_PASSED ? ActionStopReason.EXPIRED : ActionStopReason.WITHDRAWN, reason);
    }

    private static ActionResult unconfirmed() {
        return new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED);
    }

    @Override
    public void ended(ActionEnded ended) {
        var proof = runtime.getIfAvailable();
        if (proof == null) throw new IllegalStateException("Mentor effect settlement is unavailable");
        EffectOutcome outcome;
        if (ended.state() == ActionState.UNCERTAIN) {
            outcome = new EffectOutcome.Unconfirmed();
        } else if (ended.state() == ActionState.DONE) {
            outcome = ended.readbackRef() == null
                    ? new EffectOutcome.Unconfirmed()
                    : new EffectOutcome.Delivered(ended.readbackRef());
        } else if (ended.reason() == ActionStopReason.EXPIRED) {
            outcome = new EffectOutcome.Expired();
        } else {
            outcome = new EffectOutcome.Refused(Objects.requireNonNullElse(
                    ended.decisionCode(), ended.reason().name()));
        }
        proof.settleAction(ended.id(), outcome);
    }
}
