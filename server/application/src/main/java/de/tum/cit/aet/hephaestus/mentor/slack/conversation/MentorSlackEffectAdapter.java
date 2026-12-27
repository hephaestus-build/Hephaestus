package de.tum.cit.aet.hephaestus.mentor.slack.conversation;

import com.slack.api.model.block.ActionsBlock;
import com.slack.api.model.block.LayoutBlock;
import com.slack.api.model.block.SectionBlock;
import com.slack.api.model.block.composition.MarkdownTextObject;
import com.slack.api.model.block.composition.PlainTextObject;
import com.slack.api.model.block.element.ButtonElement;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAdapter;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionCheck;
import de.tum.cit.aet.hephaestus.delivery.action.ActionEnded;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionRef;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionState;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.delivery.action.ActionVariants;
import de.tum.cit.aet.hephaestus.delivery.action.CheckResult;
import de.tum.cit.aet.hephaestus.delivery.action.DeliveryKeys;
import de.tum.cit.aet.hephaestus.delivery.action.InactiveWorkspace;
import de.tum.cit.aet.hephaestus.delivery.action.SlackRefusal;
import de.tum.cit.aet.hephaestus.mentor.slack.SlackHephaestusUiLinks;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.mentor.slack.messaging.SlackSendException;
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
import de.tum.cit.aet.hephaestus.mentor.spi.Route;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.ModelLinkHosts;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Posts a mentor effect on its pinned Slack DM route, or deletes the post of an earlier one for a retraction, after the
 * runtime's proof before the provider work and again at the write fence. The copy of each fixed line lives here, keyed by
 * the effect's kind. Notification text never holds an answer's words.
 */
@Component
@ConditionalOnServerRole
class MentorSlackEffectAdapter implements ActionAdapter {
    private static final String RECEIPT = "Hephaestus received your message.";
    private static final String NOTICE = "Slack may retain and export this DM, including Hephaestus replies.";
    private static final String CONTINUATION = "Continue this in Hephaestus.";
    private static final String ANSWERED = "Hephaestus replied.";
    private static final String OPEN_IN_APP = "mentor_open_in_app";
    private static final String EFFECT_GONE = "EFFECT_GONE";
    private static final String NO_CONNECTION = "NO_CONNECTION";
    private static final String CREDENTIAL_UNREADABLE = "CREDENTIAL_UNREADABLE";
    private static final Logger log = LoggerFactory.getLogger(MentorSlackEffectAdapter.class);

