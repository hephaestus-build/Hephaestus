package de.tum.cit.aet.hephaestus.context.queries.people;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.IntegrationManifest;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceReader.Member;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceReader.Person;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceReader.Place;
import de.tum.cit.aet.hephaestus.context.queries.people.PeopleService.Reader;
import de.tum.cit.aet.hephaestus.context.queries.people.ToolDTO.ActivityWordDTO;
import de.tum.cit.aet.hephaestus.context.queries.people.ToolDTO.PlaceKindDTO;
import de.tum.cit.aet.hephaestus.context.queries.workspace.MemberWorkSources;
import de.tum.cit.aet.hephaestus.context.queries.workspace.ToolWorkTypes;
import de.tum.cit.aet.hephaestus.context.sync.api.SyncStatusService;
import de.tum.cit.aet.hephaestus.context.sync.api.SyncStatusService.Freshness;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The places of every tool, as one reader sees them. A reader can ask its tool, so no transaction is open here.
 */
@NamedInterface("people")
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
public class WorkPlaces {
    private final List<PlaceReader> readers;
    private final MemberWorkSources sources;
    private final IntegrationManifestRegistry manifests;
    private final ToolWorkTypes types;
    private final SyncStatusService sync;

    /** The places in one read. Both page builders ask for the people of them next, so the readers stay with them. */
    public record Seen(
            long workspaceId,
            long accountId,
            Map<IntegrationKind, List<ProviderReference>> sources,
            Map<PlaceReader, List<Place>> byReader,
            List<Place> connections) {
        public List<Place> all() {
            return Stream.concat(byReader.values().stream().flatMap(List::stream), connections.stream())
                    .toList();
        }

        /** The memberships that this reader may see: of places with a linked account of theirs, or all for an admin. */
        public List<Member> members() {
            return read((reader, readable) -> reader.members(workspaceId, readable));
        }

        /** The reader's own memberships, also while an admin hides them from everybody. */
        public List<Member> ownMemberships() {
            return read((reader, readable) -> reader.ownMemberships(workspaceId, readable, accountId));
        }

        private List<Member> read(BiFunction<PlaceReader, List<Place>, List<Member>> memberships) {
            var shown =
                    all().stream().filter(Place::peopleReadable).map(Place::key).collect(Collectors.toSet());
            return byReader.entrySet().stream()
                    .flatMap(entry -> {
                        var readable = entry.getValue().stream()
                                .filter(Place::peopleReadable)
                                .toList();
                        return readable.isEmpty()
                                ? Stream.empty()
                                : memberships.apply(entry.getKey(), readable).stream();
                    })
                    .map(member -> shown.contains(member.grantedBy()) ? member : member.withoutSource())
                    .toList();
        }

        public List<Person> people() {
            return byReader.keySet().stream()
                    .flatMap(reader -> reader.people(workspaceId, accountId).stream())
                    .toList();
        }
    }

    /** Somebody who may administer the workspace but is not a member of it sees no place and no work. */
    public Seen seen(long workspaceId, Reader reader) {
        return reader.member()
                ? seen(workspaceId, reader.accountId())
                : new Seen(workspaceId, reader.accountId(), Map.of(), Map.of(), List.of());
    }

    public Seen seen(long workspaceId, long accountId) {
        var visible = sources.visible(workspaceId, accountId);
        var places = readers.stream()
                .collect(Collectors.toMap(reader -> reader, reader -> reader.places(workspaceId, accountId)));
        var covered =
                readers.stream().flatMap(reader -> reader.kinds().stream()).collect(Collectors.toSet());
        var connections = new ArrayList<Place>();
        visible.forEach((kind, origins) -> {
            if (covered.contains(kind)) return;
            for (var origin : origins) {
                if (origin instanceof ProviderReference.Visible connection)
                    connections.add(new Place(
                            PlaceReader.key(
                                    kind, "connection", connection.origin().sourceKey()),
                            null,
                            null,
                            connection,
                            List.of(connection.origin()),
                            null,
                            false));
            }
        });
        return new Seen(workspaceId, accountId, visible, places, connections);
    }

