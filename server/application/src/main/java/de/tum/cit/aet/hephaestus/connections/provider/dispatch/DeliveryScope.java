package de.tum.cit.aet.hephaestus.connections.provider.dispatch;

import de.tum.cit.aet.hephaestus.connections.provider.DeliveryInbox;
import java.time.Instant;

/** Only Connections binds a delivery. Handlers can read it through the event interface. */
public final class DeliveryScope {
    // A handler can span transactions. Its helper threads must not inherit the right to claim a step.
    private static final ThreadLocal<DeliveryInbox> CURRENT = new ThreadLocal<>();

    private DeliveryScope() {}

    public static DeliveryInbox current() {
        DeliveryInbox delivery = CURRENT.get();
        return delivery == null ? Direct.INSTANCE : delivery;
    }

    public static void run(DeliveryInbox delivery, Runnable work) {
        DeliveryInbox previous = CURRENT.get();
        CURRENT.set(delivery);
        try {
            work.run();
        } finally {
            if (previous == null) CURRENT.remove();
            else CURRENT.set(previous);
        }
    }

    private enum Direct implements DeliveryInbox {
        INSTANCE;

        @Override
        public boolean claim(String step) {
            return true;
        }

        @Override
        public boolean completed(String step) {
            return false;
        }

        @Override
        public boolean isDispatching() {
            return false;
        }

        @Override
        public Instant receivedAtOr(Instant fallback) {
            return fallback;
        }

        @Override
        public boolean isLastCountedAttempt() {
            return false;
        }
    }
}
