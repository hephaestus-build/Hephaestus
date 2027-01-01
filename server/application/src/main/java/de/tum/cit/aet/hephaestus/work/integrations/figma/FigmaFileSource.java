package de.tum.cit.aet.hephaestus.work.integrations.figma;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Authorized;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureContribution;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureRequest;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemSource;
import de.tum.cit.aet.hephaestus.work.spi.ItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.spi.ModelItemLabels;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.RoleHolder;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** The local version and its author select the practice. ItemParts reads the evidence on demand. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true, noRollbackFor = ItemCaptureException.class)
class FigmaFileSource implements ItemSource, ItemSourceAccess, ModelItemLabels {
    private final FigmaFileRepository files;
    private final ObjectMapper mapper;

    @Override
    public Set<ItemKind> kinds() {
        return Set.of(FigmaFileDescriptor.FILE);
    }

    @Override
    public boolean supports(ItemRef item) {
        return item.connectionId() != null && item.kind().equals(FigmaFileDescriptor.FILE);
    }

    record Version(
            FigmaFileRepository.Selected file,
            long server,
            @Nullable String team,
            @Nullable String author,
            long lifecycle,
            long credential) {
        ItemLabel label() {
            return FigmaFileSource.label(file);
        }
    }

    private static ItemLabel label(FigmaFileRepository.Selected file) {
        String name = file.name().isBlank() ? "Design" : file.name();
        var link = new FigmaFileLink(file.key(), Optional.empty(), Optional.of(file.version()));
        return new ItemLabel(
                Long.parseLong(file.item()),
                name,
                name,
                "design",
                null,
                null,
                link.uri(file.editor()).toASCIIString(),
                IntegrationKind.FIGMA);
    }

    private Map<Long, Version> selected(long workspace, Collection<ItemRef> items) {
        var ids = items.stream()
                .filter(item -> item.workspaceId() == workspace && supports(item))
                .map(ItemRef::itemId)
                .distinct()
                .toArray(Long[]::new);
        if (ids.length == 0) return Map.of();
        return files.versions(workspace, ids, items);
    }

    @Override
    public Map<Long, ItemLabel> labels(long workspaceId, Collection<ItemRef> items) {
        return sharedLabels(workspaceId, items);
    }

    @Override
    public Map<Long, ItemLabel> modelLabels(long workspaceId, Collection<ItemRef> items) {
        return sharedLabels(workspaceId, items);
    }

    private Map<Long, ItemLabel> sharedLabels(long workspaceId, Collection<ItemRef> items) {
        var result = new HashMap<Long, ItemLabel>();
        selected(workspaceId, items).forEach((id, version) -> result.put(id, version.label()));
        return result;
    }

    @Override
    public Map<Long, ItemLabel> modelLabels(Authorized reader, Collection<ItemRef> items) {
        if (!reader.purpose().equals("PERSONAL")) return sharedLabels(reader.workspaceId(), items);
        if (reader.accountId() <= 0 || !reader.provider().equals("figma")) throw new SecurityException();
        var allowed = new HashMap<Long, String>();
        for (var item : items) {
            if (item.workspaceId() != reader.workspaceId()
                    || !Objects.equals(item.connectionId(), reader.connectionId())
                    || !item.kind().equals(FigmaFileDescriptor.FILE)) throw new SecurityException();
            reader.visibility(metadata(item.itemId())).ifPresent(projection -> allowed.put(item.itemId(), projection));
        }
        if (allowed.isEmpty()) return Map.of();
        var result = new HashMap<Long, ItemLabel>();
        for (var file : files.personal(reader.workspaceId(), reader.connectionId(), allowed.keySet())) {
            long id = Long.parseLong(file.item());
            if (!file.projection().equals(allowed.get(id))
                    || reader.visibility(metadata(id))
                            .filter(file.projection()::equals)
                            .isEmpty()) throw new SecurityException();
            result.put(id, label(file));
        }
        return result;
    }

    private static Address metadata(long id) {
        return new Address(FigmaSync.KIND, Long.toString(id), "metadata", Optional.empty(), Optional.empty());
    }

    public Optional<Version> current(ItemRef item) {
        return Optional.ofNullable(selected(item.workspaceId(), Set.of(item)).get(item.itemId()));
    }

    @Override
    public boolean permits(ItemRef item, SourceUsePurpose purpose) {
        return current(item).isPresent();
    }

    @Override
    public Optional<ItemVersion> currentVersion(ItemRef item) {
        return current(item).map(row -> new ItemVersion(row.file().version(), null));
    }

    @Override
    public ItemSnapshot pin(ItemRef item, @Nullable ItemVersion requested) {
        var row = current(item)
                .orElseThrow(() -> new ItemCaptureException(
                        ItemCaptureCode.ITEM_NOT_VISIBLE, "This design is no longer shared with the workspace."));
        var version = new ItemVersion(row.file().version(), null);
        if (requested != null && !requested.equals(version))
            throw new ItemCaptureException(ItemCaptureCode.VERSION_UNAVAILABLE, "The design has changed.");
        var author = row.author();
        if (author == null)
            throw new ItemCaptureException(
                    ItemCaptureCode.SOURCE_NOT_READY, "Figma has not confirmed the author of this version.");
        var writer = new RoleHolder(AboutRole.AUTHOR, new PersonIdentity(row.server(), author, null), true, false);
        var source = new WorkspaceConnectionRef(
                IntegrationKind.FIGMA, item.workspaceId(), row.team(), Objects.requireNonNull(item.connectionId()));
        return new ItemSnapshot(item, version, source, Map.of(), List.of(writer), row.label());
    }

    @Override
    public JsonNode record(ItemSnapshot pinned, Map<String, byte[]> capturedFiles) {
        var row = current(pinned.item())
                .filter(value -> value.file().version().equals(pinned.version().value()))
                .orElseThrow(
                        () -> new ItemCaptureException(ItemCaptureCode.VERSION_UNAVAILABLE, "The design has changed."));
        return mapper.valueToTree(row.file().title());
    }

    @Override
    public CaptureContribution capture(ItemSnapshot pinned, CaptureRequest request) {
        return CaptureContribution.empty();
    }
}
