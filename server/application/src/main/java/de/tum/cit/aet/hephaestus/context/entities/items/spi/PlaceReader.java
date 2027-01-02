package de.tum.cit.aet.hephaestus.context.entities.items.spi;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import java.time.Instant;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;

/**
 * The places of a tool and the people in them, each only as far as one reader may see it. A tool without a reader has
 * its connection as its only place. A place gives nobody access to the workspace (ADR 0204).
 */
public interface PlaceReader {
    Set<IntegrationKind> kinds();

    /** The places in which the account may read something or has an account of its own. Any other place is left out. */
    List<Place> places(long workspaceId, long accountId);

    /** Who is in these places. Call it only for places of this reader that are {@link Place#peopleReadable}. */
    default List<Member> members(long workspaceId, Collection<Place> places) {
        return List.of();
    }

    /** The memberships of one member's own accounts in these places, also while an admin hides them from {@link #members}. */
    default List<Member> ownMemberships(long workspaceId, Collection<Place> places, long accountId) {
        return List.of();
    }

    /** The accounts that act in the work that the account may open. */
    default List<Person> people(long workspaceId, long accountId) {
        return List.of();
    }

    enum MembershipOrigin {
        DIRECT,
        /** From a place that contains this one. */
        INHERITED,
        /** From a group that was invited to this place. */
        INVITED,
    }

    /** One key for one thing, however many connections reach it. */
    static String key(IntegrationKind tool, String kind, Object... id) {
        var key = new StringBuilder(tool.path()).append('.').append(kind);
        for (var part : id) key.append('.').append(part);
        return key.toString();
    }

    /**
     * @param parentKey the place that contains this one; null at the top, and also if the reader may not see it
     * @param kind the code of the tool's {@link PlaceKind}; null if the connection itself is the place
     * @param coverage null if the tool keeps no work directly in such a place
     */
    record Place(
            String key,
            @Nullable String parentKey,
            @Nullable String kind,
            ProviderReference.Visible reference,
            List<ProviderReference.Origin> connections,
            @Nullable Coverage coverage,
            boolean peopleReadable) {
        public Place {
            connections = List.copyOf(connections);
        }
    }

    /**
     * @param since the start of what was read; null if no such date is proved
     * @param complete whether everything that the tool has here was read once
     * @param gapFrom work up to this date can be missing
     */
    record Coverage(
            @Nullable Instant since,
            @Nullable Instant lastReadAt,
            boolean complete,
            @Nullable Instant gapFrom) {
        /** An outer place is only as complete as each place that the reader sees in it. Null if there is none. */
        public static @Nullable Coverage of(Collection<Coverage> within) {
            if (within.isEmpty()) return null;
            return new Coverage(
                    edge(within, Coverage::since, Comparator.reverseOrder()),
                    edge(within, Coverage::lastReadAt, Comparator.naturalOrder()),
                    within.stream().allMatch(Coverage::complete),
                    within.stream()
                            .flatMap(part -> Stream.ofNullable(part.gapFrom()))
                            .max(Comparator.naturalOrder())
                            .orElse(null));
        }

        /** Not known for all of them if it is not known for one. */
        private static @Nullable Instant edge(
                Collection<Coverage> within, Function<Coverage, @Nullable Instant> time, Comparator<Instant> order) {
            var known = within.stream()
                    .flatMap(part -> Stream.ofNullable(time.apply(part)))
                    .toList();
            return known.size() < within.size()
                    ? null
                    : known.stream().min(order).orElse(null);
        }
    }

    /**
     * @param accountId the Hephaestus account that linked it; null if none did. It need not be a member of the workspace
     */
    record Person(
            String key,
            ProviderReference.Visible reference,
            boolean automated,
            @Nullable Long accountId) {}

    /**
     * @param role a code of the place's {@link PlaceKind#roles()}; null if it is not known
     * @param origin how the person came to be in the place; null if the tool did not say
     * @param grantedBy the key of the place that gives the membership; null if it is not known. The reader may not be
     *     allowed to see that place, so whoever answers a request takes such a key out
     */
    record Member(
            String placeKey,
            Person person,
            @Nullable String role,
            @Nullable MembershipOrigin origin,
            @Nullable String grantedBy,
            @Nullable Instant expiresAt) {
        public Member withoutSource() {
            return new Member(placeKey, person, role, origin, null, expiresAt);
        }
    }
}