    /**
     * Each installed tool that the access of the reader covers or of which they see a place, in the tool's own words. Every
     * page of a workspace asks this, so it reads places only of a connected tool that their access does not cover.
     */
    public List<ToolDTO> tools(long workspaceId, long accountId) {
        var visible = sources.visible(workspaceId, accountId);
        var connected = sources.connected(workspaceId);
        var placed = readers.stream()
                .filter(reader -> reader.kinds().stream()
                        .anyMatch(kind -> connected.contains(kind) && !visible.containsKey(kind)))
                .flatMap(reader -> reader.places(workspaceId, accountId).stream())
                .map(WorkPlaces::tool)
                .collect(Collectors.toSet());
        var fresh = sync.freshness(workspaceId, connectionIds(visible));
        return Stream.concat(visible.keySet().stream(), placed.stream())
                .distinct()
                .sorted()
                .flatMap(kind -> manifests.manifestFor(kind).stream())
                .map(manifest -> tool(
                        manifest,
                        placed.contains(manifest.kind())
                                || isConnected(manifest.kind(), visible.getOrDefault(manifest.kind(), List.of())),
                        fresh.getOrDefault(manifest.kind(), NO_CONNECTION)))
                .toList();
    }

    private static final Freshness NO_CONNECTION = new Freshness(null, false, false);

    /** The connections that the reader can read. A tool that only takes submitted work has none. */
    private static Map<IntegrationKind, Set<Long>> connectionIds(
            Map<IntegrationKind, List<ProviderReference>> sources) {
        var ids = new HashMap<IntegrationKind, Set<Long>>();
        sources.forEach((kind, origins) -> ids.put(
                kind,
                origins.stream()
                        .filter(ProviderReference.Visible.class::isInstance)
                        .map(origin ->
                                ((ProviderReference.Visible) origin).origin().sourceKey())
                        .filter(key -> !key.isEmpty() && key.chars().allMatch(Character::isDigit))
                        .map(Long::valueOf)
                        .collect(Collectors.toSet())));
        return ids;
    }

    /** The words of every tool, the same for each workspace: an instance admin outside it learns nothing about it. */
    public List<ToolDTO> vocabulary() {
        return manifests.registeredKinds().stream()
                .sorted()
                .flatMap(kind -> manifests.manifestFor(kind).stream())
                .map(manifest -> tool(manifest, null, null))
                .toList();
    }

    private ToolDTO tool(IntegrationManifest manifest, @Nullable Boolean connected, @Nullable Freshness fresh) {
        return new ToolDTO(
                manifest.kind(),
                manifest.kind().displayName(),
                connected,
                fresh == null ? null : fresh.updatedAt(),
                fresh == null ? null : fresh.importing(),
                fresh == null ? null : fresh.late(),
                manifest.placeKinds().stream().map(PlaceKindDTO::from).toList(),
                types.of(manifest),
                manifest.activityWords().stream().map(ActivityWordDTO::from).toList());
    }

    private static boolean isConnected(IntegrationKind tool, List<ProviderReference> origins) {
        var submission = ProviderReference.Origin.submission(tool);
        return origins.stream()
                .anyMatch(origin -> origin instanceof ProviderReference.Visible visible
                        && !visible.origin().equals(submission));
    }

    /** An empty list for a tool that nobody knows would say that it has nothing. */
    public void requireTools(@Nullable List<String> tools) {
        var known =
                manifests.registeredKinds().stream().map(IntegrationKind::name).toList();
        if (tools != null && !tools.stream().allMatch(tool -> names(known, tool)))
            throw new InvalidInputException("Choose a tool from the list of tools.");
    }

    static IntegrationKind tool(Place place) {
        return IntegrationKind.fromName(place.reference().origin().provider());
    }

    static boolean names(List<String> chosen, @Nullable String code) {
        return chosen.stream().anyMatch(candidate -> candidate.equalsIgnoreCase(code));
    }

    /** The place and everything below it that the reader may see. Empty if they may not see the place itself. */
    public static Set<String> within(List<Place> places, @Nullable String key) {
        var found = places.stream()
                .map(Place::key)
                .filter(candidate -> candidate.equals(key))
                .collect(Collectors.toSet());
        boolean more = !found.isEmpty();
        while (more) {
            more = false;
            for (var place : places)
                if (place.parentKey() != null && found.contains(place.parentKey())) more |= found.add(place.key());
        }
        return found;
    }
}
