package de.tum.cit.aet.hephaestus.delivery.framework;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.spi.ApiCredentialProvider;
import de.tum.cit.aet.hephaestus.connections.spi.Capability;
import de.tum.cit.aet.hephaestus.connections.spi.CapabilityImplementation;
import de.tum.cit.aet.hephaestus.connections.spi.DeliveryRoute;
import de.tum.cit.aet.hephaestus.connections.spi.SubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.connections.spi.SubjectParser;
import de.tum.cit.aet.hephaestus.connections.spi.WebhookSignatureVerifier;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.framework.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.framework.ReviewContractValidator;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import jakarta.annotation.PostConstruct;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Stops the server's start when an adapter's declared capabilities and its {@link CapabilityImplementation} beans
 * differ, so that a wrong declaration does not wait for the first request.
 *
 * <p>Also the single place the review contract is enforced, via {@link ReviewContractValidator}; violations
 * are collected before anything throws so an operator sees every problem in one message.
 */
@Component
@ConditionalOnServerRole
public class IntegrationFrameworkBootstrap {

    private static final Logger log = LoggerFactory.getLogger(IntegrationFrameworkBootstrap.class);

    private final IntegrationManifestRegistry manifests;
    private final List<CapabilityImplementation> implementations;
    private final List<SubjectParser> subjectParsers;
    private final List<WebhookSignatureVerifier> signatureVerifiers;
    private final List<SubjectKeyDeriver> subjectKeyDerivers;
    private final List<DeliveryRoute> deliveryRoutes;
    private final List<ApiCredentialProvider> credentialProviders;
    private final ReviewContractValidator reviewContract;

    public IntegrationFrameworkBootstrap(
            IntegrationManifestRegistry manifests,
            List<CapabilityImplementation> implementations,
            List<SubjectParser> subjectParsers,
            List<WebhookSignatureVerifier> signatureVerifiers,
            List<SubjectKeyDeriver> subjectKeyDerivers,
            List<DeliveryRoute> deliveryRoutes,
            List<ApiCredentialProvider> credentialProviders,
            ReviewContractValidator reviewContract) {
        this.manifests = manifests;
        this.implementations = implementations;
        this.subjectParsers = subjectParsers;
        this.signatureVerifiers = signatureVerifiers;
        this.subjectKeyDerivers = subjectKeyDerivers;
        this.deliveryRoutes = deliveryRoutes;
        this.credentialProviders = credentialProviders;
        this.reviewContract = reviewContract;
    }

    @PostConstruct
    public void validate() {
        List<String> violations = new ArrayList<>();
        // Descriptor rules first: they hold regardless of which vendors are enabled, so reporting
        // them ahead of the per-vendor ones puts the root cause on top.
        violations.addAll(reviewContract.validateDescriptors());
        for (IntegrationKind kind : manifests.registeredKinds()) {
            IntegrationManifest manifest = manifests.manifestFor(kind).orElseThrow();
            var declared = manifest.capabilities().declared();
            checkUndeclared(kind, declared, violations);
            if (!manifest.enabled()) {
                // A disabled integration can leave out its beans, so running these checks
                // would just report the feature flag back as violations; see
                // IntegrationManifest#enabled().
                log.info("Integration {} is disabled; skipping its capability and provenance checks", kind);
                continue;
            }
            checkImplemented(kind, declared, violations);
            violations.addAll(reviewContract.validateContribution(manifest));
        }
        if (!violations.isEmpty()) {
            String joined = String.join("\n  - ", violations);
            throw new IllegalStateException("IntegrationManifest validation failed:\n  - " + joined);
        }
        log.info(
                "Integration framework bootstrap OK ({} kinds registered)",
                manifests.registeredKinds().size());
    }

    private void checkUndeclared(IntegrationKind kind, Set<Capability> declared, List<String> violations) {
        for (var implementation : implementations) {
            if (implementation.kind() == kind && !declared.contains(implementation.capability())) {
                violations.add(kind + " does not declare " + implementation.capability() + ", but "
                        + implementation.getClass().getSimpleName() + " implements it");
            }
        }
    }

    private void checkImplemented(IntegrationKind kind, Set<Capability> declared, List<String> violations) {
        for (Capability capability : declared) {
            // Delivery refuses to choose between two writers, so a second bean stops an action as a missing one does.
            long beans = implementations.stream()
                    .filter(i -> i.kind() == kind && i.capability() == capability)
                    .count();
            if (beans != 1) {
                violations.add(kind + " declares " + capability + ", but " + beans + " beans implement it, not one");
            }
        }
        if (credentialProviders.stream().noneMatch(p -> p.kind() == kind)) {
            violations.add(kind + " has no ApiCredentialProvider bean");
        }
        if (declared.contains(Capability.WEBHOOK_INGEST)
                && subjectParsers.stream().noneMatch(p -> p.kind() == kind)) {
            violations.add(kind + " receives deliveries, but has no SubjectParser bean");
        }
        if (declared.contains(Capability.WEBHOOK_INGEST)
                && deliveryRoutes.stream().noneMatch(r -> r.kind() == kind)) {
            violations.add(kind + " receives deliveries, but has no DeliveryRoute bean");
        }
        // A kind with its own address (GitLab's and Outline's connection routes) derives the subject there: its
        // controller injects what it needs.
        if (signatureVerifiers.stream().anyMatch(v -> v.kind() == kind)
                && subjectKeyDerivers.stream().noneMatch(d -> d.kind() == kind)) {
            violations.add(kind + " receives deliveries on the shared address, but has no SubjectKeyDeriver bean");
        }
    }
}
