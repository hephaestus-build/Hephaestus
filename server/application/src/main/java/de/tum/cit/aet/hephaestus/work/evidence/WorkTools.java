package de.tum.cit.aet.hephaestus.work.evidence;

import com.fasterxml.jackson.annotation.JsonIgnore;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Authorized;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Candidates;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Find;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Follow;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Located;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Matches;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Page;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemParts.Search;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.work.contract.WorkItems;
import de.tum.cit.aet.hephaestus.work.evidence.WorkReads.Opened;
import de.tum.cit.aet.hephaestus.work.evidence.WorkReads.Read;
import de.tum.cit.aet.hephaestus.work.evidence.WorkReads.Unread;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Collectors;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** The host supplies the authenticated read and fixed revisions separately from the tool arguments. */
@Service
@ConditionalOnServerRole
public class WorkTools {
    private static final JsonMapper JSON =
            StrictJson.configure(JsonMapper.builder()).build();
    private final JsonNode inputs;
    private final WorkReads work;
    private final WorkItems items;
    private final ItemReaders readers;

    public WorkTools(WorkReads work, WorkItems items, ItemReaders readers) throws IOException {
        this.work = work;
        this.items = items;
        this.readers = readers;
        inputs = JSON.readTree(new ClassPathResource("contracts/work-reads.json").getContentAsByteArray())
                .required("inputs");
    }

    /** A writer is an erasure dependency. Only the result goes to the runtime. */
    public record Answer(JsonNode result, @JsonIgnore List<PersonIdentity> writers) {
        public Answer {
            writers = List.copyOf(writers);
        }
    }

    /** The caller has checked ownership of the pin. Only a selected item can supply its connection. */
    public Answer pinned(
            PinnedSources.Access access, UUID cause, long item, String revision, String operation, JsonNode input) {
        var roots = items.items(access.workspaceId(), Set.of(item)).stream()
                .filter(row -> row.removedAt() == null && row.connectionId() != null)
                .toList();
        if (roots.size() != 1) return new Answer(gap(Gap.REFUSED), List.of());
        var root = roots.getFirst();
        boolean saved = access.savedCase() != null || access.ownerKind().equals("case");
        try {
            var reader = work.bind(
                    access.workspaceId(),
                    Objects.requireNonNull(root.connectionId()),
                    access.accountId(),
                    saved ? ItemReaders.Purpose.CASE : ItemReaders.Purpose.REVIEW);
            var fixed = Optional.ofNullable(reader.kinds().get(root.kind())).stream()
                    .flatMap(kind -> kind.parts().keySet().stream())
                    .map(part -> new Address(
                            root.kind(), Long.toString(item), part, Optional.empty(), Optional.of(revision)))
                    .toList();
            if (fixed.isEmpty()) return new Answer(gap(Gap.REFUSED), List.of());
            boolean rootToken = Long.toString(item).equals(input.path("item").asString(""));
            var args = rootToken && input instanceof ObjectNode fields
                    ? fields.deepCopy().put("item", "item:" + item)
                    : input;
            var writers = new ArrayList<PersonIdentity>();
            var answer = invoke(
                    new Read(reader, cause, saved ? WorkReads.Owner.CASE : WorkReads.Owner.TRACE),
                    fixed,
                    operation,
                    args,
                    opened -> writers.addAll(opened.writers()));
            if (rootToken && answer instanceof ObjectNode value && value.has("item"))
                value.put("item", Long.toString(item));
            return new Answer(answer, writers);
        } catch (SecurityException denied) {
            return new Answer(gap(Gap.REFUSED), List.of());
        }
    }

    /** Fixed addresses are the event and previously resolved parts of this Run or turn. */
    public JsonNode invoke(Read read, List<Address> fixed, String operation, JsonNode input) {
        return invoke(read, fixed, operation, input, _ -> {});
    }