    private final ObjectProvider<SlackMessageService> messages;
    private final ObjectProvider<SlackHephaestusUiLinks> links;
    private final ObjectProvider<MentorEffectProof> runtime;
    private final ModelLinkHosts linkHosts;
    private final WorkspaceSummaryQuery workspaces;
    private final ObjectMapper mapper;
    private final Clock clock;
    private final MentorSlackWire wire;
    private final MentorSlackRetraction retraction;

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
        this.wire = new MentorSlackWire(clock, transactions);
        this.retraction = new MentorSlackRetraction(this::bind, this::workspaceActive, clock, wire);
    }

    record Payload(UUID effectId) {}

    private record Rendered(List<LayoutBlock> blocks, String fallback) {}

    @Override
    public ActionKind kind() {
        return ActionKind.MENTOR_EFFECT;
    }

    @Override
    public ActionVariants variants() {
        return runtime.getIfAvailable() == null ? ActionVariants.none() : ActionVariants.one(Payload.class);
    }

    /** Every write passes its proof to the fence ({@link MentorSlackWire}), which checks more than a payload holds. */
    @Override
    public boolean sourceIsCurrent(@Nullable Long workspaceId, JsonNode payload, boolean writeStarted) {
        return true;
    }

    /** A retraction for an erasure still reaches Slack. Only the effect itself tells it from an answer. */
    @Override
    public InactiveWorkspace whileInactive(String idempotencyKey, JsonNode payload) {
        return InactiveWorkspace.ADAPTER_DECIDES;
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
            return MentorSlackWire.contention();
        }
        // An effect that ended or is gone, such as an answer that a Stop withdrew, ends its action now. Abandoning it
        // would keep the person's shared lane claimed until the lease runs out.
        if (target == null) return MentorSlackWire.refused(attempt, ProofRefusal.STOPPED);
        if (target.leaseEpoch() != attempt.epoch()) return new ActionResult.Abandoned();
        var route = target.route();
        if (!ref.equals(target.ref()) || !Objects.equals(attempt.workspaceId(), route.workspaceId())) {
            return MentorSlackWire.refused(attempt, ProofRefusal.OBSERVATION_MISMATCH);
        }
        if (target.kind() == EffectKind.RETRACT) return retraction.retract(attempt, proof, target);

        Instant observedAt = clock.instant();
        var bound = bind(route, ConnectionPurpose.WORK).orElse(null);
        if (bound == null && !attempt.writeStarted() && !workspaceActive(route.workspaceId())) {
            return new ActionResult.Cancelled(ActionStopReason.WORKSPACE_INACTIVE);
        }
        if (bound == null || !bound.observesAskerInDm()) {
            return MentorSlackWire.refused(attempt, ProofRefusal.READERS_UNPROVEN);
        }
        var observed = new ProviderObservation(
                ref,
                route.fingerprint(),
                route.nativeAskerId(),
                Set.of(route.nativeAskerId()),
                target.readerEpoch(),
                observedAt);
        return wire.proved(
                attempt,
                proof,
                target,
                observed,
                MentorSlackWire.RETRY_DELAY,
                allowed -> post(attempt, proof, bound, observed, allowed));
    }

    /**
     * Reads Slack back for an action that a restore left live, by the delivery key of the post that the effect makes or
     * that a retract removes. It writes nothing. A read that can pass with time keeps the barrier and reads again
     * later.
     */
    @Override
    public CheckResult check(ActionCheck check) {
        var proof = runtime.getIfAvailable();
        if (proof == null) return new CheckResult.Unknown();
        var payload = mapper.treeToValue(check.payload(), Payload.class);
        var target = proof.restoreReadback(new EffectRef(payload.effectId())).orElse(null);
        if (target == null) return new CheckResult.Unprovable(EFFECT_GONE);
        var route = target.route();
        if (!Objects.equals(check.workspaceId(), route.workspaceId())) {
            return new CheckResult.Unprovable(ProofRefusal.OBSERVATION_MISMATCH.name());
        }
        // A blank key matches no post, so its absence would prove nothing.
        if (target.key().isBlank()) return new CheckResult.Unprovable(ActionStopReason.WRITE_UNCONFIRMED.name());
        boolean retract = target.kind() == EffectKind.RETRACT;
        // With a receipt, the live retract deletes without a read, and records its own refusal if the delete fails.
        boolean deletesAtReceipt = retract && target.providerRef() != null;
        SlackMessageService.BoundRoute bound;
        try {
            bound = bind(route, ConnectionPurpose.RESTORE_READBACK).orElse(null);
        } catch (CredentialUnreadableException unreadable) {
            return unread(check, unreadable, CREDENTIAL_UNREADABLE, false, deletesAtReceipt);
        }
        // The route's connection is gone or replaced, so no credential can read this DM again. A retract runs, so
        // that it records its own refusal; a post that may exist is never reported as refused.
        if (bound == null) return retract ? new CheckResult.Located() : new CheckResult.Unprovable(NO_CONNECTION);
        SlackMessageService.Matches found;
        try {
            found = bound.readPost(target.key(), MentorSlackWire.READBACK_PAGES);
        } catch (SlackSendException failure) {
            return unread(check, failure, failure.slackError(), MentorSlackWire.passes(failure), deletesAtReceipt);
        }
        if (retract) return retraction.check(target, found);
        if (found.more() || found.ts().size() > 1) {
            return new CheckResult.Unprovable(ActionStopReason.WRITE_UNCONFIRMED.name());
        }
        return found.ts().isEmpty()
                ? new CheckResult.Absent()
                : new CheckResult.Found(found.ts().getFirst());
    }

    /**
     * A read that failed: unknown while it can pass with time, else unprovable for this reason, or left to a retract
     * that deletes at its receipt. The log names Slack's error code, never the token or the message text.
     */
    private static CheckResult unread(
            ActionCheck check, RuntimeException failure, String reason, boolean passes, boolean deletesAtReceipt) {
        log.atWarn()
                .addKeyValue("event.name", "restore.check.failed")
                .addKeyValue("action.id", check.id())
                .addKeyValue("action.kind", check.kind().name())
                .addKeyValue("error.type", failure.getClass().getName())
                .addKeyValue("slack.error", reason)
                .log("Restore check could not read Slack");
        if (passes) return new CheckResult.Unknown();
        return deletesAtReceipt ? new CheckResult.Located() : new CheckResult.Unprovable(reason);
    }

    /** The route's own Slack connection; empty without Slack or once that connection is gone or replaced. */
    private Optional<SlackMessageService.BoundRoute> bind(Route route, ConnectionPurpose purpose) {
        var slack = messages.getIfAvailable();
        return slack == null ? Optional.empty() : slack.bind(route, purpose);
    }

    private boolean workspaceActive(long workspace) {
        return workspaces
                .findState(workspace)
                .filter(WorkspaceSummaryQuery.WorkspaceState::active)
                .isPresent();
    }

    private ActionResult post(
            ActionAttempt attempt,
            MentorEffectProof proof,
            SlackMessageService.BoundRoute bound,
            ProviderObservation observed,
            Proof.Allowed allowed) {
        var intent = allowed.intent();
        if (intent.key().isBlank()) return MentorSlackWire.unconfirmed();

        try {
            var found = bound.readPost(intent.key(), MentorSlackWire.READBACK_PAGES);
            if (found.more()) return MentorSlackWire.unconfirmed();
            if (found.ts().size() == 1) return new ActionResult.Done(found.ts().getFirst());
            if (!found.ts().isEmpty()) return MentorSlackWire.unconfirmed();
        } catch (SlackSendException unavailable) {
            if (stopped(attempt, unavailable)) return new ActionResult.Cancelled(ActionStopReason.WORKSPACE_INACTIVE);
            return wire.unreadable(attempt, intent.deadline(), unavailable);
        }
        if (attempt.writeStarted()) {
            // The complete history proves that the post is absent. That clears the write marker and refunds this
            // readback, so the next send passes admission again.
            return wire.canWait(intent.deadline(), MentorSlackWire.RETRY_DELAY)
                    ? new ActionResult.Absent(MentorSlackWire.RETRY_DELAY, false)
                    : new ActionResult.Cancelled(ActionStopReason.ABSENT);
        }
        if (allowed.render().kind() != intent.kind())
            return MentorSlackWire.refused(attempt, ProofRefusal.OBSERVATION_MISMATCH);
        var rendered = render(intent, allowed.render()).orElse(null);
        if (rendered == null) return new ActionResult.Cancelled(ActionStopReason.NOT_CONFIGURED);
        return write(
                attempt,
                wire.fence(attempt, proof, observed, allowed),
                admit -> bound.post(rendered.blocks(), rendered.fallback(), delivery(intent), admit)
                        .ts());
    }

    /**
     * What the post tells a restore. Only an answer covers a message: the one question of its request, until the
     * conversation core freezes a larger batch. A failure line answers nothing, so a restore answers the question again.
     */
    private static DeliveryKeys.SlackPayload delivery(EffectIntent intent) {
        var kind = switch (intent.kind()) {
            case ANSWER -> DeliveryKeys.SlackKind.ANSWER;
            case RECEIPT -> DeliveryKeys.SlackKind.RECEIPT;
            case CONTINUATION -> DeliveryKeys.SlackKind.CONTINUATION;
            case TERMINAL_FAILURE -> DeliveryKeys.SlackKind.FAILURE;
            case RETENTION_NOTICE, UNPROMPTED_NOTICE -> DeliveryKeys.SlackKind.NOTIFY;
            case RETRACT -> throw new IllegalStateException("A retraction posts nothing");
        };
        return new DeliveryKeys.SlackPayload(
                kind, intent.key(), kind.covers() ? List.of(intent.route().sourceTs()) : List.of(), null);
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
                        openInApp(intent.route().workspaceId()).map(open -> {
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
            var open = openInApp(workspace).orElse(null);
            if (open == null) return Optional.empty();
            blocks.add(open);
        }
        blocks.addAll(SlackConversationPosts.aiLabelBlocks(workspaces
                .findById(workspace)
                .map(WorkspaceSummaryQuery.WorkspaceSummary::displayName)
                .orElse(null)));
        return Optional.of(new Rendered(List.copyOf(blocks), ANSWERED));
    }

    /**
     * The button that opens the person's own conversation in the route's workspace, where the Slack question and its
     * answer also are. The app checks the reader's access again.
     */
    private Optional<LayoutBlock> openInApp(long workspace) {
        var ui = links.getIfAvailable();
        String url = ui == null
                ? ""
                : workspaces
                        .findById(workspace)
                        .map(summary -> ui.conversationUrl(summary.slug()))
                        .orElse("");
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
            ActionAttempt attempt, MentorSlackWire.Fence fence, Function<BooleanSupplier, String> send) {
        try {
            var receipt = send.apply(fence);
            return new ActionResult.Done(receipt);
        } catch (SlackSendException failure) {
            if (fence.contended) return MentorSlackWire.contention();
            if (fence.refusal != null) return MentorSlackWire.refused(attempt, fence.refusal);
            var deadline = fence.deadline();
            if (stopped(attempt, failure)) return new ActionResult.Cancelled(ActionStopReason.WORKSPACE_INACTIVE);
            if ("not_admitted".equals(failure.slackError())) return new ActionResult.Abandoned();
            if ("silent_mode_engaged".equals(failure.slackError())) {
                return new ActionResult.Cancelled(ActionStopReason.SILENCED);
            }
            if (failure.isRefusedForNow()) {
                Duration after = failure.retryAfter(MentorSlackWire.RETRY_DELAY);
                if (!wire.canWait(deadline, after)) {
                    return new ActionResult.Cancelled(ActionStopReason.EXPIRED);
                }
                return fence.admitted ? new ActionResult.Retry(after) : new ActionResult.Defer(after);
            }
            if (!failure.isOutcomeUnknown()) return new SlackRefusal(failure.slackError()).end(attempt);
            boolean canRetry = wire.canWait(deadline, MentorSlackWire.RETRY_DELAY);
            if (fence.admitted)
                return canRetry ? new ActionResult.Reread(MentorSlackWire.RETRY_DELAY) : MentorSlackWire.unconfirmed();
            return canRetry
                    ? new ActionResult.Retry(MentorSlackWire.RETRY_DELAY)
                    : new ActionResult.Cancelled(ActionStopReason.EXPIRED);
        }
    }

    /** The workspace stopped during this attempt, before anything left. */
    private boolean stopped(ActionAttempt attempt, SlackSendException failure) {
        return failure.isNotConnected() && !attempt.writeStarted() && !workspaceActive(failure.workspaceId());
    }

    @Override
    public void holdOwner(ActionRef action) {
        var proof = runtime.getIfAvailable();
        if (proof == null) throw new IllegalStateException("Mentor effect settlement is unavailable");
        proof.holdAction(action.id());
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
