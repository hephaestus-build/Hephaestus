package de.tum.cit.aet.hephaestus.delivery.framework;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.spi.ApiCredentialProvider;
import de.tum.cit.aet.hephaestus.connections.spi.Capability;
import de.tum.cit.aet.hephaestus.connections.spi.SubjectKeyDeriver;
import de.tum.cit.aet.hephaestus.connections.spi.SubjectParser;
import de.tum.cit.aet.hephaestus.connections.spi.TokenRefresher;
import de.tum.cit.aet.hephaestus.connections.spi.WebhookSignatureVerifier;
import de.tum.cit.aet.hephaestus.connections.webhook.IntegrationKindRouting;
import de.tum.cit.aet.hephaestus.delivery.spi.LineNoteWriter;
import de.tum.cit.aet.hephaestus.delivery.spi.SummaryWriter;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.framework.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.framework.ReviewContractValidator;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import jakarta.annotation.PostConstruct;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * Startup-time validation that every declared {@link Capability} has its required
 * per-kind SPI beans wired. Throws so misconfigurations surface immediately, not at
 * the first request.
 *
 * <p>Also the single place the review contract is enforced, via {@link ReviewContractValidator}; violations
 * are collected before anything throws so an operator sees every problem in one message.
 */
@Component
@ConditionalOnServerRole
public class IntegrationFrameworkBootstrap {

    private static final Logger log = LoggerFactory.getLogger(IntegrationFrameworkBootstrap.class);

    private final IntegrationManifestRegistry manifests;
    private final List<WebhookSignatureVerifier> signatureVerifiers;
    private final List<SubjectKeyDeriver> subjectKeyDerivers;
    private final List<SubjectParser> subjectParsers;
    private final List<ApiCredentialProvider> credentialProviders;
    private final List<TokenRefresher> tokenRefreshers;
    private final List<SummaryWriter> feedbackChannels;
    private final List<LineNoteWriter> inlineFeedbackChannels;
    private final ReviewContractValidator reviewContract;
    private final IntegrationKindRouting sharedWebhookRoutes;

    public IntegrationFrameworkBootstrap(
            IntegrationManifestRegistry manifests,
            List<WebhookSignatureVerifier> signatureVerifiers,
            List<SubjectKeyDeriver> subjectKeyDerivers,
            List<SubjectParser> subjectParsers,
            List<ApiCredentialProvider> credentialProviders,
            List<TokenRefresher> tokenRefreshers,
            List<SummaryWriter> feedbackChannels,
            List<LineNoteWriter> inlineFeedbackChannels,
            ReviewContractValidator reviewContract,
            IntegrationKindRouting sharedWebhookRoutes) {
        this.manifests = manifests;
        this.signatureVerifiers = signatureVerifiers;
        this.subjectKeyDerivers = subjectKeyDerivers;
        this.subjectParsers = subjectParsers;
        this.credentialProviders = credentialProviders;
        this.tokenRefreshers = tokenRefreshers;
        this.feedbackChannels = feedbackChannels;
        this.inlineFeedbackChannels = inlineFeedbackChannels;
        this.reviewContract = reviewContract;
        this.sharedWebhookRoutes = sharedWebhookRoutes;
    }

    @PostConstruct
    public void validate() {
        List<String> violations = new ArrayList<>();
        // Descriptor rules first: they hold regardless of which vendors are enabled, so reporting
        // them ahead of the per-vendor ones puts the root cause on top.
        violations.addAll(reviewContract.validateDescriptors());
        for (IntegrationKind kind : manifests.registeredKinds()) {
            IntegrationManifest manifest = manifests.manifestFor(kind).orElseThrow();
            if (!manifest.enabled()) {
                // A disabled integration wires none of the required beans, so running these checks
                // would just report the feature flag back as violations; see
                // IntegrationManifest#enabled().
                log.info("Integration {} is disabled; skipping its capability and provenance checks", kind);
                continue;
            }
            Set<Capability> declared = manifest.declaredCapabilities();
            checkRequired(kind, declared, violations);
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

    private void checkRequired(IntegrationKind kind, Set<Capability> declared, List<String> violations) {
        // Universal: every registered kind needs a credential provider.
        require(kind, "ApiCredentialProvider", anyMatchKind(credentialProviders, p -> p.kind() == kind), violations);

        if (declared.contains(Capability.WEBHOOK_INGEST)) {
            // No WebhookSecretSource check here: Slack resolves its signing secret via
            // SlackSignatureVerifier, not this SPI, so requiring it would fail Slack's boot;
            // GitHub still self-validates at construction time in its WebhookSignatureVerifier.
            // A kind with its own receiver endpoint (GitLab's and Outline's connection routes)
            // verifies and derives there: its controller injects what it needs.
            if (sharedWebhookRoutes.routes(kind)) {
                require(
                        kind,
                        "WebhookSignatureVerifier",
                        anyMatchKind(signatureVerifiers, v -> v.kind() == kind),
                        violations);
                require(kind, "SubjectKeyDeriver", anyMatchKind(subjectKeyDerivers, s -> s.kind() == kind), violations);
            }
            require(kind, "SubjectParser", anyMatchKind(subjectParsers, s -> s.kind() == kind), violations);
        }
        if (declared.contains(Capability.TOKEN_REFRESH)) {
            require(kind, "TokenRefresher", anyMatchKind(tokenRefreshers, t -> t.kind() == kind), violations);
        }
        if (declared.contains(Capability.FEEDBACK_DELIVERY)) {
            require(kind, "SummaryWriter", anyMatchKind(feedbackChannels, f -> f.kind() == kind), violations);
        }
        if (declared.contains(Capability.INLINE_FEEDBACK)) {
            require(kind, "LineNoteWriter", anyMatchKind(inlineFeedbackChannels, f -> f.kind() == kind), violations);
        }

        // Forward-compat: the moment a new Capability is added to the enum without a
        // matching check above, fail loud at boot instead of silently treating it as
        // satisfied. (Built via noneOf+addAll, not EnumSet.copyOf, because a manifest may
        // legitimately declare no capabilities — e.g. a future outbound-only integration — and
        // EnumSet.copyOf rejects an empty collection.)
        Set<Capability> unmapped = EnumSet.noneOf(Capability.class);
        unmapped.addAll(declared);
        unmapped.removeAll(ENFORCED_CAPABILITIES);
        for (Capability cap : unmapped) {
            violations.add(kind
                    + " declares capability "
                    + cap
                    + " but the bootstrap has no enforcement rule for it — add a require() branch");
        }
    }

    /** Capabilities the {@link #checkRequired} switch above pins to a bean check. */
    private static final Set<Capability> ENFORCED_CAPABILITIES = EnumSet.of(
            Capability.WEBHOOK_INGEST,
            Capability.TOKEN_REFRESH,
            Capability.FEEDBACK_DELIVERY,
            Capability.INLINE_FEEDBACK);

    private static <T> boolean anyMatchKind(List<T> beans, Predicate<T> predicate) {
        return beans.stream().anyMatch(predicate);
    }

    private static void require(IntegrationKind kind, String spi, boolean present, List<String> violations) {
        if (!present) {
            violations.add(kind + " declares capability but no " + spi + " bean is wired");
        }
    }
}
