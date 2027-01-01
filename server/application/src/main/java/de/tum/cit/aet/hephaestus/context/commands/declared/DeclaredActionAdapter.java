package de.tum.cit.aet.hephaestus.context.commands.declared;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionAdapter;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionCheck;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionEnded;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionKind;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionRef;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionResult;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.context.commands.action.CheckResult;
import de.tum.cit.aet.hephaestus.context.commands.action.InactiveWorkspace;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Account;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Asked;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionDeclaration.Proof;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer.Allowed;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer.Call;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer.Found;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer.Performed;
import de.tum.cit.aet.hephaestus.context.commands.declared.ActionPerformer.Target;
import de.tum.cit.aet.hephaestus.context.commands.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionLocks;
import de.tum.cit.aet.hephaestus.platform.egress.SilentModeQuery;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.BooleanSupplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Carries out one declared action name through the outbox, for every tool that declares it. The outbox saved the intent
 * before this runs, gives the attempt its lease and its fence, and settles the outcome. This adapter asks the workspace
 * setting and the tool again, calls the performer of the declaration once behind the fence, and finds an earlier write
 * by the declared proof. It names no tool and no action.
 */
final class DeclaredActionAdapter implements ActionAdapter {
    private static final Logger log = LoggerFactory.getLogger(DeclaredActionAdapter.class);
    private static final Duration REREAD = Duration.ofMinutes(1);
    /** The outbox row holds no longer reference. */
    private static final int MAX_OUTBOX_REF = 998;

    private static final String EGRESS_OPERATION = "declared-action";

    /**
     * What the outbox row of a proposed action holds until its end.
     *
     * @param key the key under which the action was proposed
     * @param inputs the declared inputs by name, each as text
     * @param records the signed provenance record of each text in the inputs, made once, when the action was proposed
     * @param serverAsked the server asked for the action, for example to take a text back for an erasure. The setting
     *     of the workspace says what a session may propose, so it does not stop such an action
     */
    record Payload(
            String key,
            String tool,
            long connectionId,
            String itemKind,
            String item,
            Account as,
            @Nullable Long personAccountId,
            JsonNode inputs,
            Map<String, String> records,
            boolean serverAsked) {}

    private final ActionKind kind;
    private final DeclaredActionCatalog catalog;
    private final ActionSettings settings;
    private final ToolActionStore store;
    private final ConnectionLocks connections;
    private final OutboundEgressGuard egress;
    private final SilentModeQuery silentMode;
    private final ObjectMapper mapper;

    DeclaredActionAdapter(
            ActionKind kind,
            DeclaredActionCatalog catalog,
            ActionSettings settings,
            ToolActionStore store,
            ConnectionLocks connections,
            OutboundEgressGuard egress,
            SilentModeQuery silentMode,
            ObjectMapper mapper) {
        this.kind = kind;
        this.catalog = catalog;
        this.settings = settings;
        this.store = store;
        this.connections = connections;
        this.egress = egress;
        this.silentMode = silentMode;
        this.mapper = mapper;
    }

    @Override
    public ActionKind kind() {
        return kind;
    }

