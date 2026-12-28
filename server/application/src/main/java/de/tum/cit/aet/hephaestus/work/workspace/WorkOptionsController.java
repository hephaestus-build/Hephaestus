package de.tum.cit.aet.hephaestus.work.workspace;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.workspace.WorkOptionsDTO.WorkEventDTO;
import de.tum.cit.aet.hephaestus.work.workspace.WorkOptionsDTO.WorkNounDTO;
import de.tum.cit.aet.hephaestus.work.workspace.WorkOptionsDTO.WorkOptionDTO;
import de.tum.cit.aet.hephaestus.workspaces.context.TeamOnly;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceScopedController;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.util.Comparator;
import java.util.Set;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;

@ConditionalOnServerRole
@WorkspaceScopedController
@TeamOnly
@PreAuthorize("@workspaceSecure.isMemberWithoutElevation()")
@RequestMapping("/work-options")
@RequiredArgsConstructor
@Tag(name = "Work Options", description = "Kinds of work available to this member")
public class WorkOptionsController {
    private final WorkspaceWorkSources sources;
    private final IntegrationManifestRegistry manifests;
    private final ItemDescriptorRegistry descriptors;

    @GetMapping
    @Operation(summary = "List work kinds, their terms and the events and copies each source supports")
    public WorkOptionsDTO getWorkOptions(WorkspaceContext workspace) {
        long accountId = SecurityUtils.getCurrentAccountId()
                .orElseThrow(() -> new EntityNotFoundException("Account", "current account"));
        return options(sources.visible(workspace.id(), accountId));
    }

    WorkOptionsDTO options(Set<IntegrationKind> providers) {
        return new WorkOptionsDTO(providers.stream()
                .sorted()
                .flatMap(provider -> manifests.manifestFor(provider).stream())
                .flatMap(this::optionsFor)
                .toList());
    }

    private Stream<WorkOptionDTO> optionsFor(IntegrationManifest manifest) {
        var contribution = manifest.reviewContribution();
        var kinds = manifest.kind() == IntegrationKind.FIGMA
                ? Set.of(new ItemKind(ItemKind.CAPTURED_BOARD))
                : contribution.observes();
        return kinds.stream()
                .sorted(Comparator.comparing(ItemKind::value))
                .map(descriptors::require)
                .map(descriptor -> option(manifest, descriptor));
    }

    private static WorkOptionDTO option(IntegrationManifest manifest, ItemDescriptor descriptor) {
        var contribution = manifest.reviewContribution();
        var kind = descriptor.kind();
        var raised = contribution.raises().getOrDefault(kind, Set.of());
        // A scheduled event, such as a discussion settling, needs no provider delivery.
        var events = descriptor.events().stream()
                .filter(event -> event.producedBy().isEmpty() || raised.contains(event.name()))
                .map(event -> new WorkEventDTO(event.name().value(), event.displayName(), event.versionScheme()))
                .toList();
        var copies = contribution.delivers().getOrDefault(kind, Set.of()).stream()
                .filter(descriptor.copyCapabilities()::contains)
                .sorted()
                .toList();
        return new WorkOptionDTO(
                kind.value(),
                manifest.kind(),
                WorkNounDTO.from(manifest.nameFor(descriptor)),
                WorkNounDTO.from(descriptor.words().part()),
                events,
                descriptor.roles().stream().sorted().toList(),
                copies);
    }
}
