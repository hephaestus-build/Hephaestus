package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.action.ActionKind;
import de.tum.cit.aet.hephaestus.core.action.ActionRequest;
import de.tum.cit.aet.hephaestus.core.action.ActionState;
import de.tum.cit.aet.hephaestus.core.action.AgentActions;
import de.tum.cit.aet.hephaestus.core.action.LaneAction;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffectRepository.NewEffect;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorEffectRepository.Receipt;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorSourceRepository.OpenedRequest;
import de.tum.cit.aet.hephaestus.mentor.spi.Binding;
import de.tum.cit.aet.hephaestus.mentor.spi.EffectKind;
import de.tum.cit.aet.hephaestus.mentor.spi.Route;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * Writes a person's effect intents (MENTOR-RUNTIME-CONTRACT § Effects): intake's receipt and notice, and the commit's
 * one terminal effect. Each intent is one {@code mentor_effect} row and one {@link ActionKind#MENTOR_EFFECT} action,
 * whose idempotency key is the effect key and whose payload is the effect id. A replay finds the key taken and adds
 * nothing. It runs in its caller's transaction, after the owner row and the request are locked, and it locks no outbox
 * action: the wire proof takes the action before the request.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class MentorEffects {
    /** A receipt is posted only when the answer is still not committed by then. */
    static final Duration RECEIPT_DELAY = Duration.ofSeconds(10);

    /** The notice gates every later answer on the binding, so it outlives one question's deadline. */
    static final Duration NOTICE_DEADLINE = Duration.ofDays(1);

    static final int MAX_ATTEMPTS = 3;
    static final String MARKER_PURPOSE = "mentor-effect-marker";

    private final MentorEffectRepository effects;
    private final AgentActions actions;
    private final SystemSecrets secrets;

    static String receiptKey(UUID request) {
        return "request:" + request + ":receipt";
    }

    static String terminalKey(UUID request) {
        return "request:" + request + ":terminal";
    }

    static String noticeKey(long account, long binding) {
        return "notice:" + account + ":" + binding;
    }

    /**
     * The intents of a question that intake opened: its receipt, due after {@link #RECEIPT_DELAY}, and the person's
     * notice on the binding when they have none yet. The notice is the first question's receipt, so that question's
     * receipt is written already suppressed: it keeps the route for the terminal effect and is never sent.
     *
     * <p>The notice is inserted after capture as a new row. The account's owner row, locked first, serializes every
     * intake of the person, so no other transaction can hold the notice key.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void opened(OpenedRequest request, Binding binding, String nativeAsker, String sourceTs) {
        Route route = new Route(
                Transport.SLACK,
                binding.teamId(),
                request.container(),
                request.threadRoot(),
                sourceTs,
                binding.workspaceId(),
                binding.connectionId(),
                request.account(),
                nativeAsker);
        Draft draft = Draft.opened(request, route);
        String notice = noticeKey(request.account(), binding.connectionId());
        boolean first = !effects.exists(request.account(), notice);
        if (first) {
            write(
                    draft.notice(notice, request.opened().plus(NOTICE_DEADLINE), marker(notice)),
                    lane(request.account(), binding.connectionId()),
                    Duration.ZERO);
        }
        String receiptKey = receiptKey(request.id());
        NewEffect receipt = draft.effect(receiptKey, EffectKind.RECEIPT, null, request.deadline(), marker(receiptKey));
        if (!first) {
            write(receipt, receipt.key(), RECEIPT_DELAY);
        } else if (effects.insert(receipt) == 1) {
            var _ = effects.suppress(receipt.id(), request.account());
        }
    }

    /**
     * The terminal effect of a settled question: an answer, the app pointer or the fixed failure, pinned to the version
     * and the delivery generation that the commit read under the request lock. A Stop, a delete and a superseded or
     * expired request write none: their fence already ends every unsent effect. It also suppresses the receipt when its
     * action has not started; one that runs is refused by the wire proof against the settled request.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void settled(MentorRequest request, MentorRequest.State state, @Nullable UUID basis) {
        @Nullable
        EffectKind kind = switch (state) {
            case ANSWERED -> EffectKind.ANSWER;
            case CONTINUED -> EffectKind.CONTINUATION;
            case FAILED -> EffectKind.TERMINAL_FAILURE;
            case OPEN, RUNNING, STOPPED, SUPERSEDED, EXPIRED -> null;
        };
        long account = Objects.requireNonNull(request.getAccountId());
        // Only an opened question has a receipt; the route lives there.
        @Nullable
        Receipt receipt = effects.receipt(account, receiptKey(request.getId())).orElse(null);
        if (kind == null || receipt == null) return;
        if (receipt.getOutcome() == null && unsent(receipt, receiptKey(request.getId()))) {
            var _ = effects.suppress(receipt.getId(), account);
        }
        Route route = new Route(
                Transport.valueOf(receipt.getTransport()),
                receipt.getRouteTeam(),
                receipt.getRouteChannel(),
                receipt.getRouteOutboundParent(),
                receipt.getRouteSourceTs(),
                receipt.getWorkspaceId(),
                receipt.getRouteConnection(),
                receipt.getRouteLinkedAccount(),
                receipt.getRouteNativeAsker());
        String key = terminalKey(request.getId());
        NewEffect terminal = Draft.settled(request, route).effect(key, kind, basis, request.getDeadline(), marker(key));
        write(terminal, lane(account, receipt.getRouteConnection()), Duration.ZERO);
    }

    /** HMAC-SHA256 of the key under the instance's key, so a restore derives the same marker and never a new one. */
    private String marker(String key) {
        return secrets.mac(MARKER_PURPOSE, key);
    }

    /** An action that is still waiting and has never run may be withdrawn; one that ran may have written. */
    private boolean unsent(Receipt receipt, String key) {
        if (receipt.getActionId() == null) return true;
        @Nullable
        LaneAction lane = actions.byKeys(receipt.getWorkspaceId(), List.of(key)).get(key);
        return lane != null && lane.state() == ActionState.ADMITTED && lane.attempts() == 0 && !lane.rereading();
    }

    private void write(NewEffect effect, String lane, Duration delay) {
        if (effects.insert(effect) != 1) return;
        var request = new ActionRequest(
                ActionKind.MENTOR_EFFECT,
                effect.workspace(),
                lane,
                effect.key(),
                JsonNodeFactory.instance
                        .objectNode()
                        .put("effectId", effect.id().toString()),
                effect.account(),
                MAX_ATTEMPTS,
                effect.deadline(),
                null);
        Optional<UUID> enqueued = actions.enqueueNew(request, delay);
        if (enqueued.isEmpty()) {
            // Only a notice's key repeats: an erasure deleted the person's notice, and its ended action outlived it.
            // That action's lock is taken after the runtime rows, but its proof needs the erased notice, so no
            // executor that holds it waits on this transaction. A live action keeps the key; the intake fails for a
            // retry.
            actions.forgetEnded(effect.workspace(), List.of(effect.key()));
            enqueued = actions.enqueueNew(request, delay);
        }
        UUID action = enqueued.orElseThrow(
                () -> new IllegalStateException("The effect key " + effect.key() + " has a live action"));
        if (effects.attachAction(effect.id(), effect.account(), action) != 1) {
            throw new IllegalStateException("The effect " + effect.id() + " did not take its action");
        }
    }

    /**
     * The notice and every terminal effect of a person on a binding share one lane, so the notice is sent before the
     * answer that needs it. A receipt has its own lane: its delay must not hold an answer back.
     */
    private static String lane(long account, long binding) {
        return "mentor-effect:" + binding + ":" + account;
    }

    /** What every effect of one request repeats: its owner, audience, scope stamp, route and the pinned version. */
    private record Draft(
            long account,
            Route route,
            @Nullable UUID request,
            int version,
            long deliveryGeneration,
            String audienceTransport,
            @Nullable Long audienceConnection,
            String audienceContainer,
            @Nullable String audienceThreadRoot,
            long accountGeneration,
            long readerEpoch,
            long consentEpoch,
            String authority,
            @Nullable Long scopeWorkspace,
            @Nullable Long scopeWorkspaceGeneration,
            @Nullable Long scopeBinding,
            @Nullable Long scopeBindingGeneration,
            @Nullable String scopeNativeActor) {

        /** A new request is at version 1 and has never been fenced. */
        static Draft opened(OpenedRequest r, Route route) {
            return new Draft(
                    r.account(),
                    route,
                    r.id(),
                    1,
                    0L,
                    r.transport(),
                    r.connection(),
                    r.container(),
                    r.threadRoot(),
                    r.accountGeneration(),
                    r.readerEpoch(),
                    r.consentEpoch(),
                    r.authority(),
                    r.workspace(),
                    r.workspaceGeneration(),
                    r.binding(),
                    r.bindingGeneration(),
                    r.actor());
        }

        /** The request as the commit read it under its lock. */
        static Draft settled(MentorRequest r, Route route) {
            return new Draft(
                    Objects.requireNonNull(r.getAccountId()),
                    route,
                    r.getId(),
                    r.getVersion(),
                    r.getDeliveryGeneration(),
                    Objects.requireNonNull(r.getAudienceTransport()).name(),
                    r.getAudienceConnectionId(),
                    Objects.requireNonNull(r.getAudienceContainerId()),
                    r.getAudienceThreadRoot(),
                    Objects.requireNonNull(r.getScopeAccountGeneration()),
                    Objects.requireNonNull(r.getScopeReaderEpoch()),
                    Objects.requireNonNull(r.getScopeConsentEpoch()),
                    Objects.requireNonNull(r.getScopeAuthority()),
                    r.getScopeWorkspaceId(),
                    r.getScopeWorkspaceGeneration(),
                    r.getScopeBindingId(),
                    r.getScopeBindingGeneration(),
                    r.getScopeNativeActorId());
        }

        /** A notice is the person's on the binding: no request, version or delivery generation. */
        NewEffect notice(String key, Instant deadline, String marker) {
            return build(key, EffectKind.RETENTION_NOTICE, null, null, null, null, deadline, marker);
        }

        NewEffect effect(String key, EffectKind kind, @Nullable UUID basis, Instant deadline, String marker) {
            return build(key, kind, request, version, deliveryGeneration, basis, deadline, marker);
        }

        private NewEffect build(
                String key,
                EffectKind kind,
                @Nullable UUID requestId,
                @Nullable Integer requestVersion,
                @Nullable Long generation,
                @Nullable UUID basis,
                Instant deadline,
                String marker) {
            return new NewEffect(
                    UUID.randomUUID(),
                    account,
                    route.workspaceId(),
                    requestId,
                    requestVersion,
                    key,
                    kind.name(),
                    audienceTransport,
                    audienceConnection,
                    audienceContainer,
                    audienceThreadRoot,
                    route.transport().name(),
                    route.teamId(),
                    route.channelId(),
                    route.outboundParent(),
                    route.sourceTs(),
                    route.connectionId(),
                    route.linkedAccountId(),
                    route.nativeAskerId(),
                    route.fingerprint(),
                    accountGeneration,
                    readerEpoch,
                    consentEpoch,
                    authority,
                    scopeWorkspace,
                    scopeWorkspaceGeneration,
                    scopeBinding,
                    scopeBindingGeneration,
                    scopeNativeActor,
                    basis,
                    deadline,
                    marker,
                    generation);
        }
    }
}
