package de.tum.cit.aet.hephaestus.connections.integrations;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.integrations.AccessRule.AccessParameters;
import de.tum.cit.aet.hephaestus.connections.integrations.ItemReads.ItemAccess;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.springframework.modulith.NamedInterface;

/** Native queries apply the access condition before paging. Discovery returns addresses, never snippets. */
@NamedInterface(name = "spi", propagate = false)
public interface ItemParts<A extends AccessParameters> {
    /** Bound by Connections. No request can choose a reader, provider or workspace. */
    @NamedInterface(name = "integrations", propagate = false)
    sealed interface Authorized permits PartReads {
        long workspaceId();

        long connectionId();

        long accountId();

        String provider();

        Map<String, Kind> kinds();

        Candidates find(Find find);

        Candidates search(Search search);

        Candidates follow(Follow follow);

        Optional<String> visibility(Address address);

        Answer open(Address address);
    }

    @NamedInterface(name = "integrations", propagate = false)
    record Kind(Set<String> parts, Set<String> relations) {
        public Kind {
            parts = Set.copyOf(parts);
            relations = Set.copyOf(relations);
            if (parts.isEmpty()
                    || parts.stream().anyMatch(String::isBlank)
                    || relations.stream().anyMatch(String::isBlank)) throw new IllegalArgumentException();
        }
    }

    /** The item is the decimal Work ID. The import identifies the interval of access, even after a reconnect. */
    @NamedInterface(name = "integrations", propagate = false)
    record Address(String kind, String item, long importId, String part, Optional<String> member, Optional<String> version) {
        public Address {
            if (kind.isBlank()
                    || importId <= 0
                    || !item.matches("[1-9][0-9]{0,18}")
                    || Long.parseLong(item) <= 0
                    || part.isBlank()
                    || member.filter(String::isBlank).isPresent()
                    || version.filter(String::isBlank).isPresent()) throw new IllegalArgumentException();
        }

        public Address at(String revision) {
            return new Address(kind, item, importId, part, member, Optional.of(revision));
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    record Page(int offset, int limit) {
        public Page {
            if (offset < 0 || limit < 1 || limit > 100 || offset > Integer.MAX_VALUE - limit)
                throw new IllegalArgumentException();
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    sealed interface Query permits Find, Search, Follow {
        Page page();
    }

    @NamedInterface(name = "integrations", propagate = false)
    record Find(String kind, String filter, Page page) implements Query {}

    @NamedInterface(name = "integrations", propagate = false)
    record Search(Address root, String text, Page page) implements Query {
        public Search {
            if (text.isBlank() || text.length() > 1024) throw new IllegalArgumentException();
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    record Follow(Address root, String relation, boolean incoming, Page page) implements Query {}

    @NamedInterface(name = "integrations", propagate = false)
    enum Gap implements Answer {
        UNAVAILABLE,
        REFUSED,
        TOO_LARGE,
        UNSUPPORTED,
        INCOMPLETE
    }

    @NamedInterface(name = "integrations", propagate = false)
    record Candidates(List<Address> items, Optional<Gap> gap) {
        public Candidates {
            items = List.copyOf(items);
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    sealed interface Answer permits Content, Gap {}

    /** Use a content digest for mutable data with no native version. Include all authors of the visible projection. */
    @NamedInterface(name = "integrations", propagate = false)
    record Content(ItemContent value, Set<PersonIdentity> writers, Optional<Gap> gap) implements Answer {
        public Content {
            writers = Set.copyOf(writers);
        }
    }

    @NamedInterface(name = "integrations", propagate = false)
    record Located(long connectionId, Address address) {}

    @NamedInterface(name = "integrations", propagate = false)
    record Matches(List<Located> items, Optional<Gap> gap) {
        public Matches {
            items = List.copyOf(items);
        }
    }

    /** Choose one permitted import per item before filtering, sorting and paging. */
    default Matches find(List<ItemAccess<A>> imports, Find find) {
        if (imports.size() != 1) return new Matches(List.of(), Optional.of(Gap.UNSUPPORTED));
        var access = imports.getFirst();
        var result = query(access, find);
        return new Matches(result.items().stream()
                .map(item -> new Located(access.parameters().connectionId(), item)).toList(), result.gap());
    }

    Map<String, Kind> kinds();

    Candidates query(ItemAccess<A> access, Query query);

    /** Stable identifier of the exact permitted projection. Empty means this reader cannot open the part. */
    Optional<String> visibility(ItemAccess<A> access, Address address);

    Answer open(ItemAccess<A> access, Address address);
}
