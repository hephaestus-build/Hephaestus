package de.tum.cit.aet.hephaestus.context.evidence;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent.Byline;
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
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceKind;
import de.tum.cit.aet.hephaestus.context.entities.items.contract.WorkItems;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.RegisteredItemLabels;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RecordedScmWork;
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
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Collections;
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
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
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
    /** The parts of a change that show the files or the commits of its repository. */
    private static final Set<String> CODE = Set.of("repository", "change", "commits");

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

    /** A writer is an erasure dependency. Only the result goes to the runtime. */
    public record Answer(
            JsonNode result,
            @JsonIgnore List<PersonIdentity> writers,
            @JsonIgnore List<SourceKind> sources,
            @JsonIgnore Optional<UUID> object,
            @JsonIgnore Optional<String> fixedVersion) {
        public Answer(JsonNode result, List<PersonIdentity> writers, List<SourceKind> sources, Optional<UUID> object) {
            this(result, writers, sources, object, Optional.empty());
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
        var nativeRevision = descriptors.all().stream()
                .filter(descriptor -> descriptor.kind().value().equals(root.kind()))
                .findFirst()
                .map(descriptor -> descriptor.providerVersion(revision))
                .orElseGet(() -> new ProviderVersion(revision.value()));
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
    public Optional<ItemParts.Messages> discussion(long workspace, long item) {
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
                .discussion(destination.address())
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
                .flatMap(reader -> reader.discussionPart(row.kind())
                        .flatMap(part -> reader.discussion(new Address(
                                row.kind(), Long.toString(row.id()), part, Optional.empty(), Optional.empty()))));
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
        var fixed = kind.parts().keySet().stream()
                .filter(part -> !kind.independentVersions().contains(part))
                .map(part -> new Address(name, item, part, Optional.empty(), Optional.of(revision.value())))
                .toList();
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
                        input.path("part").asString(""),
                        input.path("relation").asString(""))) return new Answer(gap(Gap.UNSUPPORTED), List.of());
        var opened = new ArrayList<Opened>();
        var answer = invoke(read, rootToken ? fixed : List.of(), operation, args, opened::add, compare);
        var part = opened.stream().findFirst();
        var writers = part.map(Opened::writers).orElse(List.of());
        var object = part.map(value -> value.reference().object());
        if (bare && answer instanceof ObjectNode value && value.has("item")) value.put("item", item);
        // A linked item or an independent part can change while the reviewed revision stays the same.
        var fixedVersion = rootToken && (operation.equals("open") || operation.equals("search"))
                ? fixed.stream()
                        .filter(address ->
                                address.part().equals(input.path("part").asString("")))
                        .findFirst()
                        .flatMap(Address::version)
                : Optional.<String>empty();
        var sources = rootToken && answer.path("state").asString("").equals("opened")
                ? descriptors.openedSources(name, input.required("part").asString())
                : List.<SourceKind>of();
        return new Answer(
                answer,
                writers,
                sources.isEmpty() ? List.of(new SourceKind("work.part")) : sources,
                object,
                fixedVersion);
    }

    private static JsonNode versionOf(String version) {
        return JSON.createObjectNode().put("state", "opened").put("version", version);
    }

    /** Fixed addresses are the event and previously resolved parts of this Run or turn. */
    public JsonNode invoke(Read read, List<Address> fixed, String operation, JsonNode input) {
        return invoke(read, fixed, operation, input, _ -> {}, false);
    }

    private JsonNode invoke(
            Read read,
            List<Address> fixed,
            String operation,
            JsonNode input,
            Consumer<Opened> onOpen,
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
                        if (address.kind().equals(wanted) && address.member().isEmpty())
                            held.add(new ItemParts.Located(reader.connectionId(), address, Optional.empty()));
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
            var part = input.required("part").asString();
            var declaration = source.kinds().get(kind);
            if (declaration == null) return gap(Gap.REFUSED);
            if (!declaration.parts().containsKey(part))
                return unknown("part", declaration.parts().keySet());
            var member = optional(input, "member");
            var version = compare ? Optional.<String>empty() : optional(input, "version");
            for (var bound : fixed) {
                if (!bound.kind().equals(kind)
                        || !bound.item().equals(id)
                        || !bound.part().equals(part)
                        || (bound.member().isPresent() && !bound.member().equals(member))) continue;
                if (bound.version().isEmpty() || (version.isPresent() && !version.equals(bound.version())))
                    return gap(Gap.REFUSED);
                version = bound.version();
            }
            if (operation.equals("search")) {
                var text = input.required("text").asString();
                if (text.isBlank() && (!text.isEmpty() || version.isEmpty())) return gap(Gap.UNSUPPORTED);
            }
            var bound = new Read(source, read.cause(), read.owner());
            var requested = new Address(kind, id, part, member, version);
            var prior = compare ? Optional.<WorkReads.Reference>empty() : work.previous(bound, requested);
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
                    boolean talk =
                            inSession(source) && source.discussionPart(kind).equals(Optional.of(part));
                    // Before the part. So an edit between the two reads shows as a change, and never the other way.
                    var said = talk ? said(source, address) : Optional.<ItemParts.Messages>empty();
                    var opened = prior.isPresent() ? work.open(bound, prior.get()) : work.open(bound, address);
                    var answer = open(source, opened, page.offset(), token, onOpen);
                    if (talk && answer instanceof ObjectNode shown) told(shown, address, said);
                    code(source, address, answer);
                    yield answer;
                }
                case "search" -> {
                    var answer = list(
                            connections,
                            Matches.local(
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
                default -> gap(Gap.UNSUPPORTED);
            };
        } catch (SecurityException denied) {
            return gap(Gap.REFUSED);
        } catch (ItemParts.AwayException away) {
            // A session asks again. Without this it cannot tell a tool that is down from words that are gone.
            return gap(Gap.UNAVAILABLE).put("away", true);
        } catch (NumberFormatException invalid) {
            return gap(Gap.UNSUPPORTED);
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
                || !CODE.contains(address.part())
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
            return source.discussion(address);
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
        var places = new HashSet<String>();
        address.member().ifPresent(places::add);
        answer.path("content").forEach(shown -> places.add(shown.path("place").asString("")));
        for (var message : said.get().messages()) {
            // A comment of a submitted review belongs to its pull request. An event and a comparison name that one.
            if (places.stream().noneMatch(place -> place.equals(message.id()) || place.startsWith(message.id() + ":")))
                continue;
            var one = Told.of(message, null);
            into.addObject().put("item", one.item()).put("id", one.id()).put("words", one.words());
        }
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
                ? Matches.local(first, first.find(query))
                : work.find(
                        first.workspaceId(),
                        first.provider(),
                        first.accountId(),
                        ItemReaders.Purpose.valueOf(first.purpose()),
                        query);
        var result = list(connections, matches);
        if (!query.filter().isBlank() && matches.gap().equals(Optional.of(Gap.INCOMPLETE))) {
            var skipped =
                    Objects.requireNonNull(first.kinds().get(query.kind())).notSearched();
            if (!skipped.isEmpty()) result.set("notSearched", JSON.valueToTree(skipped));
        }
        return result;
    }

    private JsonNode open(
            Authorized reader, WorkReads.Result result, int offset, String token, Consumer<Opened> onOpen) {
        if (result instanceof Unread unread) return gap(unread.reason());
        var opened = (Opened) result;
        onOpen.accept(opened);
        var address = opened.reference().address();
        var answer = describe(reader, address);
        names(reader, Map.of(address, List.of(answer)));
        answer.put("item", token)
                .put("state", "opened")
                .put("evidence", opened.reference().object().toString());
        return page(
                answer,
                opened.content(),
                opened.image(),
                opened.gap(),
                offset,
                writer -> people.accountFor(writer)
                        .filter(account -> members.activeRole(reader.workspaceId(), account)
                                .isPresent())
                        .map(Object::toString));
    }

    /** The same part and page boundary produce the same passages when a Review verifies its stored reads. */
    public static JsonNode page(
            ObjectNode answer,
            ItemContent value,
            Optional<WorkReads.Image> imageBytes,
            Optional<Gap> gap,
            int offset,
            Function<PersonIdentity, Optional<String>> accounts) {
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
                            .put("place", part.place())
                            .put("placeName", part.placeName(answer.path("part").asString("")))
                            .put("kind", lower(part.kind()))
                            .put("content", text.substring(start, end));
                    var byline = part.byline();
                    if (byline != null) byline(accounts, byline, entry.putObject("byline"));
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
        return answer;
    }

    private static void byline(Function<PersonIdentity, Optional<String>> accounts, Byline byline, ObjectNode entry) {
        var writer = byline.writer();
        entry.put("serverId", Long.toString(writer.serverId()))
                .put("subject", writer.subject())
                .put("time", byline.time().toString())
                .put("version", byline.version());
        if (writer.teamId() != null) entry.put("teamId", writer.teamId());
        if (byline.name() != null) entry.put("name", byline.name());
        accounts.apply(writer).ifPresent(account -> entry.put("accountId", account));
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
            match.place()
                    .ifPresent(place -> item.put("place", place)
                            .put(
                                    "placeName",
                                    match.address().part().replace('_', ' ').replace('-', ' ')));
            if (!match.sourcePlaces().isEmpty()) item.set("sourcePlaces", JSON.valueToTree(match.sourcePlaces()));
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
                .put("part", address.part())
                .put("common", type.common())
                .put("instructions", type.instructions())
                .put("filterHelp", type.filterHelp());
        result.set("parts", JSON.valueToTree(new TreeMap<>(type.parts())));
        result.set("relations", JSON.valueToTree(relations(type)));
        address.version().ifPresent(v -> result.put("version", v));
        address.member().ifPresent(v -> result.put("member", v));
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

    private static boolean valid(JsonNode schema, JsonNode input) {
        if (!schema.isObject() || !input.isObject()) return false;
        for (var field : schema.required("required")) if (!input.has(field.asString())) return false;
        var fields = schema.required("properties");
        for (var entry : input.properties()) {
            var rule = fields.get(entry.getKey());
            if (rule == null) return false;
            var value = entry.getValue();
            if (rule.required("type").asString().equals("boolean")) {
                if (!value.isBoolean()) return false;
            } else {
                if (!value.isString()) return false;
                var text = value.asString();
                if (text.codePointCount(0, text.length())
                                > rule.required("maxLength").asInt()
                        || (rule.has("minLength") && text.isBlank())) return false;
            }
        }
        return true;
    }
}
