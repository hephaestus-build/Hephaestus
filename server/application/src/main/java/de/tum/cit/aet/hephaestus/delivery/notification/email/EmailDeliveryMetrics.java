package de.tum.cit.aet.hephaestus.delivery.notification.email;

import de.tum.cit.aet.hephaestus.delivery.notification.email.EmailDeliveryResult.Outcome;
import de.tum.cit.aet.hephaestus.delivery.notification.metrics.NotificationMetrics;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.List;
import java.util.Locale;
import org.springframework.stereotype.Component;

/** One counter per (kind, outcome); both tags are bounded enums, never an address. */
@Component
public class EmailDeliveryMetrics {

    private final MeterRegistry registry;

    public EmailDeliveryMetrics(MeterRegistry registry) {
        this.registry = registry;
        // The alert on refused email reads these series; one that first appears at 1 has no increase to see.
        for (EmailKind kind : EmailKind.values())
            for (Outcome outcome : List.of(Outcome.SENT, Outcome.UNAVAILABLE, Outcome.REJECTED)) counter(kind, outcome);
    }

    public void record(EmailKind kind, Outcome outcome) {
        counter(kind, outcome).increment();
    }

    private Counter counter(EmailKind kind, Outcome outcome) {
        return Counter.builder(NotificationMetrics.EMAIL_DELIVERY)
                .description("Email delivery attempts by kind and terminal outcome.")
                .tag("kind", kind.tag())
                .tag("outcome", outcome.name().toLowerCase(Locale.ROOT))
                .register(registry);
    }
}
