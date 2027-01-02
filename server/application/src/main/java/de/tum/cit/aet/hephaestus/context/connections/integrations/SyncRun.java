package de.tum.cit.aet.hephaestus.context.connections.integrations;

import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.ConnectionClient;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Read;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests.Receiver;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import org.springframework.modulith.NamedInterface;

/** The integration chooses traversal order. A skipped list cannot supply evidence of absence. */
@NamedInterface(name = "integrations", propagate = false)
public final class SyncRun<T, P> {
    @NamedInterface(name = "integrations", propagate = false)
    public enum Saved {
        STORED,
        UNCHANGED,
        STALE
    }

    @NamedInterface(name = "integrations", propagate = false)
    public enum Removal {
        ABSENT,
        NOT_PUBLISHED,
        OUT_OF_SELECTION,
        OBJECT_REFUSED
    }

    @NamedInterface(name = "integrations", propagate = false)
    public interface Transactions {
        <R> R commit(ConnectionVersion version, Supplier<R> change);
    }

    /** The integration compares this local revision under lock, independently of the remote version. */
    @NamedInterface(name = "integrations", propagate = false)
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

    @NamedInterface(name = "integrations", propagate = false)
    public record ListKey(String container, String list) {}

    @NamedInterface(name = "integrations", propagate = false)
    public record FullPageRequest(String itemType, ListKey key, Optional<String> cursor) {}

