package de.tum.cit.aet.hephaestus.connections.webhook;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.Capability;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.CapabilityImplementation;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.inbox.DeliveryRoute;
import de.tum.cit.aet.hephaestus.connections.inbox.SubjectParser;
import de.tum.cit.aet.hephaestus.connections.provider.ConnectableTool;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import jakarta.annotation.PostConstruct;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Stops the server's start when a tool that is turned on lacks an answer that the shared code of Connections asks for,
 * so that the gap does not wait for the first delivery.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class ToolAdapterCheck {
    private final List<ConnectableTool> tools;
    private final List<CapabilityImplementation> implementations;
    private final List<SubjectParser> subjectParsers;
    private final List<DeliveryRoute> deliveryRoutes;

    @PostConstruct
    void validate() {
        List<String> gaps = new ArrayList<>();
        for (ConnectableTool tool : tools) {
            IntegrationKind kind = tool.kind();
            if (!tool.turnedOn()) {
                continue;
            }
            if (implementations.stream()
                    .noneMatch(i -> i.kind() == kind && i.capability() == Capability.WEBHOOK_INGEST)) {
                continue;
            }
            if (subjectParsers.stream().noneMatch(p -> p.kind() == kind)) {
                gaps.add(kind + " receives deliveries, but has no SubjectParser bean");
            }
            if (deliveryRoutes.stream().noneMatch(r -> r.kind() == kind)) {
                gaps.add(kind + " receives deliveries, but has no DeliveryRoute bean");
            }
        }
        if (!gaps.isEmpty()) {
            throw new IllegalStateException("A tool is not complete:\n  - " + String.join("\n  - ", gaps));
        }
    }
}
