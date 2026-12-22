package de.tum.cit.aet.hephaestus.connections.inbox;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import java.util.Map;
import org.springframework.modulith.NamedInterface;
import tools.jackson.databind.JsonNode;

@NamedInterface(name = "spi", propagate = false)
public interface WebhookEventFilter {
    IntegrationKind kind();

    Decision evaluate(JsonNode payload, Map<String, String> headers);

    @NamedInterface(name = "spi", propagate = false)
    record Decision(boolean publish, String reason) {
        public static Decision allow() {
            return new Decision(true, "allowed");
        }

        public static Decision drop(String reason) {
            return new Decision(false, reason == null || reason.isBlank() ? "dropped" : reason);
        }
    }
}
