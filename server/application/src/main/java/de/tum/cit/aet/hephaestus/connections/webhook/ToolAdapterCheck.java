package de.tum.cit.aet.hephaestus.connections.webhook;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.Capability;
import de.tum.cit.aet.hephaestus.connections.provider.ApiCredentialProvider;
import de.tum.cit.aet.hephaestus.connections.provider.DeliveryRoute;
import de.tum.cit.aet.hephaestus.connections.provider.SubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.connections.provider.SubjectParser;
import de.tum.cit.aet.hephaestus.connections.provider.WebhookSignatureVerifier;
import de.tum.cit.aet.hephaestus.connections.spi.CapabilityImplementation;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationCatalog;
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
    private final IntegrationCatalog.Registered tools;
    private final List<CapabilityImplementation> implementations;
    private final List<ApiCredentialProvider> credentialProviders;
    private final List<SubjectParser> subjectParsers;
    private final List<DeliveryRoute> deliveryRoutes;
    private final List<WebhookSignatureVerifier> signatureVerifiers;
    private final List<SubjectKeyDeriver> subjectKeyDerivers;

    @PostConstruct
    void validate() {
        List<String> gaps = new ArrayList<>();
        for (IntegrationKind kind : tools.enabledKinds()) {
            if (credentialProviders.stream().noneMatch(p -> p.kind() == kind)) {
                gaps.add(kind + " has no ApiCredentialProvider bean");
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
            // A tool with an address for each connection derives the subject in its own controller.
            if (signatureVerifiers.stream().anyMatch(v -> v.kind() == kind)
                    && subjectKeyDerivers.stream().noneMatch(d -> d.kind() == kind)) {
                gaps.add(kind + " receives deliveries on the shared address, but has no SubjectKeyDeriver bean");
            }
        }
        if (!gaps.isEmpty()) {
            throw new IllegalStateException("A tool is not complete:\n  - " + String.join("\n  - ", gaps));
        }
    }
}
