package de.tum.cit.aet.hephaestus.work.registry;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.Capability;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.CapabilityImplementation;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationFamily;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.contract.Connections;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.work.spi.PlaceKind;
import jakarta.annotation.PostConstruct;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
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
    private final Connections connections;
    private final List<CapabilityImplementation> implementations;
    private final ReviewContractValidator reviewContract;

    public IntegrationFrameworkBootstrap(
            IntegrationManifestRegistry manifests,
            Connections connections,
            List<CapabilityImplementation> implementations,
            ReviewContractValidator reviewContract) {
        this.manifests = manifests;
        this.connections = connections;
        this.implementations = implementations;
        this.reviewContract = reviewContract;
    }

    @PostConstruct
    public void validate() {
        List<String> violations = new ArrayList<>();
        // Descriptor rules first: they hold regardless of which vendors are enabled, so reporting
        // them ahead of the per-vendor ones puts the root cause on top.
        violations.addAll(reviewContract.validateDescriptors());
        violations.addAll(reviewContract.undeclaredHandlers(manifests.registeredKinds()));
        var tools = connections.tools();
        for (var tool : tools.keySet()) {
            if (manifests.registeredKinds().stream()
                    .noneMatch(kind -> kind.path().equals(tool)))
                violations.add(tool.toUpperCase(Locale.ROOT) + " has no IntegrationManifest");
        }
        for (var implementation : implementations) {
            if (manifests.manifestFor(implementation.kind()).isEmpty())
                violations.add(implementation.kind() + " implements a capability without a manifest");
        }
        for (IntegrationKind kind : manifests.registeredKinds()) {
            IntegrationManifest manifest = manifests.manifestFor(kind).orElseThrow();
            var declared = manifest.capabilities().declared();
            checkUndeclared(kind, declared, violations);
            checkWords(manifest, violations);
            var tool = tools.get(kind.path());
            if (tool == null && kind.family() != IntegrationFamily.SUBMISSION) {
                violations.add(kind + " has no ConnectableTool");
            }
            if (tool != null
                    && (!tool.family().equals(kind.family().name())
                            || !tool.displayName().equals(kind.displayName()))) {
                violations.add("Conflicting integration declarations for " + kind);
            }
            if (tool == null || !tool.turnedOn()) {
                // A tool that is off can leave out its beans, so these checks would only report the switch.
                log.info("Integration {} is not turned on; skipping its capability and provenance checks", kind);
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

    /** A kind can stand within itself or an earlier kind, so no tool can declare a cycle. */
    private static void checkWords(IntegrationManifest manifest, List<String> violations) {
        var places = new HashSet<String>();
        for (var place : manifest.placeKinds()) {
            if (!places.add(place.code()))
                violations.add(manifest.kind() + " declares the place " + place.code() + " twice");
            for (var parent : place.within()) {
                if (!places.contains(parent))
                    violations.add(manifest.kind() + " puts the place " + place.code() + " within " + parent
                            + ", which it does not declare before it");
            }
            if (place.roles().stream().map(PlaceKind.Role::code).distinct().count()
                    != place.roles().size())
                violations.add(manifest.kind() + " declares a role of " + place.code() + " twice");
        }
        var items = new HashSet<>(manifest.reviewContribution().observes());
        items.addAll(manifest.submittedKinds());
        var activities = new HashSet<String>();
        for (var activity : manifest.activityWords()) {
            if (!activities.add(activity.code()))
                violations.add(manifest.kind() + " declares the activity " + activity.code() + " twice");
            if (activity.on().isEmpty() || !items.containsAll(activity.on()))
                violations.add(manifest.kind() + " declares the activity " + activity.code()
                        + " on work that it does not have");
        }
    }

    private void checkUndeclared(IntegrationKind kind, Set<Capability> declared, List<String> violations) {
        for (var implementation : implementations) {
            if (implementation.kind().equals(kind) && !declared.contains(implementation.capability())) {
                violations.add(kind + " does not declare " + implementation.capability() + ", but "
                        + implementation.getClass().getSimpleName() + " implements it");
            }
        }
    }

    private void checkImplemented(IntegrationKind kind, Set<Capability> declared, List<String> violations) {
        for (Capability capability : declared) {
            // Delivery refuses to choose between two writers, so a second bean stops an action as a missing one does.
            long beans = implementations.stream()
                    .filter(i -> i.kind().equals(kind) && i.capability() == capability)
                    .count();
            if (beans != 1) {
                violations.add(kind + " declares " + capability + ", but " + beans + " beans implement it, not one");
            }
        }
    }
}
