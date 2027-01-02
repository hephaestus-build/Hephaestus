package de.tum.cit.aet.hephaestus.context.evidence;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Authorized;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Content;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Find;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Follow;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Matches;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Page;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Posted;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Search;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Told;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Location;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.entities.events.ItemHistory;
import de.tum.cit.aet.hephaestus.context.entities.items.ReviewPart;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkItems;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RecordedScmWork;
import de.tum.cit.aet.hephaestus.context.evidence.WorkReads.History;
import de.tum.cit.aet.hephaestus.context.evidence.WorkReads.Opened;
import de.tum.cit.aet.hephaestus.context.evidence.WorkReads.Read;
import de.tum.cit.aet.hephaestus.context.evidence.WorkReads.Unread;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceMemberships;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import jakarta.annotation.PreDestroy;
import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** The host supplies the authenticated read and fixed revisions separately from the tool arguments. */
@Slf4j
@Service
@ConditionalOnServerRole
public class WorkTools {
    private static final JsonMapper JSON =
            StrictJson.configure(JsonMapper.builder()).build();
    /** The part types that show the files or the commits of a repository. */
    private static final Set<PartType> CODE = Set.of(PartType.FILE, PartType.CHANGED_FILE, PartType.COMMIT);

    private final JsonNode inputs;
    private final WorkReads work;
    private final WorkItems items;
    private final ItemReaders readers;
    private final ItemDescriptorRegistry descriptors;

    private final PersonIdentityResolver people;
    private final WorkspaceMemberships members;
    private final RegisteredItemLabels labels;
    private final RecordedScmWork recorded;
    private final ExecutorService comparisons = Executors.newVirtualThreadPerTaskExecutor();

    public WorkTools(
            WorkReads work,
            WorkItems items,
            ItemReaders readers,
            ItemDescriptorRegistry descriptors,
            PersonIdentityResolver people,
            WorkspaceMemberships members,
            RegisteredItemLabels labels,
            RecordedScmWork recorded)
            throws IOException {
        this.recorded = recorded;
        this.labels = labels;
        this.people = people;
        this.members = members;
        this.descriptors = descriptors;
        this.work = work;
        this.items = items;
        this.readers = readers;
        inputs = JSON.readTree(new ClassPathResource("contracts/work-reads.json").getContentAsByteArray())
                .required("inputs");
    }

    /**
     * A writer is an erasure dependency. Only the result goes to the runtime.
     *
     * @param connectionId the connection that the item was read through. Submitted work has none
     */
    public record Answer(
            JsonNode result,
            @JsonIgnore List<PersonIdentity> writers,
            @JsonIgnore List<SourceKind> sources,
            @JsonIgnore Optional<UUID> object,
            @JsonIgnore Optional<String> fixedVersion,
            @JsonIgnore @Nullable Long connectionId) {
        public Answer(JsonNode result, List<PersonIdentity> writers, List<SourceKind> sources, Optional<UUID> object) {
            this(result, writers, sources, object, Optional.empty(), null);
        }

        public Answer(JsonNode result, List<PersonIdentity> writers) {
            this(result, writers, new SourceKind("work.part"), Optional.empty());
        }

        public Answer(JsonNode result, List<PersonIdentity> writers, SourceKind source, Optional<UUID> object) {
            this(result, writers, List.of(source), object);
        }

        public Answer {
            writers = List.copyOf(writers);
            sources = List.copyOf(sources);
            if (sources.isEmpty()) throw new IllegalArgumentException();
        }

        /** A composite part cannot prove which source supplied a quote. */
        public SourceKind source() {
            return sources.size() == 1 ? sources.getFirst() : new SourceKind("work.part");
        }
    }

    /** The caller has checked ownership of the pin. Only a selected item can supply its connection. */
    public Answer pinned(
            PinnedSources.Access access,
            UUID cause,
            long item,
            ItemVersion revision,
            String operation,
            JsonNode input) {
        try {
            var root = bind(access, cause, item, revision);
            var answer = atRoot(root.read(), root.kind(), Long.toString(item), root.revision(), operation, input);
            root.check().run();
            return answer;
        } catch (SecurityException denied) {
            return new Answer(gap(Gap.REFUSED), List.of());
        }
    }

    public void saveCase(PinnedSources.Access access, UUID cause, long item, ItemVersion revision) {
        var root = bind(access, cause, item, revision);
        work.saveCase(
                root.read(), root.kind(), Long.toString(item), root.revision().value());
        root.check().run();
    }

    /** Compare a live version without looking up an earlier read or recording a new one. */
    public JsonNode current(
            PinnedSources.Access access,
            UUID check,
            long item,
            ItemVersion revision,
            String operation,
            JsonNode input) {
        if (access.savedCase() != null || access.ownerKind().equals("case")) return gap(Gap.REFUSED);
        try {
            var root = bind(access, check, item, revision);
            var result = atRoot(root.read(), root.kind(), Long.toString(item), root.revision(), operation, input, true);
            root.check().run();
            return result.result();
        } catch (SecurityException denied) {
            return gap(Gap.REFUSED);
        }
    }

    /** Rebind the original destination. A link can have lost access since the root was admitted. */
    public void requireVisible(
            PinnedSources.Access access, UUID cause, long item, ItemVersion revision, long viewer, Set<UUID> inputs) {
        var root = bind(access, cause, item, revision);
        work.requireVisible(root.read(), viewer, inputs);
        root.check().run();
    }

    private record Root(Read read, String kind, ProviderVersion revision, Runnable check) {}

