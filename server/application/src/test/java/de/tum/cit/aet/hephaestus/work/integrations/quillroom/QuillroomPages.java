package de.tum.cit.aet.hephaestus.work.integrations.quillroom;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Origin;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.connections.connection.SyncConnections;
import de.tum.cit.aet.hephaestus.connections.connection.SyncConnections.Source;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.TimeIdCursor;
import de.tum.cit.aet.hephaestus.work.activity.overview.dto.WorkCountDTO;
import de.tum.cit.aet.hephaestus.work.integrations.quillroom.QuillroomController.QuillroomInsightsDTO;
import de.tum.cit.aet.hephaestus.work.integrations.quillroom.QuillroomController.QuillroomRowDTO;
import de.tum.cit.aet.hephaestus.work.integrations.quillroom.QuillroomController.QuillroomShelfCountDTO;
import de.tum.cit.aet.hephaestus.work.integrations.quillroom.QuillroomController.QuillroomShelfDTO;
import de.tum.cit.aet.hephaestus.work.integrations.quillroom.QuillroomStore.Entry;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemReferenceSource;
import de.tum.cit.aet.hephaestus.work.spi.UnlinkedToolReader;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.test.context.TestComponent;

/** Everything the core asks a tool for its work, for a tool that the core has never heard of. */
@TestComponent
@ConditionalOnServerRole
public class QuillroomPages implements ItemReferenceSource.Local, UnlinkedToolReader {
    static final String TYPE = "document";
    private final QuillroomStore store;
    private final SyncConnections connections;

    public QuillroomPages(QuillroomStore store, SyncConnections connections) {
        this.store = store;
        this.connections = connections;
    }

    private record Shown(Entry entry, Origin origin) {
        long connection() {
            return Objects.requireNonNull(entry.item().connectionId());
        }

        String shelf() {
            return connection() + "." + entry.shelved().shelf();
        }

        Visible reference() {
            return new Visible(
                    "AVAILABLE",
                    Long.toString(entry.item().itemId()),
                    entry.item().kind().value(),
                    origin,
                    new ProviderReference.Noun("document", "documents"),
                    null,
                    entry.document().title(),
                    null,
                    null,
                    null,
                    null,
                    null,
                    null);
        }
    }

    private List<Shown> readable(long workspaceId, long accountId) {
        var origins = new HashMap<Long, Optional<Origin>>();
        return store.readable(workspaceId, accountId).stream()
                .flatMap(entry -> origins
                        .computeIfAbsent(
                                Objects.requireNonNull(entry.item().connectionId()), id -> origin(workspaceId, id))
                        .map(origin -> new Shown(entry, origin))
                        .stream())
                .toList();
    }

    private Optional<Origin> origin(long workspaceId, long connectionId) {
        return connections
                .findForSync(workspaceId, connectionId)
                .filter(source -> source.state() == ConnectionState.ACTIVE
                        && source.kind().equals(QuillroomWork.KIND))
                .map(Source::origin)
                .map(server -> Origin.connection(connectionId, QuillroomWork.KIND, server));
    }

    @Override
    public IntegrationKind kind() {
        return QuillroomWork.KIND;
    }

    @Override
    public List<Origin> connections(long workspaceId, long accountId) {
        return readable(workspaceId, accountId).stream()
                .map(Shown::origin)
                .distinct()
                .toList();
    }

    /** Rows come newest first, so the first of a shelf says when the shelf last changed. */
    List<QuillroomShelfDTO> shelves(long workspaceId, long accountId) {
        var shelves = new TreeMap<String, QuillroomShelfDTO>();
        for (var row : readable(workspaceId, accountId))
            shelves.putIfAbsent(
                    row.shelf(),
                    new QuillroomShelfDTO(
                            row.shelf(),
                            row.entry().shelved().shelf(),
                            "ACTIVE",
                            row.entry().shelved().inked(),
                            true));
        return List.copyOf(shelves.values());
    }

    @Override
    public Map<Long, ProviderReference> references(long workspaceId, long accountId, Collection<ItemRef> items) {
        return preview(workspaceId, accountId, items).entrySet().stream()
                .collect(Collectors.toMap(
                        Map.Entry::getKey, found -> found.getValue().reference()));
    }

    @Override
    public Map<Long, Preview> preview(long workspaceId, long accountId, Collection<ItemRef> items) {
        var asked = items.stream().map(ItemRef::itemId).collect(Collectors.toSet());
        return readable(workspaceId, accountId).stream()
                .filter(row -> asked.contains(row.entry().item().itemId()))
                .collect(Collectors.toMap(
                        row -> row.entry().item().itemId(),
                        row -> new Preview(
                                row.reference(),
                                row.entry().shelved().inked(),
                                row.entry().document().version().value(),
                                "INKED")));
    }

    Optional<String> body(long workspaceId, long accountId, long itemId) {
        return readable(workspaceId, accountId).stream()
                .filter(row -> row.entry().item().itemId() == itemId)
                .map(row -> row.entry().document().body())
                .findFirst();
    }

    CursorPageDTO<QuillroomRowDTO> list(
            long workspaceId, long accountId, @Nullable List<String> shelf, @Nullable String cursor, int size) {
        if (size < 1 || size > 50) throw new InvalidInputException("Choose a page size from 1 to 50.");
        var after = TimeIdCursor.decode(cursor);
        var rows = find(workspaceId, accountId, shelf).stream()
                .filter(row -> after == null
                        || isAfter(
                                row.entry().shelved().inked(),
                                row.entry().item().itemId(),
                                after))
                .limit(size + 1L)
                .toList();
        var page = rows.subList(0, Math.min(size, rows.size()));
        return new CursorPageDTO<>(
                page.stream()
                        .map(row -> new QuillroomRowDTO(
                                Long.toString(row.entry().item().itemId()), row.reference(), row.shelf()))
                        .toList(),
                rows.size() <= size
                        ? null
                        : new TimeIdCursor(
                                        page.getLast().entry().shelved().inked(),
                                        page.getLast().entry().item().itemId())
                                .encode());
    }

    private static boolean isAfter(Instant inked, long id, TimeIdCursor cursor) {
        int time = inked.compareTo(cursor.at());
        return time < 0 || (time == 0 && id < cursor.id());
    }

    QuillroomInsightsDTO insights(long workspaceId, long accountId, @Nullable List<String> shelf) {
        var found = find(workspaceId, accountId, shelf);
        var shelves = found.stream().collect(Collectors.groupingBy(Shown::shelf, TreeMap::new, Collectors.counting()));
        return new QuillroomInsightsDTO(
                new WorkCountDTO(found.size(), query(shelf), null),
                shelves.entrySet().stream()
                        .map(one -> new QuillroomShelfCountDTO(
                                one.getKey(),
                                new WorkCountDTO(Math.toIntExact(one.getValue()), query(List.of(one.getKey())), null)))
                        .toList());
    }

    private static String query(@Nullable List<String> shelves) {
        return Objects.requireNonNullElse(shelves, List.<String>of()).stream()
                .sorted()
                .distinct()
                .map(id -> "shelf=" + id)
                .collect(Collectors.joining("&"));
    }

    private List<Shown> find(long workspaceId, long accountId, @Nullable List<String> shelf) {
        var rows = readable(workspaceId, accountId);
        if (shelf == null) return rows;
        for (var id : shelf)
            if (rows.stream().noneMatch(row -> row.shelf().equals(id))) throw new EntityNotFoundException("Shelf", id);
        return rows.stream().filter(row -> shelf.contains(row.shelf())).toList();
    }
}
