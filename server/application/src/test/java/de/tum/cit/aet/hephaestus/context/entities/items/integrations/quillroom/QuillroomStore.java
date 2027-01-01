package de.tum.cit.aet.hephaestus.context.entities.items.integrations.quillroom;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionDataErasure;
import de.tum.cit.aet.hephaestus.context.connections.connection.ErasureProgress;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Erased;
import de.tum.cit.aet.hephaestus.context.connections.integrations.DisconnectEffects.Kept;
import de.tum.cit.aet.hephaestus.context.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.context.entities.items.docs.item.DocumentEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/** The test mirror and its eraser outlive the reader and the delivery handler. */
public class QuillroomStore implements ConnectionDataErasure {
    private final Set<ItemRef> selected = new HashSet<>();
    private final Map<ItemRef, PersonIdentity> verified = new HashMap<>();
    private final Map<ItemRef, Document> documents = new HashMap<>();
    private final Map<ItemRef, Shelved> shelved = new HashMap<>();

    public record Document(String title, String body) {
        ItemVersion version() {
            return DocumentEvents.version(title, body, false, null);
        }
    }

    /**
     * Where a document stands and who may open it. The tool has no accounts that a person can link.
     *
     * @param readers the Hephaestus accounts that the tool lets read it
     */
    public record Shelved(String shelf, Instant inked, Set<Long> readers) {
        public Shelved {
            readers = Set.copyOf(readers);
        }
    }

    record Entry(ItemRef item, Document document, Shelved shelved) {}

    public void shelve(ItemRef item, Document document, Shelved shelf) {
        select(item);
        store(item, document);
        shelved.put(item, shelf);
    }

    /** What the account may read, newest first. */
    List<Entry> readable(long workspaceId, long accountId) {
        return shelved.entrySet().stream()
                .filter(entry -> entry.getKey().workspaceId() == workspaceId
                        && selected(entry.getKey())
                        && entry.getValue().readers().contains(accountId))
                .map(entry -> new Entry(
                        entry.getKey(), Objects.requireNonNull(documents.get(entry.getKey())), entry.getValue()))
                .sorted(Comparator.comparing((Entry entry) -> entry.shelved().inked())
                        .thenComparingLong(entry -> entry.item().itemId())
                        .reversed())
                .toList();
    }

    static boolean owns(ItemRef item) {
        return QuillroomWork.KIND.name().equals(item.sourceTool())
                && item.connectionId() != null
                && item.kind().equals(QuillroomWork.DOCUMENT);
    }

    public void select(ItemRef item) {
        if (!owns(item)) throw new IllegalArgumentException("Expected a Quillroom document");
        selected.add(item);
    }

    public void deselect(ItemRef item) {
        selected.remove(item);
        verified.remove(item);
    }

    boolean selected(ItemRef item) {
        return selected.contains(item);
    }

    void store(ItemRef item, Document document) {
        if (!selected(item)) throw new IllegalStateException("Document was not selected");
        documents.put(item, document);
        verified.remove(item);
    }

    /** The test grants a read of this revision to one independently confirmed author. An event cannot grant it. */
    public void attest(ItemRef item, Set<PersonIdentity> authors) {
        if (selected(item) && documents.containsKey(item) && authors.size() == 1) {
            verified.put(item, authors.iterator().next());
        } else {
            verified.remove(item);
        }
    }

    Optional<PersonIdentity> author(ItemRef item) {
        return Optional.ofNullable(verified.get(item));
    }

    public Optional<Document> read(ItemRef item) {
        return author(item).map(ignored -> documents.get(item));
    }

    @Override
    public boolean covers(IntegrationKind kind) {
        return QuillroomWork.KIND.equals(kind);
    }

    @Override
    public Rows rows() {
        return Rows.SOURCE;
    }

    @Override
    public Set<Erased> erases(IntegrationKind kind) {
        return Set.of(Erased.DOCUMENTS);
    }

    @Override
    public Set<Kept> keeps(IntegrationKind kind) {
        return Set.of();
    }

    @Override
    public ErasureProgress erase(WorkspaceConnectionRef ref) {
        if (!covers(ref.kind())) throw new IllegalArgumentException("Wrong tool");
        selected.removeIf(item -> belongsTo(item, ref));
        verified.keySet().removeIf(item -> belongsTo(item, ref));
        documents.keySet().removeIf(item -> belongsTo(item, ref));
        shelved.keySet().removeIf(item -> belongsTo(item, ref));
        return ErasureProgress.DONE;
    }

    private static boolean belongsTo(ItemRef item, WorkspaceConnectionRef ref) {
        return item.workspaceId() == ref.workspaceId() && Objects.equals(item.connectionId(), ref.connectionId());
    }
}