    @Override
    public ActionResult execute(ActionAttempt attempt) {
        long workspaceId = Objects.requireNonNull(attempt.workspaceId());
        Payload payload = mapper.treeToValue(attempt.payload(), Payload.class);
        var declared = catalog.find(payload.tool(), kind.name()).orElse(null);
        if (declared == null || !(declared.declaration().asked() instanceof Asked.BySession session))
            return refuse(workspaceId, payload, "This release does not declare the action for the tool.");
        ActionDeclaration declaration = declared.declaration();
        ActionPerformer performer = session.performer();
        Call call = call(workspaceId, payload, attempt.deliveryKey());
        boolean readable = !(declaration.proof() instanceof Proof.None);
        // The lookup of an earlier write can have to delete what it prepared, so it waits until deliveries go again.
        if (attempt.writeStarted() && !egress.deliveryAllowed(EGRESS_OPERATION)) return new ActionResult.Defer(REREAD);
        if (readable && (attempt.writeStarted() || attempt.lookFirst())) {
            switch (find(performer, call)) {
                case Found.Present present -> {
                    return done(workspaceId, payload, present.nativeId());
                }
                case Found.Absent _ -> {
                    if (attempt.writeStarted()) return new ActionResult.Absent(REREAD, true);
                }
                case Found.Unknown _ -> {
                    if (attempt.writeStarted()) return new ActionResult.Reread(REREAD);
                }
            }
        }
        // The setting and the tool are asked again now: both can have changed since the action was offered.
        if (!payload.serverAsked() && !settings.enabled(workspaceId, declared.tool(), declaration))
            return refuse(workspaceId, payload, "The workspace switched the action off.");
        if (performer.allowed(call.target(), call.as()) instanceof Allowed.No no)
            return refuse(workspaceId, payload, no.reason());
        if (!egress.deliveryAllowed(EGRESS_OPERATION)) {
            // What Silent Mode holds back is not sent later. A text that the server takes back still has to go, and a
            // restore ends by itself, so both wait.
            return payload.serverAsked() || !silentMode.isSilentModeEngaged()
                    ? new ActionResult.Defer(REREAD)
                    : new ActionResult.Cancelled(ActionStopReason.SILENCED);
        }
        try {
            if (!prepared(workspaceId, payload, () -> attempt.fence().beginWrite()))
                return new ActionResult.Abandoned();
        } catch (DataAccessException failed) {
            undecided(failed);
            return new ActionResult.Retry(REREAD);
        } catch (RuntimeException e) {
            // Nobody decided, for example because the workspace changes now. The performer was not called.
            undecided(e);
            return new ActionResult.NotWritten(REREAD);
        }
        Performed performed;
        try {
            performed = performer.perform(call, () -> mayPublish(workspaceId, payload, attempt));
        } catch (RuntimeException e) {
            // The call may have reached the tool, so the attempt does not say that nothing was written.
            log.warn(
                    "A declared action broke off: kind={}, exception={}",
                    kind,
                    e.getClass().getName());
            performed = new Performed.Unknown();
        }
        return switch (performed) {
            case Performed.Done done -> done(workspaceId, payload, done.nativeId());
            case Performed.Refused refused -> {
                store.note(workspaceId, payload.key(), refused.reason());
                yield new ActionResult.Failed(ActionStopReason.REJECTED);
            }
            case Performed.NotWanted notWanted -> refuse(workspaceId, payload, notWanted.reason());
            case Performed.NotNow notNow -> new ActionResult.NotWritten(notNow.after());
            case Performed.Again again -> {
                store.note(workspaceId, payload.key(), again.reason());
                yield new ActionResult.Retry(again.after());
            }
            case Performed.Unknown _ ->
                readable
                        ? new ActionResult.Reread(REREAD)
                        : new ActionResult.Uncertain(ActionStopReason.WRITE_UNCONFIRMED);
        };
    }

    /** A question that breaks off is a no for now: the performer takes its texts back, and a later attempt asks again. */
    private boolean mayPublish(long workspaceId, Payload payload, ActionAttempt attempt) {
        try {
            return prepared(
                    workspaceId,
                    payload,
                    () -> store.mayPublish(workspaceId, payload.key())
                            && attempt.fence().beginWrite());
        } catch (RuntimeException e) {
            undecided(e);
            return false;
        }
    }

    private boolean prepared(long workspaceId, Payload payload, BooleanSupplier fence) {
        var scope = store.prepare(workspaceId, payload.key());
        return scope.isPresent() ? scope.get().call(fence::getAsBoolean) : fence.getAsBoolean();
    }

    private void undecided(RuntimeException e) {
        log.warn(
                "Nobody could decide whether a declared action may start: kind={}, exception={}",
                kind,
                e.getClass().getName());
    }

    private ActionResult done(long workspaceId, Payload payload, String nativeId) {
        return new ActionResult.Done(outboxRef(workspaceId, payload, nativeId));
    }

    /** What the outbox row keeps of the native id. The own row of the action keeps one that is too long for it. */
    private @Nullable String outboxRef(long workspaceId, Payload payload, String nativeId) {
        if (nativeId.length() <= MAX_OUTBOX_REF) return nativeId;
        store.wrote(workspaceId, payload.key(), nativeId);
        return null;
    }

    /** Ends an action of which nothing was written, and keeps why. */
    private ActionResult refuse(long workspaceId, Payload payload, String reason) {
        store.note(workspaceId, payload.key(), reason);
        return new ActionResult.Cancelled(ActionStopReason.WITHDRAWN);
    }

    private static Found find(ActionPerformer performer, Call call) {
        try {
            return performer.find(call);
        } catch (RuntimeException e) {
            log.warn(
                    "The lookup of a declared action broke off: exception={}",
                    e.getClass().getName());
            return new Found.Unknown();
        }
    }

    private static Call call(long workspaceId, Payload payload, String deliveryKey) {
        Map<String, String> inputs = new LinkedHashMap<>();
        payload.inputs()
                .properties()
                .forEach(input -> inputs.put(input.getKey(), input.getValue().asString()));
        return new Call(
                new Target(workspaceId, payload.connectionId(), payload.itemKind(), payload.item()),
                deliveryKey,
                payload.as(),
                payload.personAccountId(),
                inputs,
                payload.records());
    }

