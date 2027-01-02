package de.tum.cit.aet.hephaestus.context.commands.spi;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionState;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionHandler.Location;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ActionInput;
import de.tum.cit.aet.hephaestus.context.connections.integrations.EventRouter.Finding;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.Operation;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Integration.State;
import de.tum.cit.aet.hephaestus.context.connections.integrations.MessageId;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Observation.Cause;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Principal;
import de.tum.cit.aet.hephaestus.platform.persistence.events.ContentFree;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** Actions that a session can offer, authorize and queue for delivery. */
public interface IntegrationActions {
    String PERSONAL = "personal";

    /** The owner of a session or Review checks the claim, access, audience and personal consent under lock. */
    interface Authority {
        String name();

        /** Read any live evidence before the transaction that calls hold. */
        default Optional<ScopedValue.Carrier> prepare(Source source) {
            return Optional.empty();
        }

        boolean hold(Source source);

        /** False once a turn has ended, including cancellation, refusal, expiry and loss of its lease. */
        boolean answering(Source source);
    }

    record Source(
            Principal owner,
            Cause cause,
            String authority,
            String decision,
            @Nullable String item,
            Optional<String> thread,
            @Nullable State seen,
            String action,
            String key,
            boolean undo,
            List<Set<Finding>> findings,
            @Nullable Long targetAccount) {
        public Source(
                Principal owner,
                Cause cause,
                String authority,
                String decision,
                String item,
                Optional<String> thread,
                State seen,
                String action,
                String key,
                boolean undo,
                List<Set<Finding>> findings) {
            this(owner, cause, authority, decision, item, thread, seen, action, key, undo, findings, null);
        }

        public Source {
            findings = findings.stream().map(Set::copyOf).toList();
            if (owner.workspace() != cause.receiver().workspaceId()
                    || owner.connection() != cause.receiver().connectionId()
                    || cause.run().isPresent())
                throw new IllegalArgumentException("Only a live decision of this connection can write");
            if (decision.isBlank() || key.isBlank() || findings.isEmpty())
                throw new IllegalArgumentException("A delivery needs a decision, a key and at least one part");
            if (targetAccount != null) {
                if (targetAccount <= 0
                        || !PERSONAL.equals(authority)
                        || item != null
                        || seen != null
                        || thread.isPresent()
                        || undo
                        || !key.equals(decision)
                        || findings.size() != 1)
                    throw new IllegalArgumentException("A personal delivery needs one account and one receipt");
            } else {
                long work = Long.parseLong(Objects.requireNonNull(item));
                if (work <= 0 || !Long.toString(work).equals(item) || seen == null || PERSONAL.equals(authority))
                    throw new IllegalArgumentException("An item delivery needs the observed item");
            }
        }

        public String requireItem() {
            return Objects.requireNonNull(item);
        }

        public State requireState() {
            return Objects.requireNonNull(seen);
        }

        public Source withdrawal() {
            return new Source(
                    owner,
                    cause,
                    authority,
                    decision,
                    requireItem(),
                    thread,
                    requireState(),
                    action,
                    key,
                    true,
                    findings);
        }

        public String id(boolean removal) {
            return id(removal, key);
        }

        public String id(boolean removal, String value) {
            if (targetAccount != null)
                return "integration:" + owner.workspace() + ":personal:" + targetAccount + ":" + decision;
            return "integration:" + owner.workspace() + ":" + owner.connection() + ":" + (removal ? "undo:" : "do:")
                    + value;
        }
    }

    record Changed(Source source, Optional<State> current) {}

    /** @param reach where else than in its thread a reply can be shown */
    record Offered(
            String name, Operation operation, String instructions, boolean reversible, Set<ActionInput.Reach> reach) {
        public Offered(String name, Operation operation, String instructions, boolean reversible) {
            this(name, operation, instructions, reversible, Set.of());
        }
    }

    record Original(Source source, Location location, Set<Finding> findings) {}

    record Own(String key, String name, Instant at, Optional<String> thread, String text) {}

    record Settling(
            long workspaceId,
            @ContentFree String authority,
            @ContentFree String decision) {}

    record Settled(
            long workspaceId,
            @ContentFree String authority,
            @ContentFree String decision,
            ActionState state,
            ActionStopReason reason,
            @ContentFree Optional<String> nativeId) {}

    List<Offered> available(ConnectionClient client);

    Optional<String> reaction(Principal owner);

    boolean installed(String provider);

    Optional<State> current(ConnectionClient client, String item, Optional<String> thread);

    List<String> comments(long workspaceId, List<Long> itemIds);

    Optional<Original> confirmedMessage(Principal owner, String item, String editName, String key);

    List<Own> own(ConnectionClient client, String item, String editName, State seen);

    Optional<String> preview(ConnectionClient client, Original original, State seen);

    Set<Finding> findings(long workspaceId, long connectionId, String item, MessageId message);

    UUID enqueue(
            Source source,
            ActionInput input,
            @Nullable Long account,
            @Nullable PersonIdentity recipient,
            Instant expiresAt);

    /** The messages of sessions on this item that their tool can remove, by the id in the tool. It can list one that is gone. */
    Set<String> removable(long workspaceId, String item);

    /**
     * Takes back one message of a session, also when its item has another version or other readers now. After a removal
     * that did not end well, it tries again.
     *
     * @param nativeId the id of the message in the tool
     * @param decision the saved removal, which hears how it ends
     */
    TakeBack takeBack(long workspaceId, String item, String nativeId, String decision, Instant now);

    enum TakeBack {
        QUEUED,
        /** An earlier removal is confirmed. */
        GONE,
        /** The tool has no way to remove it. */
        IMPOSSIBLE
    }

    void startMessage(long workspace, long account, UUID receipt, String text, Instant at);

    void acknowledge(
            Source source,
            ActionInput.React input,
            @Nullable Long account,
            @Nullable PersonIdentity recipient,
            Instant expiresAt);
}
