package de.tum.cit.aet.hephaestus.connections.integrations;

import de.tum.cit.aet.hephaestus.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests.Read;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/** The integration chooses traversal order. A skipped list cannot supply evidence of absence. */
public final class SyncRun<T, P> {
    public enum Saved {
        STORED,
        UNCHANGED,
        STALE
    }

    public enum Removal {
        ABSENT,
        NOT_PUBLISHED,
        OUT_OF_SELECTION,
        OBJECT_REFUSED
    }

    public interface Transactions {
        <R> R commit(ConnectionVersion version, Supplier<R> change);
    }

    /** The integration compares this local revision under lock, independently of the remote version. */
    public static final class ConfirmedRemoval {
        private final String id;
        private final long revision;
        private final Removal reason;

        private ConfirmedRemoval(String id, long revision, Removal reason) {
            this.id = id;
            this.revision = revision;
            this.reason = reason;
        }

        public String id() {
            return id;
        }

        public long revision() {
            return revision;
        }

        public Removal reason() {
            return reason;
        }
    }

    public record ListKey(String container, String list) {}

    public record FullPageRequest(String itemType, ListKey key, Optional<String> cursor) {}

    public record Page<P>(List<String> ids, Optional<String> next, P content) {
        public Page {
            ids = List.copyOf(ids);
        }
    }

    public sealed interface Answer<T> permits Found, Gone, Refused, Unavailable {}

    public record Found<T>(String id, T value) implements Answer<T> {}

    public record Gone<T>(String id) implements Answer<T> {}

    public record Refused<T>(String id) implements Answer<T> {}

    public record Unavailable<T>() implements Answer<T> {}

    public record Stored(String container, long revision) {}

    private final ConnectionClient client;
    private final ConnectionVersion version;
    private final Transactions transactions;

    public enum Disposition {
        KEEP,
        NOT_PUBLISHED,
        OUT_OF_SELECTION
    }

    /** The integration registers one authoritative lookup for each item type. */
    public record Family<T>(Read<String, Answer<T>> read, Function<T, String> id, Function<T, Disposition> classify) {}

    /** A window is an ordinary client read. Only full listings can certify absence. */
    public record Coverage<T, P>(
            Map<String, Stored> before, Map<ListKey, Read<FullPageRequest, Page<P>>> full, Family<T> family) {}

    private final Function<String, Coverage<T, P>> coverage;
    private final Map<String, ItemType> itemTypes = new HashMap<>();

    public SyncRun(
            ConnectionClient client,
            ConnectionVersion version,
            Transactions transactions,
            Function<String, Coverage<T, P>> coverage) {
        this.client = client;
        this.version = version;
        this.transactions = transactions;
        this.coverage = coverage;
    }

    public ItemType itemType(String name) {
        return itemTypes.computeIfAbsent(name, key -> new ItemType(key, coverage.apply(key)));
    }

    public final class ItemType {
        private final String name;
        private final Family<T> family;
        private final Map<String, Stored> before;
        private final Map<ListKey, Listing> listings = new HashMap<>();
        private final Set<String> seen = new HashSet<>();

        private ItemType(String name, Coverage<T, P> coverage) {
            this.name = name;
            this.family = coverage.family();
            this.before = Map.copyOf(coverage.before());
            coverage.full().forEach((key, operation) -> listings.put(key, new Listing(key, operation)));
        }

        public Listing listing(String container, String list) {
            var listing = listings.get(new ListKey(container, list));
            if (listing == null) throw new IllegalArgumentException("Unselected listing");
            return listing;
        }

        public final class Listing {
            private final ListKey key;
            private final Read<FullPageRequest, Page<P>> operation;
            private final Set<String> cursors = new HashSet<>();
            private Optional<String> cursor = Optional.empty();
            private boolean complete;

            private Listing(ListKey key, Read<FullPageRequest, Page<P>> operation) {
                this.operation = operation;
                this.key = key;
            }

            /** Only the reply for this list and cursor can advance it. The integration cannot provide a last page. */
            public Page<P> fetchNextPage() {
                if (complete) throw new IllegalStateException("List already complete");
                var page = client.send(operation, new FullPageRequest(name, key, cursor));
                if (page.next().filter(cursors::contains).isPresent())
                    throw new IllegalStateException("Repeated cursor");
                page.next().ifPresent(cursors::add);
                seen.addAll(page.ids());
                cursor = page.next();
                complete = cursor.isEmpty();
                return page;
            }

            public boolean isComplete() {
                return complete;
            }
        }

        public List<MissingItem> missing(String container) {
            var required = listings.values().stream()
                    .filter(l -> l.key.container().equals(container))
                    .toList();
            if (required.isEmpty() || required.stream().anyMatch(l -> !l.complete)) return List.of();
            return before.entrySet().stream()
                    .filter(row -> row.getValue().container().equals(container) && !seen.contains(row.getKey()))
                    .map(row -> new MissingItem(row.getKey(), row.getValue().revision()))
                    .toList();
        }

        public final class MissingItem {
            private final String id;
            private final long revision;

            private MissingItem(String id, long revision) {
                this.id = id;
                this.revision = revision;
            }

            public Recheck lookup() {
                var answer = client.send(family.read(), id);
                var actual = switch (answer) {
                    case Found<T> found -> {
                        if (!id.equals(family.id().apply(found.value())))
                            throw new IllegalStateException("Mismatched payload ID");
                        yield found.id();
                    }
                    case Gone<T> gone -> gone.id();
                    case Refused<T> refused -> refused.id();
                    case Unavailable<T> ignored -> throw new IllegalStateException("Retry lookup");
                };
                if (!id.equals(actual)) throw new IllegalStateException("Result for a different object");
                var reason = switch (answer) {
                    case Gone<T> ignored -> Optional.of(Removal.ABSENT);
                    case Refused<T> ignored -> Optional.of(Removal.OBJECT_REFUSED);
                    case Found<T> found ->
                        switch (family.classify().apply(found.value())) {
                            case KEEP -> Optional.<Removal>empty();
                            case NOT_PUBLISHED -> Optional.of(Removal.NOT_PUBLISHED);
                            case OUT_OF_SELECTION -> Optional.of(Removal.OUT_OF_SELECTION);
                        };
                    case Unavailable<T> ignored -> throw new IllegalStateException("Retry lookup");
                };
                return new Recheck(answer, reason);
            }

            public final class Recheck {
                private final Answer<T> answer;
                private final Optional<Removal> reason;

                private Recheck(Answer<T> answer, Optional<Removal> reason) {
                    this.answer = answer;
                    this.reason = reason;
                }

                public Optional<Removal> reason() {
                    return reason;
                }

                public Saved save(Function<T, Saved> save) {
                    if (reason.isPresent() || !(answer instanceof Found<T> found))
                        throw new IllegalStateException("No selected object to save");
                    return write(found.value(), save);
                }

                public void remove(Consumer<ConfirmedRemoval> delete) {
                    if (reason.isEmpty() || seen.contains(id)) throw new IllegalStateException("Unconfirmed removal");
                    transactions.commit(version, () -> {
                        delete.accept(new ConfirmedRemoval(id, revision, reason.orElseThrow()));
                        return true;
                    });
                }
            }
        }
    }

    public ConnectionClient client() {
        return client;
    }

    public Saved write(T item, Function<T, Saved> save) {
        return transactions.commit(version, () -> save.apply(item));
    }
}