    private JsonNode invoke(Read read, List<Address> fixed, String operation, JsonNode input, Consumer<Opened> onOpen) {
        if (!valid(inputs.path(operation), input)) return gap(Gap.UNSUPPORTED);
        try {
            var root = read.reader();
            var connections = new TreeMap<Long, Authorized>();
            connections.put(root.connectionId(), root);
            readers.linked(root).forEach(reader -> connections.put(reader.connectionId(), reader));
            var cursor = input.path("cursor").asString("0");
            if (!cursor.matches("0|[1-9][0-9]{0,8}")) return gap(Gap.UNSUPPORTED);
            var page = new Page(Integer.parseInt(cursor), 25);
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
            var version = optional(input, "version");
            for (var bound : fixed) {
                if (!bound.kind().equals(kind)
                        || !bound.item().equals(id)
                        || !bound.part().equals(part)
                        || (bound.member().isPresent() && !bound.member().equals(member))) continue;
                if (bound.version().isEmpty() || (version.isPresent() && !version.equals(bound.version())))
                    return gap(Gap.REFUSED);
                version = bound.version();
            }
            var bound = new Read(source, read.cause(), read.owner());
            if (version.isEmpty()) {
                var known = work.references(bound).stream()
                        .map(WorkReads.Reference::address)
                        .filter(prior -> prior.kind().equals(kind)
                                && prior.item().equals(id)
                                && prior.part().equals(part)
                                && prior.member().equals(member))
                        .map(Address::version)
                        .distinct()
                        .limit(2)
                        .toList();
                if (known.size() > 1) return gap(Gap.INCOMPLETE);
                if (!known.isEmpty()) version = known.getFirst();
            }
            var address = new Address(kind, id, part, member, version);
            if (!source.covers(address)) return gap(Gap.REFUSED);
            return switch (operation) {
                case "open" -> open(bound, address, page.offset(), token, onOpen);
                case "search" ->
                    list(
                            connections,
                            local(
                                    source,
                                    work.search(
                                            bound,
                                            new Search(
                                                    address,
                                                    input.required("text").asString(),
                                                    page))));
                case "follow" -> {
                    var relation = input.required("relation").asString();
                    var query =
                            new Follow(address, relation, input.path("incoming").asBoolean(false), page);
                    if (relation.equals("links")) yield list(connections, work.followLinks(bound, query));
                    if (!declaration.relations().containsKey(relation)) {
                        var names = new TreeSet<>(declaration.relations().keySet());
                        names.add("links");
                        yield unknown("relation", names);
                    }
                    yield list(connections, local(source, work.follow(bound, query)));
                }
                default -> gap(Gap.UNSUPPORTED);
            };
        } catch (SecurityException denied) {
            return gap(Gap.REFUSED);
        } catch (NumberFormatException invalid) {
            return gap(Gap.UNSUPPORTED);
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
        if (candidates.size() == 1) return list(connections, local(first, first.find(query)));
        if (candidates.stream().anyMatch(reader -> !reader.provider().equals(first.provider())))
            return gap(Gap.UNSUPPORTED);
        return list(
                connections,
                work.find(
                        first.workspaceId(),
                        first.provider(),
                        first.accountId(),
                        ItemReaders.Purpose.valueOf(first.purpose()),
                        query));
    }

    private JsonNode open(Read read, Address address, int offset, String token, Consumer<Opened> onOpen) {
        var result = work.open(read, address);
        if (result instanceof Unread unread) return gap(unread.reason());
        var opened = (Opened) result;
        onOpen.accept(opened);
        var answer = describe(read.reader(), opened.reference().address());
        answer.put("item", token)
                .put("state", "opened")
                .put("evidence", opened.reference().object().toString());
        var content = answer.putArray("content");
        int position = 0;
        int remaining = 32 * 1024;
        for (var part : opened.content().parts()) {
            var text = part.content();
            int start = 0;
            do {
                int end = Math.min(start + 32 * 1024, text.length());
                if (end < text.length() && Character.isLowSurrogate(text.charAt(end))) end--;
                if (position >= offset) {
                    if (content.size() == 25 || end - start > remaining) {
                        return answer.put("cursor", Integer.toString(position)).put("gap", "incomplete");
                    }
                    content.addObject()
                            .put("place", part.place())
                            .put("kind", lower(part.kind()))
                            .put("content", text.substring(start, end));
                    remaining -= end - start;
                }
                start = end;
                position++;
            } while (start < text.length());
        }
        if (offset > 0 && offset >= position) return gap(Gap.UNSUPPORTED);
        opened.gap().ifPresent(reason -> answer.put("gap", lower(reason)));
        return answer;
    }

    private static Matches local(Authorized reader, Candidates candidates) {
        return new Matches(
                candidates.items().stream()
                        .map(item -> new Located(reader.connectionId(), item, Optional.empty()))
                        .toList(),
                candidates.gap(),
                candidates.next(),
                candidates.completeAt());
    }

    private static JsonNode list(Map<Long, Authorized> connections, Matches matches) {
        if (matches.items().isEmpty()
                && matches.gap().isPresent()
                && matches.next().isEmpty()) return gap(matches.gap().orElseThrow());
        var result = JSON.createObjectNode().put("state", "candidates");
        var items = result.putArray("items");
        for (var match : matches.items()) {
            var source = connections.get(match.connectionId());
            if (source == null) return gap(Gap.REFUSED);
            var item = describe(source, match.address());
            match.place().ifPresent(place -> item.put("place", place));
            items.add(item);
        }
        matches.next().ifPresent(page -> result.put("cursor", Integer.toString(page.offset())));
        matches.gap().ifPresent(reason -> result.put("gap", lower(reason)));
        matches.completeAt().ifPresent(version -> result.put("completeAt", version));
        return result;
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
        result.set("relations", JSON.valueToTree(new TreeMap<>(type.relations())));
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
