package de.tum.cit.aet.hephaestus.work.people;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.people.PlacesDTO.ActivityWordDTO;
import de.tum.cit.aet.hephaestus.work.people.PlacesDTO.PlaceKindDTO;
import de.tum.cit.aet.hephaestus.work.people.PlacesDTO.PlaceToolDTO;
import de.tum.cit.aet.hephaestus.work.people.PlacesDTO.WorkPlaceDTO;
import de.tum.cit.aet.hephaestus.work.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.work.spi.PlaceReader;
import de.tum.cit.aet.hephaestus.work.spi.PlaceReader.Member;
import de.tum.cit.aet.hephaestus.work.spi.PlaceReader.Person;
import de.tum.cit.aet.hephaestus.work.spi.PlaceReader.Place;
import de.tum.cit.aet.hephaestus.work.workspace.MemberWorkSources;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * The places of every tool, as one reader sees them. A reader can ask its tool, so no transaction is open here.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
public class WorkPlaces {
    private final List<PlaceReader> readers;
    private final MemberWorkSources sources;
    private final IntegrationManifestRegistry manifests;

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
            return byReader.entrySet().stream()
                    .flatMap(entry -> {
                        var readable = entry.getValue().stream()
                                .filter(Place::peopleReadable)
                                .toList();
                        return readable.isEmpty()
                                ? Stream.empty()
                                : entry.getKey().members(workspaceId, readable).stream();
                    })
                    .toList();
        }

        public List<Person> people() {
            return byReader.keySet().stream()
                    .flatMap(reader -> reader.people(workspaceId, accountId).stream())
                    .toList();
        }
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

    public PlacesDTO list(long workspaceId, long accountId) {
        var seen = seen(workspaceId, accountId);
        var places = seen.all();
        var tools = Stream.concat(
                        seen.sources().keySet().stream(),
                        places.stream()
                                .map(place -> IntegrationKind.fromName(
                                        place.reference().origin().provider())))
                .collect(Collectors.toSet());
        return new PlacesDTO(
                tools.stream().sorted().flatMap(this::tool).toList(),
                places.stream().map(WorkPlaceDTO::from).toList());
    }

    private Stream<PlaceToolDTO> tool(IntegrationKind kind) {
        return manifests.manifestFor(kind).stream()
                .map(manifest -> new PlaceToolDTO(
                        manifest.kind(),
                        manifest.placeKinds().stream().map(PlaceKindDTO::from).toList(),
                        manifest.activityWords().stream()
                                .map(ActivityWordDTO::from)
                                .toList()));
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