    private Root bind(PinnedSources.Access access, UUID cause, long item, ItemVersion revision) {
        var selected = selected(access.workspaceId(), item);
        var root = selected.orElseThrow(SecurityException::new);
        long connection = Objects.requireNonNull(root.connectionId());
        var nativeRevision = revision.provider();
        boolean saved = access.savedCase() != null || access.ownerKind().equals("case");
        if (!saved && access.accountId() == 0) {
            var bound = readers.review(
                    access.workspaceId(), connection, root.kind(), Long.toString(item), nativeRevision.value());
            var reader = bound.reader();
            if (!reader.covers(bound.address())) throw new SecurityException();
            return new Root(new Read(reader, cause, WorkReads.Owner.TRACE), root.kind(), nativeRevision, () -> {
                if (!reader.covers(bound.address())
                        || !selected(access.workspaceId(), item).equals(selected)) throw new SecurityException();
            });
        }
        var reader = work.bind(
                access.workspaceId(),
                connection,
                access.accountId(),
                saved ? ItemReaders.Purpose.CASE : ItemReaders.Purpose.REVIEW);
        return new Root(
                new Read(reader, cause, saved ? WorkReads.Owner.CASE : WorkReads.Owner.TRACE),
                root.kind(),
                nativeRevision,
                () -> {});
    }

    private Optional<WorkItems.Stored> selected(long workspace, long item) {
        var roots = items.items(workspace, Set.of(item)).stream()
                .filter(row -> row.id() == item && row.removedAt() == null && row.connectionId() != null)
                .toList();
        return roots.size() == 1 ? Optional.of(roots.getFirst()) : Optional.empty();
    }

    /** A personal session can begin with discovery, before any work item has been selected. */
    public JsonNode personal(long workspace, long account, UUID cause, String operation, JsonNode input) {
        if (account <= 0) return gap(Gap.REFUSED);
        try {
            var reader = readers.personal(workspace, account);
            return invoke(new Read(reader, cause, WorkReads.Owner.TRACE), List.of(), operation, input);
        } catch (SecurityException denied) {
            return gap(Gap.REFUSED);
        }
    }

    /** Use the same destination and place checks as a shared read that follows a link. */
    public Set<String> readableLinks(long workspace, long item, long connection, Set<String> links) {
        if (links.isEmpty()) return Set.of();
        try {
            var root = selected(workspace, item).filter(row -> Objects.equals(row.connectionId(), connection));
            if (root.isEmpty()) return Set.of();
            var destination =
                    readers.shared(workspace, connection, root.orElseThrow().kind(), Long.toString(item));
            var reader = destination.reader();
            if (!reader.covers(destination.address())) return Set.of();
            var linked = readers.linked(reader);
            var readable = new TreeSet<String>();
            for (var link : links.stream().sorted().limit(20).toList()) {
                if (link.length() > 2048) continue;
                try {
                    var uri = URI.create(link);
                    if (uri.isAbsolute()
                            && linked.stream()
                                    .anyMatch(source -> source.resolve(uri).isPresent())) readable.add(link);
                } catch (IllegalArgumentException | SecurityException unavailable) {
                    // A malformed or hidden place leaves other citations usable.
                }
            }
            return reader.covers(destination.address()) && root.equals(selected(workspace, item))
                    ? Set.copyOf(readable)
                    : Set.of();
        } catch (SecurityException unavailable) {
            return Set.of();
        }
    }

    /** What people wrote where this item is discussed, for the session that answers there. */
    public Optional<ItemParts.Messages> messages(long workspace, long item) {
        try {
            return shared(workspace, item);
        } catch (SecurityException | ItemParts.AwayException unavailable) {
            return Optional.empty();
        }
    }

    private Optional<ItemParts.Messages> shared(long workspace, long item) {
        var root = selected(workspace, item).orElseThrow(SecurityException::new);
        var destination = readers.shared(
                workspace, Objects.requireNonNull(root.connectionId()), root.kind(), Long.toString(item));
        return destination
                .reader()
                .messages(destination.address())
                .filter(_ -> selected(workspace, item).equals(Optional.of(root)));
    }

    /**
     * What is left of the messages that a session was told. An item in no list was not read in time.
     *
     * @param gone deleted, or with other words now
     * @param unread the items that nobody can read now, so another try says the same
     * @param away the items whose tool gives no answer now, each with the time when the tool takes requests again, if
     *     it says so
     */
    public record Comparison(
            List<Told> gone, Set<String> compared, Set<String> unread, Map<String, Optional<Instant>> away) {}

    /** Each item can ask its tool, so this runs in no transaction. The caller waits 15 seconds for its answer. */
    private static final Duration COMPARE_TIME = Duration.ofSeconds(6);

    private static final int COMPARED_AT_ONCE = 8;

    /** Stands for the messages of a part that nobody could name when it was shown. */
    private static final String UNKNOWN = "unknown";

    /** @param account the person of a personal session; 0 for a session that writes for every reader */
    public Comparison compare(long workspace, long account, List<Told> told) {
        return compare(workspace, account, told, COMPARE_TIME);
    }

