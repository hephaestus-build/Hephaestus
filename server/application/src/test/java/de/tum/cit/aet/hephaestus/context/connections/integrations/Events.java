package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import javax.crypto.Mac;
import javax.crypto.SecretKey;

/** A provider declares its signature scheme. The framework verifies and decodes each delivery. */
public final class Events {
    private Events() {}

    public record HmacSha256(String signatureHeader, String deliveryHeader) {}

    public interface EventAdmission<E> {
        Admission<E> decide(Receiver receiver, E body);
    }

    public sealed interface Admission<E> {
        record Store<E>() implements Admission<E> {}

        record Reduced<E>(E body) implements Admission<E> {}

        record Discard<E>() implements Admission<E> {}
    }

    /** The receiver is bound by the endpoint or by the authenticated stream, never by a payload field. */
    record Delivery<E>(Receiver receiver, String id, E body) {
        Delivery {
            if (id.isBlank()) throw new IllegalArgumentException("Empty delivery ID");
            Objects.requireNonNull(body);
        }
    }

    interface Transaction {
        void commit(Runnable change);
    }

    record Inbox<E>(Transaction transaction, Optional<EventAdmission<E>> admission, Consumer<Delivery<E>> store) {
        void webhook(
                Receiver receiver,
                HmacSha256 scheme,
                SecretKey key,
                Map<String, String> headers,
                byte[] request,
                Function<byte[], E> decode) {
            var bytes = request.clone();
            var signature = headers.get(scheme.signatureHeader());
            var id = headers.get(scheme.deliveryHeader());
            if (id == null || signature == null || signature.length() != 64)
                throw new SecurityException("Missing delivery ID or signature");
            try {
                var mac = Mac.getInstance("HmacSHA256");
                mac.init(key);
                if (!MessageDigest.isEqual(mac.doFinal(bytes), HexFormat.of().parseHex(signature)))
                    throw new SecurityException("Invalid webhook signature");
            } catch (GeneralSecurityException | IllegalArgumentException invalid) {
                throw new SecurityException("Cannot verify webhook", invalid);
            }
            admit(receiver, id, decode.apply(bytes));
        }

        void fromAuthenticatedStream(Receiver receiver, String delivery, E body) {
            admit(receiver, delivery, body);
        }

        private void admit(Receiver receiver, String id, E body) {
            transaction.commit(() -> {
                var decision = admission
                        .map(rule -> Objects.requireNonNull(rule.decide(receiver, body)))
                        .orElseGet(Admission.Store::new);
                switch (decision) {
                    case Admission.Store<E> ignored -> store.accept(new Delivery<>(receiver, id, body));
                    case Admission.Reduced<E> reduced -> store.accept(new Delivery<>(receiver, id, reduced.body()));
                    case Admission.Discard<E> ignored -> {}
                }
            });
        }
    }

    public interface EventHandler<E> {
        void handle(Event<E> event, EventSteps steps);
    }

    public static final class Event<E> {
        private final Delivery<E> delivery;
        private final ConnectionClient client;

        private Event(Delivery<E> delivery, ConnectionClient client) {
            this.delivery = delivery;
            this.client = client;
        }

        public E body() {
            return delivery.body();
        }

        public ConnectionClient client() {
            return client;
        }
    }

    record Receipt(Receiver receiver, String delivery, String step) {}

    interface Receipts {
        boolean claim(Receipt receipt);
    }

    static <E> void dispatch(
            Delivery<E> delivery,
            ConnectionClient client,
            Transaction transaction,
            Receipts receipts,
            EventHandler<E> handler) {
        if (!delivery.receiver().equals(client.receiver())) throw new SecurityException("Wrong receiving connection");
        var steps = new EventSteps(delivery, transaction, receipts);
        try {
            handler.handle(new Event<>(delivery, client), steps);
        } finally {
            steps.open = false;
        }
    }

    /** An event mutation must take the step of its current receipt transaction. */
    public static final class Step {
        private final Thread owner = Thread.currentThread();
        private boolean open = true;

        private Step() {}

        public void requireActive() {
            if (!open || owner != Thread.currentThread()) throw new IllegalStateException("Event step ended");
        }
    }

    public static final class EventSteps {
        private final Delivery<?> delivery;
        private final Transaction transaction;
        private final Receipts receipts;
        private final Thread owner = Thread.currentThread();
        private boolean open = true;

        private EventSteps(Delivery<?> delivery, Transaction transaction, Receipts receipts) {
            this.delivery = delivery;
            this.transaction = transaction;
            this.receipts = receipts;
        }

        public void write(String name, Consumer<Step> change) {
            if (!open || owner != Thread.currentThread()) throw new IllegalStateException("Delivery ended");
            transaction.commit(() -> {
                if (!receipts.claim(new Receipt(delivery.receiver(), delivery.id(), name))) return;
                var step = new Step();
                try {
                    change.accept(step);
                } finally {
                    step.open = false;
                }
            });
        }
    }
}
