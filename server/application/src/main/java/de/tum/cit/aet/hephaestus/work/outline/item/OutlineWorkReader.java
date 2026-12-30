package de.tum.cit.aet.hephaestus.work.outline.item;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Origin;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline;
import de.tum.cit.aet.hephaestus.connections.contract.outline.Outline.Server;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.work.outline.documentation.OutlineReaders;
import de.tum.cit.aet.hephaestus.work.outline.documentation.OutlineReaders.Reader;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineWorkRepository;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineWorkRepository.Occurrence;
import de.tum.cit.aet.hephaestus.work.outline.domain.OutlineWorkRepository.Window;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.OutlineDetailDTO;
import de.tum.cit.aet.hephaestus.work.spi.SourceActivityReader;
import de.tum.cit.aet.hephaestus.work.spi.SourceOccurrenceDTO;
import de.tum.cit.aet.hephaestus.work.spi.WorkDetailReader;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkSources;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true")
@RequiredArgsConstructor
@Transactional(readOnly = true)
class OutlineWorkReader implements SourceActivityReader, WorkDetailReader, WorkSources {
    private final Outline sources;
    private final OutlineReaders viewers;
    private final OutlineWorkRepository documents;

    private record Access(Server server, Reader reader, Origin origin) {
        ItemRef item(Occurrence row) {
            return new ItemRef(
                    server.workspaceId(),
                    row.itemId(),
                    DocumentEvents.DOCUMENT,
                    row.documentId(),
                    null,
                    null,
                    server.connectionId(),
                    IntegrationKind.OUTLINE.name());
        }

        @Nullable
        Visible author(Occurrence row) {
            var id = row.creator();
            return id == null || id.isBlank() ? null : origin.person(id, null, row.creatorName(), null);
        }

        List<SourceOccurrenceDTO> history(List<Occurrence> rows) {
            return rows.stream()
                    .map(row -> {
                        var actor = row.actor();
                        return new SourceOccurrenceDTO(
                                row.kind(),
                                row.occurred(),
                                actor == null ? null : origin.person(actor, null, row.actorName(), null),
                                null);
                    })
                    .toList();
        }
    }

    private Optional<Access> access(long workspace, long account, @Nullable String source) {
        return sources.active(workspace).stream()
                .filter(server -> server.origin() != null)
                .filter(server ->
                        source == null || Long.toString(server.connectionId()).equals(source))
                .findFirst()
                .flatMap(server -> viewers.viewer(workspace, account, server)
                        .map(reader -> new Access(
                                server,
                                reader,
                                Origin.connection(
                                        server.connectionId(), IntegrationKind.OUTLINE, server.serverUrl()))));
    }

    private List<Occurrence> rows(Access access, long item, @Nullable Query query) {
        var server = access.server();
        var reader = access.reader();
        var subjects = documents.subjects(server.workspaceId(), server, reader, item);
        var allowed = viewers.permittedSubjects(server, subjects);
        var team = query == null ? null : query.team();
        var selected = team == null
                ? new String[0]
                : viewers.teamSubjects(server, allowed, team.accountIds()).toArray(String[]::new);
        if (team != null && selected.length == 0) return List.of();
        var before = query == null ? null : query.before();
        var window = query == null
                ? new Window(null, null, false, null, 0, 1, selected)
                : new Window(
                        query.range().from(),
                        query.range().to(),
                        query.own(),
                        before == null ? null : before.at(),
                        before == null ? 0 : before.itemId(),
                        query.limit(),
                        selected);
        return documents.occurrences(
                server.workspaceId(), server, reader, item, allowed.toArray(String[]::new), window);
    }

    @Override
    public List<Origin> forMember(long workspaceId, long accountId) {
        return access(workspaceId, accountId, null)
                .filter(grant -> !rows(grant, 0, null).isEmpty())
                .map(Access::origin)
                .stream()
                .toList();
    }

    @Override
    public List<Entry> activity(Query query) {
        var grant = access(query.workspaceId(), query.accountId(), query.source());
        if (grant.isEmpty()) return List.of();
        var access = grant.get();
        var grouped = rows(access, 0, query).stream()
                .collect(Collectors.groupingBy(Occurrence::itemId, LinkedHashMap::new, Collectors.toList()));
        return grouped.values().stream()
                .map(rows -> {
                    var first = rows.getFirst();
                    var entry = new Entry(
                            access.item(first),
                            access.author(first),
                            access.history(rows),
                            Long.toString(first.revision()));
                    var last = entry.occurrences().getFirst();
                    return "REVISED".equals(last.kind()) && last.actor() != null && !query.daily()
                            ? entry.withFacts(new Facts(null, null, last.actor(), null))
                            : entry;
                })
                .toList();
    }

    @Override
    public Optional<Detail> detail(ItemRef item, long accountId, Visible reference, @Nullable String revision) {
        if (!IntegrationKind.OUTLINE.name().equals(item.sourceTool())
                || !DocumentEvents.DOCUMENT.equals(item.kind())
                || item.parentId() != null
                || item.sourceId() == null
                || revision == null
                || !"AVAILABLE".equals(reference.availability())
                || !reference.id().equals(Long.toString(item.itemId()))
                || !reference.kind().equals(item.kind().value())
                || !(reference.place() instanceof ProviderReference.VisiblePlace place)
                || !"AVAILABLE".equals(place.availability())
                || !place.origin().equals(reference.origin())) return Optional.empty();
        var grant = access(item.workspaceId(), accountId, reference.origin().sourceKey())
                .filter(value -> value.origin().equals(reference.origin()));
        if (grant.isEmpty()) return Optional.empty();
        var access = grant.get();
        var rows = rows(access, item.itemId(), null);
        if (rows.isEmpty()) return Optional.empty();
        var first = rows.getFirst();
        if (!access.item(first).equals(item)
                || !revision.equals(Long.toString(first.revision()))
                || !place.id().equals(Long.toString(first.registration()))) return Optional.empty();
        return documents
                .content(item.workspaceId(), access.server(), access.reader(), item.itemId(), first)
                .map(content -> new Detail(
                        access.history(rows),
                        0,
                        null,
                        null,
                        new OutlineDetailDTO(
                                content.body(),
                                access.author(first),
                                first.published(),
                                revision,
                                content.icon(),
                                content.color(),
                                List.of(),
                                List.of()),
                        null));
    }
}