    Comparison compare(long workspace, long account, List<Told> told, Duration time) {
        var order = told.stream().map(Told::item).distinct().toList();
        var stored = items.items(workspace, order.stream().map(Long::valueOf).collect(Collectors.toSet())).stream()
                .filter(row -> row.removedAt() == null)
                .collect(Collectors.toMap(row -> Long.toString(row.id()), Function.identity()));
        var removed = order.stream().filter(item -> !stored.containsKey(item)).collect(Collectors.toSet());
        // Everything that people wrote there is gone too. The session drops its transcripts then, so no tool is asked.
        if (!removed.isEmpty())
            return new Comparison(
                    told.stream().filter(one -> removed.contains(one.item())).toList(), removed, Set.of(), Map.of());
        var rows = order.stream()
                .map(item -> Objects.requireNonNull(stored.get(item)))
                .toList();
        Function<WorkItems.Stored, Optional<ItemParts.Messages>> read;
        try {
            read = account == 0 ? row -> shared(workspace, row.id()) : personal(workspace, account);
        } catch (SecurityException denied) {
            return new Comparison(List.of(), Set.of(), Set.copyOf(order), Map.of());
        }
        var now = new HashMap<String, Map<String, Posted>>();
        var complete = new HashSet<String>();
        var compared = new HashSet<String>();
        var unread = new HashSet<String>();
        var away = new HashMap<String, Optional<Instant>>();
        for (var one : looked(rows, read, time)) {
            if (one.away() != null)
                away.put(one.item(), Optional.ofNullable(one.away().until()));
            else if (one.said() == null) unread.add(one.item());
            else {
                compared.add(one.item());
                complete.addAll(one.said().complete());
                for (var message : one.said().messages())
                    now.computeIfAbsent(message.item(), _ -> new HashMap<>()).put(message.id(), message);
            }
        }
        order.stream().filter(complete::contains).forEach(compared::add);
        unread.removeAll(compared);
        away.keySet().removeAll(compared);
        var gone = told.stream()
                .filter(one -> {
                    // No message has this name. The item can name other items in `complete`, and never itself.
                    if (one.id().equals(UNKNOWN)) return compared.contains(one.item());
                    var message = now.getOrDefault(one.item(), Map.of()).get(one.id());
                    return message == null ? complete.contains(one.item()) : !one.stands(message);
                })
                .toList();
        return new Comparison(gone, compared, unread, away);
    }

    /** @param said null while nobody can read it */
    private record Looked(String item, ItemParts.@Nullable Messages said, ItemParts.@Nullable AwayException away) {}