    @NamedInterface(name = "integrations", propagate = false)
    public record Page<P>(List<String> ids, Optional<String> next, P content) {
        public Page {
            ids = List.copyOf(ids);
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    public sealed interface Answer<T> permits Found, Gone, Refused, Unavailable {}

    @NamedInterface(name = "integrations", propagate = false)
    public record Found<T>(String id, T value) implements Answer<T> {}

    @NamedInterface(name = "integrations", propagate = false)
    public record Gone<T>(String id) implements Answer<T> {}

    @NamedInterface(name = "integrations", propagate = false)
    public record Refused<T>(String id) implements Answer<T> {}

    @NamedInterface(name = "integrations", propagate = false)
    public record Unavailable<T>() implements Answer<T> {}

    @NamedInterface(name = "integrations", propagate = false)
    public record Stored(String container, long revision) {}

    private final ConnectionClient client;
    private final ConnectionVersion version;
    private final Transactions transactions;

    @NamedInterface(name = "integrations", propagate = false)
    public enum Disposition {
        KEEP,
        NOT_PUBLISHED,
        OUT_OF_SELECTION
    }

    /** The integration registers one authoritative lookup for each item type. */
    @NamedInterface(name = "integrations", propagate = false)
    public record Family<T>(Read<String, Answer<T>> read, Function<T, String> id, Function<T, Disposition> classify) {}

    /** A window is an ordinary client read. Only full listings can certify absence. */
    @NamedInterface(name = "integrations", propagate = false)
    public record Coverage<T, P>(
            Map<String, Stored> before, Map<ListKey, Read<FullPageRequest, Page<P>>> full, Family<T> family) {}

    /** A waiting pass reads only resources that still need their first successful import. */
    @NamedInterface(name = "integrations", propagate = false)
    public enum Pass {
        FULL,
        WAITING,
        BACKFILL
    }

    private final Pass pass;
    private final SyncExecutionHandle handle;
    private final Function<String, Coverage<T, P>> coverage;
    private final Map<String, ItemType> itemTypes = new HashMap<>();

    public SyncRun(
            ConnectionClient client,
            ConnectionVersion version,
            Transactions transactions,
            Pass pass,
            SyncExecutionHandle handle,
            Function<String, Coverage<T, P>> coverage) {
        this.client = client;
        this.version = version;
        this.transactions = transactions;
        this.pass = pass;
        this.handle = handle;
        this.coverage = coverage;
    }

    public Pass pass() {
        return pass;
    }

    public SyncExecutionHandle handle() {
        return handle;
    }

    public ItemType itemType(String name) {
        return itemTypes.computeIfAbsent(name, key -> new ItemType(key, coverage.apply(key)));
    }

    @NamedInterface(name = "integrations", propagate = false)
    public record Candidate(String kind, String id, long revision) {}

    @NamedInterface(name = "integrations", propagate = false)
    public enum Comparison {
        MATCH,
        CONTENT_CHANGED,
        ACCESS_CHANGED,
        MISSING,
        UNAVAILABLE
    }

    @NamedInterface(name = "integrations", propagate = false)
    public record Verification(Instant at, Map<Candidate, Comparison> results) {
        public Verification {
            results = Map.copyOf(results);
        }
    }

    /**
     * The owner reads an unchanged local revision with its access facts. Never compare a row another
     * writer has replaced. Rotate the first candidate with each sync, including a partial sync.
     */
    public Verification execute(
            IntegrationSync<T, P> integration, Instant at, Function<Candidate, Optional<T>> unchanged) {
        if (handle.stopsHere()) return new Verification(at, Map.of());
        integration.sync(this);
        if (handle.stopsHere() || pass != Pass.FULL) return new Verification(at, Map.of());
        var candidates = new ArrayList<Candidate>();
        for (var type : itemTypes.values())
            type.before.forEach((id, row) -> candidates.add(new Candidate(type.name, id, row.revision())));
        var result = new LinkedHashMap<Candidate, Comparison>();
        if (candidates.isEmpty()) return new Verification(at, result);
        int start = Math.floorMod(at.hashCode(), candidates.size());
        for (int i = 0; i < Math.min(12, candidates.size()) && result.size() < 3; i++) {
            if (handle.stopsHere()) break;
            var key = candidates.get((i + start) % candidates.size());
            var expected = transactions.commit(version, () -> unchanged.apply(key));
            if (expected.isEmpty()) continue;
            var family = itemType(key.kind()).family;
            if (!family.id().apply(expected.orElseThrow()).equals(key.id()))
                throw new IllegalStateException("The stored comparison names a different item");
            var answer = client.send(family.read(), key.id());
            var comparison = switch (answer) {
                case Unavailable<T> ignored -> Comparison.UNAVAILABLE;
                case Gone<T> gone -> key.id().equals(gone.id()) ? Comparison.MISSING : Comparison.UNAVAILABLE;
                case Refused<T> refused ->
                    key.id().equals(refused.id()) ? Comparison.ACCESS_CHANGED : Comparison.UNAVAILABLE;
                case Found<T> found -> {
                    if (!key.id().equals(found.id())
                            || !key.id().equals(family.id().apply(found.value()))) yield Comparison.UNAVAILABLE;
                    if (family.classify().apply(found.value())
                            != family.classify().apply(expected.orElseThrow())) yield Comparison.ACCESS_CHANGED;
                    yield expected.orElseThrow().equals(found.value()) ? Comparison.MATCH : Comparison.CONTENT_CHANGED;
                }
            };
            if (transactions.commit(version, () -> unchanged.apply(key)).equals(expected)) result.put(key, comparison);
        }
        return new Verification(at, result);
    }

    @NamedInterface(name = "integrations", propagate = false)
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

        @NamedInterface(name = "integrations", propagate = false)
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
            if (pass != Pass.FULL || handle.firstRead() || handle.stopsHere()) return List.of();
            var required = listings.values().stream()
                    .filter(l -> l.key.container().equals(container))
                    .toList();
            if (required.isEmpty() || required.stream().anyMatch(l -> !l.complete)) return List.of();
            return before.entrySet().stream()
                    .filter(row -> row.getValue().container().equals(container) && !seen.contains(row.getKey()))
                    .map(row -> new MissingItem(row.getKey(), row.getValue().revision()))
                    .toList();
        }

        @NamedInterface(name = "integrations", propagate = false)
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

            @NamedInterface(name = "integrations", propagate = false)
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

    /** Use this generation for the import inside write, even if the remote read took a long time. */
    public ConnectionVersion version() {
        return version;
    }

    public Receiver receiver() {
        return client.receiver();
    }

    public Set<ListKey> selections(String itemType) {
        return Set.copyOf(itemType(itemType).listings.keySet());
    }

    public ConnectionClient client() {
        return client;
    }

    public Saved write(T item, Function<T, Saved> save) {
        return transactions.commit(version, () -> save.apply(item));
    }
}