    /**
     * A session's action for a workspace that is not active is not sent, and a later resume does not send it. A text that
     * the server takes back still has to go, so it waits.
     */
    @Override
    public InactiveWorkspace whileInactive(String idempotencyKey, JsonNode payload) {
        return mapper.treeToValue(payload, Payload.class).serverAsked()
                ? InactiveWorkspace.WAITS
                : InactiveWorkspace.WITHHELD;
    }

    /**
     * The owner of the sessions ({@link ActionGate}), the row of the proposed action and the connection of the target
     * decide, in this order of their locks. A disconnect ends the connection and an
     * erasure removes the row, and then the action is withdrawn. The connection stays held until the start of the write
     * commits. An attempt whose write may have started only reads back, so it runs in any case.
     */
    @Override
    public boolean sourceIsCurrent(@Nullable Long workspaceId, JsonNode payload, boolean writeStarted) {
        if (writeStarted) return true;
        long workspace = Objects.requireNonNull(workspaceId);
        Payload action = mapper.treeToValue(payload, Payload.class);
        return store.mayStart(workspace, action.key()) && connections.shareActive(workspace, action.connectionId());
    }

    @Override
    public CheckResult check(ActionCheck check) {
        Payload payload = ActionCheck.decode(() -> mapper.treeToValue(check.payload(), Payload.class));
        var declared = catalog.find(payload.tool(), kind.name()).orElse(null);
        if (declared == null || !(declared.declaration().asked() instanceof Asked.BySession session))
            return new CheckResult.Unprovable("not-declared");
        long workspaceId = Objects.requireNonNull(check.workspaceId());
        Call call = call(workspaceId, payload, check.deliveryKey());
        return switch (find(session.performer(), call)) {
            case Found.Present present -> new CheckResult.Found(outboxRef(workspaceId, payload, present.nativeId()));
            case Found.Absent _ ->
                check.mayHaveWritten() && !declared.declaration().proof().absenceProvable()
                        ? new CheckResult.Unprovable("not-found-after-write")
                        : new CheckResult.Absent();
            case Found.Unknown _ -> new CheckResult.Unknown();
        };
    }

    @Override
    public void holdOwner(ActionRef action) {
        long workspaceId = Objects.requireNonNull(action.workspaceId());
        store.hold(workspaceId, key(workspaceId, action.idempotencyKey()));
    }

    @Override
    public void ended(ActionEnded ended) {
        ActionOutcome outcome = switch (ended.state()) {
            case DONE -> ActionOutcome.CONFIRMED;
            case FAILED -> ActionOutcome.FAILED;
            case UNCERTAIN -> ActionOutcome.UNCERTAIN;
            case CANCELLED -> ActionOutcome.NOT_ATTEMPTED;
            case ADMITTED, EXECUTING -> throw new IllegalStateException("The action has not ended");
        };
        long workspaceId = Objects.requireNonNull(ended.workspaceId());
        store.end(
                workspaceId,
                key(workspaceId, ended.idempotencyKey()),
                outcome,
                ended.readbackRef(),
                words(ended.reason()));
    }

    /**
     * The key of the outbox row. An action key is unique in its workspace and an outbox key on the whole server, so the
     * outbox key names the workspace.
     */
    static String idempotencyKey(long workspaceId, String key) {
        return "act:" + workspaceId + ":" + key;
    }

    private static String key(long workspaceId, String idempotencyKey) {
        return idempotencyKey.substring(idempotencyKey(workspaceId, "").length());
    }

    /** Why an action ended without a confirmed outcome, when no attempt said more. */
    private static String words(ActionStopReason reason) {
        return switch (reason) {
            case COMPLETED -> "The tool confirmed the action.";
            case REJECTED -> "The tool refused the action.";
            case RECIPIENT_UNAVAILABLE -> "The target of the action is not there.";
            case NOT_CONFIGURED -> "The tool is not set up for the action.";
            case WITHDRAWN, SUPERSEDED -> "The action was no longer allowed or wanted.";
            case WORKSPACE_INACTIVE -> "The workspace is not active.";
            case SILENCED -> "Silent mode held the action back.";
            case ATTEMPTS_EXHAUSTED -> "The tool did not take the action in any attempt.";
            case EXPIRED, RESTORE_HELD -> "The action was no longer timely.";
            case ABSENT -> "The action is not in the tool.";
            case WRITE_UNCONFIRMED, LEASE_LOST_AFTER_WRITE, RESTORE_UNPROVEN ->
                "The action may have reached the tool, and nobody could prove its outcome.";
        };
    }
}
