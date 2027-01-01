package de.tum.cit.aet.hephaestus.connections.integrations;

import java.util.concurrent.atomic.AtomicBoolean;

import de.tum.cit.aet.hephaestus.connections.contract.ProviderWriteGuard;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;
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
        public <Q, R> R sendAtTransport(Change<Q, R> operation, Function<ProviderWriteGuard, Q> request) {
            begin(operation);
            var checked = new AtomicBoolean();
            Q input = request.apply(name -> {
                checkActive();
                if (!operation.operation().equals(name) || !checked.compareAndSet(false, true))
                    throw new SecurityException("The transport tried a different or repeated write");
                guard.requireAllowed(name);
            });
            R result = operation.send(super.bound, input);
            if (!checked.get()) throw new IllegalStateException("The transport skipped the write check");
            return result;
        }

        public <Q, R> R send(Change<Q, R> operation, Q request) {
            begin(operation);
            guard.requireAllowed(operation.operation());
            return operation.send(super.bound, request);
        }
    }
}
