package de.tum.cit.aet.hephaestus.context.entities.items;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Answer;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Candidates;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Content;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Gap;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Messages;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Page;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Posted;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Search;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/** A part in reading order. Opening one member strips its prefix from each place. */
public record ItemMembers(List<Member> members, Optional<Gap> gap) {
    public ItemMembers {
        members = List.copyOf(members);
    }

    public record Member(String key, List<ItemContent.Part> fields, Set<PersonIdentity> writers) {
        public Member {
            fields = List.copyOf(fields);
            writers = Set.copyOf(writers);
        }

        public Member authored(PersonIdentity author, @Nullable Instant time) {
            if (time == null) return this;
            var digest = new CanonicalDigest()
                    .add(key)
                    .add(Long.toString(author.serverId()))
                    .addNullable(author.teamId())
                    .add(author.subject())
                    .add(time.toString());
            for (var field : fields) digest.add(field.place()).add(field.content());
            var byline = new ItemContent.Byline(author, null, time, digest.hex());
            return new Member(
                    key,
                    fields.stream()
                            .map(field -> new ItemContent.Part(
                                    field.place(), field.kind(), field.content(), field.links(), byline))
                            .toList(),
                    writers);
        }

        public static void field(List<ItemContent.Part> fields, String place, @Nullable Object value) {
            if (value != null)
                fields.add(new ItemContent.Part(place, ItemContent.Kind.TEXT, value.toString(), List.of()));
        }

        private Set<PersonIdentity> authors() {
            return fields.stream()
                    .map(ItemContent.Part::byline)
                    .filter(Objects::nonNull)
                    .map(ItemContent.Byline::writer)
                    .collect(Collectors.toSet());
        }

        @Override
        public String toString() {
            return "Member[" + key + "]";
        }
    }

    private List<Member> selected(Address address) {
        return address.member()
                .map(key -> members.stream().filter(m -> m.key().equals(key)).toList())
                .orElse(members);
    }

    private static String version(Address address, List<Member> selected) {
        var digest =
                new CanonicalDigest().add(address.kind()).add(address.item()).add(address.part());
        for (var member : selected) {
            digest.add(member.key());
            for (var field : member.fields()) {
                digest.add(field.place()).add(field.content());
                var byline = field.byline();
                digest.addNullable(byline == null ? null : byline.version());
            }
        }
        return digest.hex();
    }

    private static Optional<String> text(Member member, String place) {
        return member.fields().stream()
                .filter(field -> field.place().equals(place))
                .map(ItemContent.Part::content)
                .findFirst();
    }

    /**
     * Each comment as a message of its thread. A comment without a time has no place in the order, so it is left out.
     *
     * @param thread the name that an event gives the thread
     */
    public Messages discussion(String item, UnaryOperator<String> thread, Predicate<String> top) {
        // Each tool returns the whole list or fails. So a comment that is not here is gone.
        return new Messages(
                members.stream()
                        .flatMap(member -> {
                            var byline = member.fields().stream()
                                    .map(ItemContent.Part::byline)
                                    .filter(Objects::nonNull)
                                    .findFirst();
                            var name = text(member, "thread").map(thread);
                            if (byline.isEmpty() || name.isEmpty()) return Stream.<Posted>empty();
                            return Stream.of(new Posted(
                                    item,
                                    name.get(),
                                    member.key(),
                                    top.test(name.get()),
                                    byline.get().writer(),
                                    byline.get().name(),
                                    byline.get().time(),
                                    text(member, "body").orElse(""),
                                    false));
                        })
                        .toList(),
                Set.of(item));
    }

    public Answer open(Address address) {
        return open(address, Optional.empty());
    }

    public Answer open(Address address, Optional<String> revision) {
        var selected = selected(address);
        boolean whole = address.member().isEmpty();
        if (!whole && selected.size() != 1) return Gap.UNAVAILABLE;
        var version = revision.orElseGet(() -> version(address, selected));
        if (address.version().filter(v -> !version.equals(v)).isPresent()) return Gap.UNAVAILABLE;
        var fields = new ArrayList<ItemContent.Part>();
        var writers = new HashSet<PersonIdentity>();
        for (var member : selected) {
            writers.addAll(member.writers());
            for (var field : member.fields()) {
                fields.add(
                        whole
                                ? new ItemContent.Part(
                                        member.key() + ":" + field.place(),
                                        field.kind(),
                                        field.content(),
                                        field.links(),
                                        field.byline())
                                : field);
            }
        }
        return new Content(new ItemContent(address.item(), version, fields), writers, whole ? gap : Optional.empty());
    }

    public Candidates search(Search search) {
        return search(search, Optional.empty());
    }

    public Candidates search(Search search, Optional<String> revision) {
        var root = search.root();
        var page = search.page();
        var selected = selected(root);
        var version = revision.orElseGet(() -> version(root, selected));
        if (root.version().filter(v -> !version.equals(v)).isPresent())
            return new Candidates(List.of(), Optional.of(Gap.UNAVAILABLE), Optional.empty(), Optional.empty());
        String text = search.text().toLowerCase(Locale.ROOT);
        var passages = new HashMap<Address, List<Set<PersonIdentity>>>();
        var items = selected.stream()
                .filter(m -> m.fields().stream()
                        .anyMatch(f -> f.content().toLowerCase(Locale.ROOT).contains(text)))
                .skip(page.offset())
                .limit(page.limit() + 1L)
                .map(m -> {
                    var address = new Address(
                            root.kind(),
                            root.item(),
                            root.part(),
                            Optional.of(m.key()),
                            Optional.of(revision.orElseGet(() -> version(root, List.of(m)))));
                    passages.put(address, List.of(m.authors()));
                    return address;
                })
                .toList();
        var next = items.size() <= page.limit()
                ? Optional.<Page>empty()
                : Optional.of(new Page(page.offset() + page.limit(), page.limit()));
        var missing =
                next.isPresent() || (page.offset() > 0 && root.version().isEmpty()) ? Optional.of(Gap.INCOMPLETE) : gap;
        return new Candidates(
                        items.stream().limit(page.limit()).toList(),
                        missing,
                        next,
                        missing.isEmpty() ? Optional.of(version) : Optional.empty())
                .matching(passages);
    }
}