    /** Reads several items at the same time. What is not done in time is not in the answer. */
    private List<Looked> looked(
            List<WorkItems.Stored> rows, Function<WorkItems.Stored, Optional<ItemParts.Messages>> read, Duration time) {
        long end = System.nanoTime() + time.toNanos();
        var waiting = new ConcurrentLinkedQueue<>(rows);
        var done = new ConcurrentLinkedQueue<Looked>();
        // One read of a channel covers all its threads.
        Set<String> complete = ConcurrentHashMap.newKeySet();
        var limits = new ConcurrentHashMap<Long, ItemParts.AwayException>();
        Callable<Boolean> reads = OrganizationJobs.captureCall(() -> {
            for (var row = waiting.poll(); row != null && System.nanoTime() < end; row = waiting.poll()) {
                var item = Long.toString(row.id());
                if (complete.contains(item)) continue;
                var connection = row.connectionId();
                var limit = connection == null ? null : limits.get(connection);
                if (connection == null || limit != null) {
                    done.add(new Looked(item, null, limit));
                    continue;
                }
                var one = look(item, row, read);
                // Who was stopped at the end of the time did not find anything out.
                if (one.said() == null && System.nanoTime() >= end) break;
                if (one.said() != null) complete.addAll(one.said().complete());
                if (one.away() != null && one.away().until() != null) limits.put(connection, one.away());
                done.add(one);
            }
            return true;
        });
        try {
            comparisons.invokeAll(Collections.nCopies(COMPARED_AT_ONCE, reads), time.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
        return List.copyOf(done);
    }

    private static Looked look(
            String item, WorkItems.Stored row, Function<WorkItems.Stored, Optional<ItemParts.Messages>> read) {
        try {
            return new Looked(item, read.apply(row).orElse(null), null);
        } catch (ItemParts.AwayException away) {
            return new Looked(item, null, away);
        } catch (SecurityException denied) {
            return new Looked(item, null, null);
        } catch (RuntimeException failure) {
            log.warn(
                    "Could not compare a discussion: error={}",
                    failure.getClass().getSimpleName());
            return new Looked(item, null, null);
        }
    }

    @PreDestroy
    void stop() {
        comparisons.shutdownNow();
    }

    private Function<WorkItems.Stored, Optional<ItemParts.Messages>> personal(long workspace, long account) {
        var root = readers.personal(workspace, account);
        var all = Stream.concat(Stream.of(root), readers.linked(root).stream()).toList();
        return row -> all.stream()
                .filter(reader -> Objects.equals(reader.connectionId(), row.connectionId()))
                .findFirst()
                .flatMap(reader -> reader.messages(Address.item(row.kind(), Long.toString(row.id()))));
    }

    public JsonNode shared(long workspace, long item, UUID cause, String operation, JsonNode input) {
        try {
            var root = selected(workspace, item).orElseThrow(SecurityException::new);
            var destination = readers.shared(
                    workspace, Objects.requireNonNull(root.connectionId()), root.kind(), Long.toString(item));
            var reader = destination.reader();
            var address = destination.address();
            if (!reader.covers(address)) return gap(Gap.REFUSED);
            var read = new Read(reader, cause, WorkReads.Owner.TRACE);
            var answer = atRoot(
                    read,
                    address.kind(),
                    address.item(),
                    new ProviderVersion(address.version().orElseThrow(SecurityException::new)),
                    operation,
                    input);
            if (!reader.covers(address) || !selected(workspace, item).equals(Optional.of(root)))
                return gap(Gap.REFUSED);
            return answer.result();
        } catch (SecurityException denied) {
            return gap(Gap.REFUSED);
        }
    }

    /** What the host keeps of an answer beside the answer: whom it shows, and the stored object of an open. */
    private record Answered(List<PersonIdentity> people, Optional<UUID> object) {}

    private Answer atRoot(
            Read read, String name, String item, ProviderVersion revision, String operation, JsonNode input) {
        return atRoot(read, name, item, revision, operation, input, false);
    }

    private Answer atRoot(
            Read read,
            String name,
            String item,
            ProviderVersion revision,
            String operation,
            JsonNode input,
            boolean compare) {
        var kind = read.reader().kinds().get(name);
        if (kind == null) return new Answer(gap(Gap.REFUSED), List.of());
        // The item and each part that its version fixes are read at the bound version.
        var whole = Address.item(name, item).at(revision.value());
        var fixed = new ArrayList<Address>();
        fixed.add(whole);
        kind.parts().keySet().stream()
                .filter(type -> !kind.ownVersion(type))
                .forEach(type -> fixed.add(whole.parts(type)));
        String token = input.path("item").asString("");
        boolean bare = token.equals(item);
        // A candidate can name the same item on a different connection. Only this import is the reviewed work.
        boolean rootToken = bare || token.equals("item:" + item) || token.equals(reference(read.reader(), item));
        var args =
                bare && input instanceof ObjectNode fields ? fields.deepCopy().put("item", "item:" + item) : input;
        if (rootToken
                && operation.equals("follow")
                && !descriptors.permitsFollow(
                        name,
                        input.path("partType").asString(""),
                        input.path("relation").asString(""))) return new Answer(gap(Gap.UNSUPPORTED), List.of());
        var answered = new ArrayList<Answered>();
        var connection = new AtomicReference<@Nullable Long>();
        var answer =
                invoke(read, rootToken ? fixed : List.of(), operation, args, answered::add, connection::set, compare);
        var shown = answered.stream().findFirst();
        var writers = shown.map(Answered::people).orElse(List.of());
        var object = shown.flatMap(Answered::object);
        // One name for one item: a run that opens a part from a list must not seem to open a linked item.
        if (bare && answer instanceof ObjectNode value) {
            if (value.has("item")) value.put("item", item);
            var own = reference(read.reader(), item);
            for (var entry : value.path("items"))
                if (entry instanceof ObjectNode named
                        && own.equals(named.path("item").asString(""))) named.put("item", item);
        }
        // A linked item or an independent part can change while the reviewed revision stays the same.
        var fixedVersion = rootToken && (operation.equals("open") || operation.equals("search"))
                ? fixed.stream()
                        .filter(address -> address.partType()
                                .map(PartType::wire)
                                .orElse("")
                                .equals(input.path("partType").asString("")))
                        .findFirst()
                        .flatMap(Address::version)
                : Optional.<String>empty();
        // An open of the versions names no part type. It counts for the source of the versions.
        String opens = operation.equals("open") && input.path("versions").asBoolean(false)
                ? ReviewPart.VERSIONS
                : input.path("partType").asString("");
        var sources = rootToken && answer.path("state").asString("").equals("opened")
                ? descriptors.openedSources(name, opens)
                : List.<SourceKind>of();
        return new Answer(
                answer,
                writers,
                sources.isEmpty() ? List.of(new SourceKind("work.part")) : sources,
                object,
                fixedVersion,
                connection.get());
    }

    private static JsonNode versionOf(String version) {
        return JSON.createObjectNode().put("state", "opened").put("version", version);
    }

    /** Fixed addresses are the event and previously resolved parts of this Run or turn. */
    public JsonNode invoke(Read read, List<Address> fixed, String operation, JsonNode input) {
        return invoke(read, fixed, operation, input, _ -> {}, _ -> {}, false);
    }

    private JsonNode invoke(
            Read read,
            List<Address> fixed,
            String operation,
            JsonNode input,
            Consumer<Answered> onAnswer,
            Consumer<Long> onConnection,
            boolean compare) {
        if (!valid(inputs.path(operation), input)) return gap(Gap.UNSUPPORTED);
        try {
            var root = read.reader();
            var connections = new TreeMap<Long, Authorized>();
            connections.put(root.connectionId(), root);
            readers.linked(root).forEach(reader -> connections.put(reader.connectionId(), reader));
            var cursor = input.path("cursor").asString("0");
            var parsed = Page.from(cursor);
            if (parsed.isEmpty()) return gap(Gap.UNSUPPORTED);
            var page = parsed.get();
            if (operation.equals("find") && read.saved()) {
                var wanted = input.required("kind").asString();
                if (!input.required("filter").asString().isEmpty()) return gap(Gap.UNAVAILABLE);
                var held = new ArrayList<ItemParts.Located>();
                for (var reader : connections.values()) {
                    var bound = new Read(reader, read.cause(), read.owner());
                    for (var ref : work.references(bound)) {
                        var address = ref.address();
                        if (address.kind().equals(wanted) && address.partType().isEmpty())
                            held.add(new ItemParts.Located(reader.connectionId(), address));
                    }
                }
                int end = page.offset() + page.limit();
                return list(
                        connections,
                        new Matches(
                                held.stream()
                                        .skip(page.offset())
                                        .limit(page.limit())
                                        .toList(),
                                Optional.of(Gap.INCOMPLETE),
                                held.size() > end ? Optional.of(new Page(end, page.limit())) : Optional.empty(),
                                Optional.empty()));
            }
            if (operation.equals("find")) return find(connections, input, page);

            String token = input.required("item").asString();
            if (!token.matches("item:[1-9][0-9]{0,18}(:[a-f0-9]{64})?")) return gap(Gap.REFUSED);
            var id = token.split(":", 3)[1];
            long item = Long.parseLong(id);
            var kind = items.kinds(root.workspaceId(), Set.of(item)).get(item);
            if (kind == null) return gap(Gap.REFUSED);
            var source = connections.values().stream()
                    .filter(reader -> reader.kinds().containsKey(kind))
                    .filter(reader -> token.equals(reference(reader, id))
                            || (token.equals("item:" + id) && reader.connectionId() == root.connectionId()))
                    .findFirst()
                    .orElseThrow(SecurityException::new);
            onConnection.accept(source.connectionId());
            var declaration = source.kinds().get(kind);
            if (declaration == null) return gap(Gap.REFUSED);
            var type = optional(input, "partType").flatMap(PartType::find);
            if (input.has("partType")
                    && type.filter(declaration.parts()::containsKey).isEmpty())
                return unknown(
                        "partType",
                        declaration.parts().keySet().stream()
                                .map(PartType::wire)
                                .toList());
            var key = optional(input, "partKey");
            var version = compare ? Optional.<String>empty() : optional(input, "version");
            for (var bound : fixed) {
                if (!bound.kind().equals(kind)
                        || !bound.item().equals(id)
                        || !bound.partType().equals(type)
                        || (bound.partKey().isPresent() && !bound.partKey().equals(key))) continue;
                if (bound.version().isEmpty()
                        || (version.isPresent()
                                && !version.equals(bound.version())
                                // A change has two ends. The bound version is its head.
                                && !version.flatMap(ItemParts.Change::of)
                                        .map(ItemParts.Change::head)
                                        .equals(bound.version()))) return gap(Gap.REFUSED);
                if (version.isEmpty()) version = bound.version();
            }
            if (operation.equals("search")) {
                var text = input.required("text").asString();
                if (text.isBlank() && (!text.isEmpty() || version.isEmpty() || type.isEmpty() || key.isPresent()))
                    return gap(Gap.UNSUPPORTED);
            }
            var bound = new Read(source, read.cause(), read.owner());
            Address requested;
            try {
                // The one parser of a reference. A tool call cannot name a member without what it is in.
                requested = Address.of(
                        kind,
                        id,
                        type.map(PartType::wire).orElse(null),
                        key.orElse(null),
                        operation.equals("open") ? optional(input, "field").orElse(null) : null,
                        operation.equals("open") && input.has("location")
                                ? JSON.treeToValue(input.path("location"), Location.class)
                                : null,
                        version.orElse(null));
            } catch (IllegalArgumentException | JacksonException invalid) {
                return gap(Gap.UNSUPPORTED);
            }
            boolean picture =
                    operation.equals("open") && input.path("as").asString("").equals("picture");
            boolean versions =
                    operation.equals("open") && input.path("versions").asBoolean(false);
            if (picture && versions) return gap(Gap.UNSUPPORTED);
            var prior = compare || picture || versions || operation.equals("history")
                    ? Optional.<WorkReads.Reference>empty()
                    : work.previous(bound, requested);
            var address = prior.map(WorkReads.Reference::address).orElse(requested);
            if (!source.covers(address)) return gap(Gap.REFUSED);
            // The grant and the pinned revision also fix a search of its immutable parts, including an empty page.
            if (compare && operation.equals("search") && address.version().isPresent())
                return JSON.createObjectNode()
                        .put("state", "fixed")
                        .put("version", address.version().orElseThrow());
            return switch (operation) {
                case "open" -> {
                    if (compare) {
                        var before = source.visibility(address);
                        if (before.isEmpty()) yield gap(Gap.REFUSED);
                        if (address.version().isPresent())
                            yield versionOf(address.version().orElseThrow());
                        var now = source.open(address);
                        if (!before.equals(source.visibility(address))) yield gap(Gap.REFUSED);
                        yield switch (now) {
                            case Content content ->
                                content.gap().isPresent()
                                        ? gap(content.gap().orElseThrow())
                                        : versionOf(content.value().version());
                            case Gap reason -> gap(reason);
                        };
                    }
                    boolean talk = !picture
                            && !versions
                            && inSession(source)
                            && address.partType().equals(Optional.of(PartType.COMMENT));
                    // Before the part. So an edit between the two reads shows as a change, and never the other way.
                    var said = talk ? said(source, address) : Optional.<ItemParts.Messages>empty();
                    var opened = picture
                            ? work.picture(bound, address)
                            : versions
                                    ? work.versions(bound, address)
                                    : prior.isPresent() ? work.open(bound, prior.get()) : work.open(bound, address);
                    var answer = open(source, opened, page.offset(), token, onAnswer);
                    if (talk && answer instanceof ObjectNode shown) told(shown, address, said);
                    code(source, address, answer);
                    yield answer;
                }
                case "search" -> {
                    var answer = list(
                            connections,
                            local(
                                    source,
                                    work.search(
                                            bound,
                                            new Search(
                                                    address,
                                                    input.required("text").asString(),
                                                    page))));
                    code(source, address, answer);
                    yield answer;
                }
                case "follow" -> {
                    var relation = input.required("relation").asString();
                    var names = relations(declaration);
                    if (!names.containsKey(relation)) yield unknown("relation", new TreeSet<>(names.keySet()));
                    if (compare && (relation.equals("links") || relation.equals("mentions"))) yield gap(Gap.INCOMPLETE);
                    yield list(
                            connections,
                            work.follow(
                                    bound,
                                    new Follow(
                                            address,
                                            relation,
                                            input.path("incoming").asBoolean(false),
                                            page)));
                }
                case "history" -> {
                    // Newer events move the recorded ones down the list, so a comparison looks further.
                    var length = compare ? new Page(page.offset(), 100) : page;
                    var query = new History(address, time(input, "after"), time(input, "before"), length);
                    yield events(source, work.history(bound, query), token, onAnswer);
                }
                default -> gap(Gap.UNSUPPORTED);
            };
        } catch (SecurityException denied) {
            return gap(Gap.REFUSED);
        } catch (ItemParts.AwayException away) {
            // A session asks again. Without this it cannot tell a tool that is down from words that are gone.
            return gap(Gap.UNAVAILABLE).put("away", true);
        } catch (IllegalArgumentException invalid) {
            return gap(Gap.UNSUPPORTED);
        }
    }

    private static Optional<Instant> time(JsonNode input, String field) {
        try {
            return optional(input, field).map(Instant::parse);
        } catch (DateTimeParseException invalid) {
            throw new IllegalArgumentException("Expected a time in UTC", invalid);
        }
    }

    private static boolean inSession(Authorized source) {
        return Set.of("SHARED", "PERSONAL").contains(source.purpose());
    }

    /**
     * Names the repository whose code or history this answer shows. A session records it, because code is the work of more
     * people than its change names. Empty when no stored row says which repository it is.
     */
    private void code(Authorized source, Address address, JsonNode answer) {
        if (!inSession(source)
                || address.partType().filter(CODE::contains).isEmpty()
                || !(answer instanceof ObjectNode shown)
                || shown.path("state").asString("").equals("gap")) return;
        shown.put(
                "code",
                recorded.repositoryItem(source.workspaceId(), Long.parseLong(address.item()))
                        .map(Object::toString)
                        .orElse(""));
    }

    private static Optional<ItemParts.Messages> said(Authorized source, Address address) {
        try {
            return source.messages(address);
        } catch (ItemParts.AwayException unavailable) {
            return Optional.empty();
        }
    }

    /** Names the messages that the opened part shows. Only the runtime reads this, to ask for them again later. */
    private static void told(ObjectNode answer, Address address, Optional<ItemParts.Messages> said) {
        if (!answer.path("state").asString("").equals("opened")) return;
        var into = answer.putArray("told");
        if (said.isEmpty()) {
            // Nobody knows which messages these are. No message has this name, so the next comparison ends the copy.
            into.addObject().put("item", address.item()).put("id", UNKNOWN).put("words", "");
            return;
        }
        var keys = new HashSet<String>();
        address.partKey().ifPresent(keys::add);
        answer.path("content").forEach(shown -> keys.add(shown.path("partKey").asString("")));
        for (var message : said.get().messages()) {
            // A comment of a submitted review belongs to its pull request. An event and a comparison name that one.
            if (!keys.contains(message.id())) continue;
            var one = Told.of(message, null);
            into.addObject().put("item", one.item()).put("id", one.id()).put("words", one.words());
        }
    }

    private static Matches local(Authorized source, ItemParts.Candidates found) {
        return new Matches(
                found.items().stream()
                        .map(address -> new ItemParts.Located(source.connectionId(), address))
                        .toList(),
                found.gap(),
                found.next(),
                found.completeAt());
    }

    private JsonNode find(Map<Long, Authorized> connections, JsonNode input, Page page) {
        var query = new Find(
                input.required("kind").asString(), input.required("filter").asString(), page);
        var candidates = connections.values().stream()
                .filter(r -> r.kinds().containsKey(query.kind()))
                .toList();
        if (candidates.isEmpty())
            return unknown(
                    "kind",
                    connections.values().stream()
                            .flatMap(reader -> reader.kinds().keySet().stream())
                            .collect(Collectors.toSet()));
        var first = candidates.getFirst();
        if (candidates.stream().anyMatch(reader -> !reader.provider().equals(first.provider())))
            return gap(Gap.UNSUPPORTED);
        var matches = candidates.size() == 1
                ? local(first, first.find(query))
                : work.find(
                        first.workspaceId(),
                        first.provider(),
                        first.accountId(),
                        ItemReaders.Purpose.valueOf(first.purpose()),
                        query);
        var result = list(connections, matches);
        if (!query.filter().isBlank() && matches.gap().equals(Optional.of(Gap.INCOMPLETE))) {
            var skipped = Objects.requireNonNull(first.kinds().get(query.kind()))
                    .help()
                    .notSearched();
            if (!skipped.isEmpty()) result.set("notSearched", JSON.valueToTree(skipped));
        }
        return result;
    }

    private JsonNode open(
            Authorized reader, WorkReads.Result result, int offset, String token, Consumer<Answered> onAnswer) {
        if (result instanceof Unread unread) return gap(unread.reason());
        var opened = (Opened) result;
        onAnswer.accept(
                new Answered(opened.writers(), Optional.of(opened.reference().object())));
        var address = opened.reference().address();
        var answer = describe(reader, address);
        names(reader, Map.of(address, List.of(answer)));
        answer.put("item", token)
                .put("state", "opened")
                .put("evidence", opened.reference().object().toString());
        return page(answer, opened.content(), opened.image(), opened.gap(), opened.missing(), offset, accounts(reader));
    }

    private Function<PersonIdentity, Optional<String>> accounts(Authorized reader) {
        return person -> people.accountFor(person)
                .filter(account ->
                        members.activeRole(reader.workspaceId(), account).isPresent())
                .map(Object::toString);
    }

    private JsonNode events(Authorized reader, WorkReads.Past past, String token, Consumer<Answered> onAnswer) {
        if (past instanceof Unread unread) return gap(unread.reason());
        var events = (WorkReads.Events) past;
        onAnswer.accept(new Answered(
                events.events().stream()
                        .flatMap(event -> event.people().stream())
                        .distinct()
                        .toList(),
                Optional.empty()));
        var accounts = accounts(reader);
        var answer = JSON.createObjectNode()
                .put("state", "events")
                .put("item", token)
                .put("since", events.since().toString());
        var list = answer.putArray("events");
        for (var event : events.events()) {
            var entry = list.addObject().put("event", event.name()).put("label", event.label());
            event.part()
                    .flatMap(Address::part)
                    .ifPresent(part ->
                            entry.put("partType", part.partType().wire()).put("partKey", part.partKey()));
            event.version().ifPresent(version -> entry.put("version", version));
            event.occurredAt().ifPresent(time -> entry.put("time", time.toString()));
            entry.put("recorded", event.recordedAt().toString());
            event.by().ifPresent(person -> person(accounts, person, entry.putObject("by")));
            event.onBehalfOf().ifPresent(person -> person(accounts, person, entry.putObject("onBehalfOf")));
            var changes = entry.putArray("changes");
            for (var change : event.changes()) {
                var side = changes.addObject().put("field", change.field()).put("side", lower(change.side()));
                change.value().ifPresent(value -> side.put("value", value));
                change.person().ifPresent(person -> person(accounts, person, side.putObject("person")));
                change.item()
                        .ifPresent(item ->
                                side.put("item", reference(reader, item.item())).put("kind", item.kind()));
            }
        }
        events.next().ifPresent(page -> answer.put("cursor", Integer.toString(page.offset())));
        // A tool can fail to report an event, so this list is never known to be whole.
        return answer.put("gap", lower(Gap.INCOMPLETE));
    }

    private static void person(
            Function<PersonIdentity, Optional<String>> accounts, ItemHistory.Person person, ObjectNode entry) {
        identity(accounts, person.identity(), person.name().orElse(null), entry);
    }

    /** The same part and page boundary produce the same passages when a Review verifies its stored reads. */
    public static JsonNode page(
            ObjectNode answer,
            ItemContent value,
            Optional<WorkReads.Image> imageBytes,
            Optional<Gap> gap,
            Optional<String> missing,
            int offset,
            Function<PersonIdentity, Optional<String>> accounts) {
        if (offset == 0) {
            if (!value.fields().isEmpty()) answer.set("fields", JSON.valueToTree(new TreeMap<>(value.fields())));
            if (!value.people().isEmpty()) {
                var people = answer.putArray("people");
                for (var person : value.people()) {
                    var entry = people.addObject().put("role", person.role());
                    identity(accounts, person.identity(), person.name(), entry);
                }
            }
            if (!value.counts().isEmpty()) {
                var counts = answer.putObject("counts");
                value.counts().entrySet().stream()
                        .sorted(Map.Entry.comparingByKey(Comparator.comparing(PartType::wire)))
                        .forEach(count -> counts.put(count.getKey().wire(), count.getValue()));
            }
            // Absent means that the versions were not asked for. An empty list means that there are none.
            value.versions().ifPresent(saved -> {
                var versions = answer.putArray("versions");
                for (var version : saved) {
                    var entry = versions.addObject().put("id", version.id());
                    if (version.time() != null) entry.put("time", version.time().toString());
                    if (version.name() != null) entry.put("name", version.name());
                    var author = version.author();
                    if (author != null) identity(accounts, author, null, entry.putObject("author"));
                }
            });
        }
        var content = answer.putArray("content");
        int position = 0;
        int remaining = 32 * 1024;
        for (var part : value.parts()) {
            var text = part.content();
            int start = 0;
            do {
                int end = Math.min(start + 32 * 1024, text.length());
                if (end < text.length() && Character.isLowSurrogate(text.charAt(end))) end--;
                if (position >= offset) {
                    if (content.size() == 25 || end - start > remaining) {
                        return answer.put("cursor", Integer.toString(position)).put("gap", "incomplete");
                    }
                    var entry = content.addObject()
                            .put("partType", part.partType().wire())
                            .put("partKey", part.partKey())
                            .put("version", part.version())
                            .put("format", lower(part.format()))
                            .put("content", text.substring(start, end));
                    // What the provider says about the part comes with its first passage.
                    if (start == 0) {
                        if (!part.fields().isEmpty())
                            entry.set("fields", JSON.valueToTree(new TreeMap<>(part.fields())));
                        var by = part.by();
                        // The contract of a read has no writer without a time.
                        if (by != null && by.time() != null) {
                            var writer = entry.putObject("writer");
                            identity(accounts, by.writer(), by.name(), writer);
                            writer.put("time", by.time().toString());
                        }
                        if (part.parent() != null) entry.set("parent", JSON.valueToTree(part.parent()));
                        if (part.about() != null) entry.set("about", JSON.valueToTree(part.about()));
                        if (part.aboutNow() != null) entry.set("aboutNow", JSON.valueToTree(part.aboutNow()));
                    }
                    remaining -= end - start;
                }
                start = end;
                position++;
            } while (start < text.length());
        }
        if (offset > 0 && offset >= position) return gap(Gap.UNSUPPORTED);
        if (offset == 0)
            imageBytes.ifPresent(image -> answer.putObject("image")
                    .put("mimeType", image.mimeType())
                    .put("data", Base64.getEncoder().encodeToString(image.data()))
                    .put("sha256", image.sha256()));
        gap.ifPresent(reason -> answer.put("gap", lower(reason)));
        missing.ifPresent(what -> answer.put("missing", what));
        return answer;
    }

    private static void identity(
            Function<PersonIdentity, Optional<String>> accounts,
            PersonIdentity actor,
            @Nullable String name,
            ObjectNode entry) {
        entry.put("serverId", Long.toString(actor.serverId())).put("subject", actor.subject());
        if (actor.teamId() != null) entry.put("teamId", actor.teamId());
        if (name != null) entry.put("name", name);
        accounts.apply(actor).ifPresent(account -> entry.put("accountId", account));
    }

    private ObjectNode list(Map<Long, Authorized> connections, Matches matches) {
        if (matches.items().isEmpty()
                && matches.gap().isPresent()
                && matches.next().isEmpty()) return gap(matches.gap().orElseThrow());
        var result = JSON.createObjectNode().put("state", "candidates");
        var items = result.putArray("items");
        var batches = new HashMap<Authorized, Map<Address, List<ObjectNode>>>();
        for (var match : matches.items()) {
            var source = connections.get(match.connectionId());
            if (source == null) return gap(Gap.REFUSED);
            var item = describe(source, match.address());
            batches.computeIfAbsent(source, _ -> new HashMap<>())
                    .computeIfAbsent(match.address(), _ -> new ArrayList<>())
                    .add(item);
            // For a relation: the parts of the item that state it, and what the provider says about it.
            if (!match.from().isEmpty()) item.set("from", JSON.valueToTree(match.from()));
            if (!match.fields().isEmpty()) item.set("fields", JSON.valueToTree(new TreeMap<>(match.fields())));
            items.add(item);
        }
        batches.forEach(this::names);
        matches.next().ifPresent(page -> result.put("cursor", Integer.toString(page.offset())));
        matches.gap().ifPresent(reason -> result.put("gap", lower(reason)));
        matches.completeAt().ifPresent(version -> result.put("completeAt", version));
        return result;
    }

    /** Look up model-safe labels in batches scoped to the connection whose reader admitted the address. */
    private void names(Authorized source, Map<Address, List<ObjectNode>> batch) {
        if (source.purpose().equals("CASE")) return;
        var refs = new HashMap<Address, ItemRef>();
        for (var address : batch.keySet()) {
            descriptors.all().stream()
                    .map(ItemDescriptor::kind)
                    .filter(kind -> kind.value().equals(address.kind()) && !kind.isCapturedWork())
                    .findFirst()
                    .ifPresent(kind -> refs.put(
                            address,
                            new ItemRef(
                                    source.workspaceId(),
                                    Long.parseLong(address.item()),
                                    kind,
                                    source.connectionId())));
        }
        if (refs.isEmpty()) return;
        try {
            if (!refs.keySet().stream().allMatch(source::covers)) throw new SecurityException();
            var visible = labels.modelLabels(source, Set.copyOf(refs.values()));
            batch.forEach((address, entries) -> {
                var ref = refs.get(address);
                if (ref == null) return;
                var label = visible.get(ref.itemId());
                if (label == null) return;
                if (!source.covers(address)) throw new SecurityException();
                for (var entry : entries) {
                    entry.put("title", label.title());
                    if (label.number() != null) entry.put("nativeKey", label.label());
                    var url = label.url();
                    if (url != null && publicLink(url)) entry.put("link", url);
                }
            });
        } catch (ItemCaptureException gone) {
            throw new SecurityException(gone);
        }
    }

    private static boolean publicLink(String value) {
        try {
            var uri = URI.create(value);
            return uri.getHost() != null
                    && uri.getRawUserInfo() == null
                    && ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()));
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }

    private static Map<String, String> relations(ItemParts.Kind type) {
        var names = new TreeMap<>(type.relations());
        names.putIfAbsent("mentions", "Follow references from this part, or find work that refers to it.");
        names.putIfAbsent("links", names.get("mentions"));
        return names;
    }

    private static ObjectNode describe(Authorized reader, Address address) {
        var type = reader.describe(address).orElseThrow(SecurityException::new);
        var result = JSON.createObjectNode()
                .put("item", reference(reader, address.item()))
                .put("kind", address.kind())
                .put("common", type.common())
                .put("instructions", type.help().instructions())
                .put("filterHelp", type.help().filter());
        var types = result.putObject("partTypes");
        type.parts().entrySet().stream()
                .sorted(Map.Entry.comparingByKey(Comparator.comparing(PartType::wire)))
                .forEach(part -> types.put(part.getKey().wire(), part.getValue().help()));
        result.set("relations", JSON.valueToTree(relations(type)));
        address.partType().ifPresent(v -> result.put("partType", v.wire()));
        address.partKey().ifPresent(v -> result.put("partKey", v));
        address.field().ifPresent(v -> result.put("field", v));
        address.location().ifPresent(v -> result.set("location", JSON.valueToTree(v)));
        address.version().ifPresent(v -> result.put("version", v));
        return result;
    }

    /** Select the same import after following a link. This is a locator, never a grant. */
    private static String reference(Authorized reader, String item) {
        return "item:" + item + ":"
                + new CanonicalDigest()
                        .add(Long.toString(reader.workspaceId()))
                        .add(Long.toString(reader.connectionId()))
                        .add(item)
                        .hex();
    }

    private static Optional<String> optional(JsonNode input, String field) {
        return input.has(field) ? Optional.of(input.required(field).asString()) : Optional.empty();
    }

    private static String lower(Enum<?> value) {
        return value.name().toLowerCase(Locale.ROOT);
    }

    private static ObjectNode gap(Gap reason) {
        return JSON.createObjectNode().put("state", "gap").put("reason", lower(reason));
    }

    private static JsonNode unknown(String field, Collection<String> names) {
        return gap(Gap.UNSUPPORTED)
                .put("field", field)
                .set("valid", JSON.valueToTree(names.stream().sorted().toList()));
    }

    /** The inputs are strings, booleans, numbers and one level of objects, as the schema of the runtime says. */
    private static boolean valid(JsonNode schema, JsonNode input) {
        if (!schema.isObject() || !input.isObject()) return false;
        for (var field : schema.path("required")) if (!input.has(field.asString())) return false;
        var fields = schema.required("properties");
        for (var entry : input.properties()) {
            var rule = fields.get(entry.getKey());
            if (rule == null) return false;
            var value = entry.getValue();
            switch (rule.path("type").asString("string")) {
                case "boolean" -> {
                    if (!value.isBoolean()) return false;
                }
                case "integer" -> {
                    if (!value.isIntegralNumber() || !value.canConvertToInt()) return false;
                }
                case "number" -> {
                    if (!value.isNumber()) return false;
                }
                case "object" -> {
                    if (!valid(rule, value)) return false;
                }
                default -> {
                    if (!value.isString()) return false;
                    var text = value.asString();
                    if (text.codePointCount(0, text.length())
                                    > rule.path("maxLength").asInt(1024)
                            || (rule.has("minLength") && text.isBlank())
                            || (rule.has("enum") && !contains(rule.required("enum"), text))) return false;
                }
            }
        }
        return true;
    }

    private static boolean contains(JsonNode values, String text) {
        for (var value : values) if (text.equals(value.asString())) return true;
        return false;
    }
}
