package de.tum.cit.aet.hephaestus.work.integrations.figma;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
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
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.RoleHolder;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** The local version and its author select the practice. ItemParts reads the evidence on demand. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true, noRollbackFor = ItemCaptureException.class)
class FigmaFileSource implements ItemSource, ItemSourceAccess {
    private final JdbcClient jdbc;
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
            FigmaFiles.Selected file,
            long server,
            @Nullable String team,
            @Nullable String author,
            long lifecycle,
            long credential) {
        ItemLabel label() {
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
    }

    private Map<Long, Version> selected(long workspace, Collection<ItemRef> items) {
        var ids = items.stream()
                .filter(item -> item.workspaceId() == workspace && supports(item))
                .map(ItemRef::itemId)
                .distinct()
                .toArray(Long[]::new);
        if (ids.length == 0) return Map.of();
        var result = new HashMap<Long, Version>();
        jdbc.sql(FigmaFiles.COLUMNS
                        + ", f.connection_id,c.server_id,c.provider_team_id,f.version_author_subject,c.lifecycle_generation,c.credentials_generation "
                        + FigmaFiles.SHARED_FROM + " AND s.workspace_visible AND f.item_id=ANY(CAST(? AS bigint[]))")
                .params(workspace, ids)
                .query((row, index) -> Map.entry(
                        new ItemRef(workspace, row.getLong(1), FigmaFileDescriptor.FILE, row.getLong(9)),
                        new Version(
                                FigmaFiles.read(row, index),
                                row.getLong(10),
                                row.getString(11),
                                row.getString(12),
                                row.getLong(13),
                                row.getLong(14))))
                .list()
                .forEach(entry -> {
                    if (items.contains(entry.getKey()))
                        result.put(entry.getKey().itemId(), entry.getValue());
                });
        return result;
    }

    @Override
    public Map<Long, ItemLabel> labels(long workspaceId, Collection<ItemRef> items) {
        var result = new HashMap<Long, ItemLabel>();
        selected(workspaceId, items).forEach((id, version) -> result.put(id, version.label()));
        return result;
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
    @Transactional(readOnly = true, noRollbackFor = ItemCaptureException.class)
    public ItemSnapshot pinOccasion(ItemRef item, ItemVersion requested, UUID eventId) {
        return pin(item, requested);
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
