package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.context.connections.contract.ProviderWriteGuard;
import java.time.Duration;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.modulith.NamedInterface;

/** Bind the permitted operation before dispatch. HTTP POST alone says nothing about write authority. */
@NamedInterface(name = "integrations", propagate = false)
public final class Requests {
    private Requests() {}

    @NamedInterface(name = "integrations", propagate = false)
    public static final class Read<Q, R> {
        private final String operation;

        public Read(String operation) {
            if (operation.isBlank()) throw new IllegalArgumentException("An operation needs a name");
            this.operation = operation;
        }

        public String operation() {
            return operation;
        }

        R send(Transport transport, Q request) {
            return transport.read(this, request);
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    public static final class Change<Q, R> {
        private final String operation;

        public Change(String operation) {
            if (operation.isBlank()) throw new IllegalArgumentException("An operation needs a name");
            this.operation = operation;
        }

        public String operation() {
            return operation;
        }

        R send(Transport transport, Q request) {
            return transport.change(this, request);
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    public record Receiver(long workspaceId, long connectionId) {}

    @NamedInterface(name = "integrations", propagate = false)
    public record Principal(
            long workspace, long connection, long server, String integration, String team, String account) {}

    @NamedInterface(name = "spi", propagate = false)
    public interface Transport {
        Principal principal();

        <Q, R> R read(Read<Q, R> operation, Q request);

        <Q, R> R change(Change<Q, R> operation, Q request);
    }

    /** The transport owns the origin, authentication, rate limit, deadline and timer. */
    @NamedInterface(name = "integrations", propagate = false)
    public abstract static sealed class ReadClient permits ConnectionClient, ActionClient {
        private final Transport bound;
        private final Set<Read<?, ?>> operations;

        private ReadClient(Transport bound, Set<Read<?, ?>> operations) {
            this.operations = Set.copyOf(operations);
            this.bound = Objects.requireNonNull(bound);
        }

        public final Principal principal() {
            return bound.principal();
        }

        void checkActive() {}

        public final <Q, R> R send(Read<Q, R> operation, Q request) {
            checkActive();
            if (!operations.contains(operation)) throw new IllegalArgumentException("Unregistered read");
            return operation.send(bound, request);
        }
    }

    /** Sync and find receive this final type. A client with write authority cannot be passed in its place. */
    @NamedInterface(name = "integrations", propagate = false)
    public static final class ConnectionClient extends ReadClient {
        private final Requests.Receiver receiver;

        public ConnectionClient(Requests.Receiver receiver, Transport bound, Set<Read<?, ?>> operations) {
            super(bound, operations);
            if (receiver.workspaceId() != bound.principal().workspace()
                    || receiver.connectionId() != bound.principal().connection())
                throw new SecurityException("Wrong workspace or connection");
            this.receiver = receiver;
        }

        public Requests.Receiver receiver() {
            return receiver;
        }
    }

    static <R> R attempt(
            ConnectionClient client,
            Set<Change<?, ?>> changes,
            ProviderWriteGuard guard,
            Function<ActionClient, R> operation) {
        ReadClient authorized = client;
        var writer = new ActionClient(authorized.bound, authorized.operations, changes, guard);
        try {
            return operation.apply(writer);
        } finally {
            writer.active = false;
        }
    }

    /** Send once, without following a redirect. Ask the guard immediately before the request leaves. */
    public interface RestWrite {
        <T> ResponseEntity<T> send(
                Duration longest,
                ProviderWriteGuard guard,
                String operation,
                HttpMethod method,
                @Nullable Object payload,
                Class<T> body,
                String uri,
                Object... variables);
    }

    /** Only an active delivery can supply the guard for this operation. */
    @NamedInterface(name = "integrations", propagate = false)
    public static final class WritePermit {
        private final ActionClient owner;
        private final Change<?, ?> operation;
        private boolean atTransport;
        private boolean sent;
        private boolean checked;

        private WritePermit(ActionClient owner, Change<?, ?> operation) {
            this.owner = owner;
            this.operation = operation;
        }

        public <T> ResponseEntity<T> send(
                RestWrite transport,
                Duration longest,
                Change<?, ?> change,
                HttpMethod method,
                @Nullable Object payload,
                Class<T> body,
                String uri) {
            begin(change);
            return transport.send(longest, this::requireAllowed, operation.operation(), method, payload, body, uri);
        }

        /** The provider SDK checks the exact change just before it sends its request. */
        public void admit(Change<?, ?> change) {
            begin(change);
            requireAllowed(change.operation());
        }

        private void begin(Change<?, ?> change) {
            owner.checkActive();
            if (!atTransport || change != operation || sent)
                throw new SecurityException("The transport tried a different or repeated write");
            sent = true;
        }

        private void requireAllowed(String name) {
            owner.checkActive();
            if (!atTransport || !operation.operation().equals(name) || checked)
                throw new SecurityException("The transport tried a different or repeated write");
            checked = true;
            owner.guard.requireAllowed(name);
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    public static final class ActionClient extends ReadClient {
        private final Thread owner = Thread.currentThread();
        private boolean active = true;
        private final ProviderWriteGuard guard;
        private boolean sent;
        private final Set<Change<?, ?>> changes;

        private ActionClient(
                Transport bound, Set<Read<?, ?>> operations, Set<Change<?, ?>> changes, ProviderWriteGuard guard) {
            super(bound, operations);
            this.changes = Set.copyOf(changes);
            this.guard = guard;
        }

        @Override
        void checkActive() {
            if (!active || owner != Thread.currentThread()) throw new IllegalStateException("Action attempt ended");
        }

        private void begin(Change<?, ?> operation) {
            checkActive();
            if (!changes.contains(operation)) throw new IllegalArgumentException("Unregistered change");
            if (sent) throw new IllegalStateException("A second write needs its own delivery");
            sent = true;
        }

        /** A transport that prepares the HTTP request itself asks immediately before the write leaves. */
        public <Q, R> R sendAtTransport(Change<Q, R> operation, Function<WritePermit, Q> request) {
            begin(operation);
            var permit = new WritePermit(this, operation);
            Q input = request.apply(permit);
            permit.atTransport = true;
            try {
                R result = operation.send(super.bound, input);
                if (!permit.checked) throw new IllegalStateException("The transport skipped the write check");
                return result;
            } finally {
                permit.atTransport = false;
            }
        }

        public <Q, R> R send(Change<Q, R> operation, Q request) {
            begin(operation);
            guard.requireAllowed(operation.operation());
            return operation.send(super.bound, request);
        }
    }
}
