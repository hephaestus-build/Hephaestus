package de.tum.cit.aet.hephaestus.context.queries.people;

import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.entities.items.registry.IntegrationManifestRegistry;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceReader.Member;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceReader.Place;
import de.tum.cit.aet.hephaestus.context.queries.people.PeopleService.Filter;
import de.tum.cit.aet.hephaestus.context.queries.people.PeopleService.Listed;
import de.tum.cit.aet.hephaestus.context.queries.people.PeopleService.Reader;
import de.tum.cit.aet.hephaestus.organizations.workspaces.authorization.WorkspaceAccessService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.platform.web.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.util.List;
import java.util.Objects;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * What the addresses of the source-control tools share: one read of what the caller sees in one tool, and the people in
 * it. Each tool has its own addresses, words and answers.
 */
@NamedInterface("people")
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
public class ToolGroups {
    private static final int MOST_PEOPLE = 50;

    private final WorkPlaces places;
    private final PeopleService people;
    private final WorkspaceAccessService access;
    private final IntegrationManifestRegistry manifests;

    /** What the caller sees in one tool. */
    public record View(IntegrationKind tool, Reader reader, WorkPlaces.Seen seen) {
        public List<Place> of(String kind) {
            return seen.all().stream()
                    .filter(place -> WorkPlaces.tool(place).equals(tool) && kind.equals(place.kind()))
                    .toList();
        }

        /** The same answer for something that is not there and for something that the caller may not see. */
        public Place one(String noun, String id, List<Place> among, Function<Place, String> idOf) {
            return among.stream()
                    .filter(place -> idOf.apply(place).equals(id))
                    .findFirst()
                    .orElseThrow(() -> new EntityNotFoundException(noun, id));
        }

        /** Only this roster read includes a repository. The directory must not list all its readers. */
        public View repository(String kind, String id) {
            var selected = one(kind, id, of(kind), place -> storedId(place.key()));
            var readers = seen.byReader().entrySet().stream()
                    .collect(Collectors.toMap(
                            entry -> entry.getKey(),
                            entry -> entry.getValue().stream()
                                    .map(place -> place.equals(selected)
                                            ? new Place(
                                                    place.key(),
                                                    place.parentKey(),
                                                    place.kind(),
                                                    place.reference(),
                                                    place.connections(),
                                                    place.coverage(),
                                                    true)
                                            : place)
                                    .toList()));
            return new View(
                    tool,
                    reader,
                    new WorkPlaces.Seen(
                            seen.workspaceId(), seen.accountId(), seen.sources(), readers, seen.connections()));
        }

        /** What contains this directly, or null if the caller does not see it. */
        public @Nullable Place parent(Place place) {
            return find(place.parentKey());
        }

        public @Nullable Place find(@Nullable String key) {
            return seen.all().stream()
                    .filter(candidate -> candidate.key().equals(key))
                    .findFirst()
                    .orElse(null);
        }
    }

    /** Which people of one group to list, and which page of them. */
    public record MemberQuery(
            @Nullable String q,
            @Nullable Boolean automated,
            @Nullable String cursor,
            int size) {}

    /** One account of a person, with each membership that the caller may see. */
    public record AccountMemberships(String personKey, String accountKey, List<Member> memberships) {}

    public View view(long workspaceId, IntegrationKind tool) {
        var reader = new Reader(
                CurrentAccount.requireId(), access.isMemberWithoutElevation(), access.isAdminWithoutElevation());
        return new View(tool, reader, places.seen(workspaceId, reader));
    }

    public <T> CursorPageDTO<T> members(
            View view, Place place, MemberQuery query, BiFunction<PersonDTO, List<Member>, T> row) {
        if (!place.peopleReadable()) throw new AccessForbiddenException("You cannot see who is in here.");
        var filter = new Filter(null, query.q(), null, query.automated(), null, null, null);
        var page = people.page(view.seen(), view.reader(), place, filter, query.cursor(), query.size());
        return new CursorPageDTO<>(
                page.content().stream()
                        .map(listed -> row.apply(listed.person(), listed.memberships()))
                        .toList(),
                page.nextCursor());
    }

    /**
     * One entry for each account of these people in the tool. A key {@code me} is the reader. Somebody whom the
     * reader may not see has no entry, like somebody without an account there.
     */
    public List<AccountMemberships> memberships(View view, List<String> people) {
        if (people.isEmpty() || people.size() > MOST_PEOPLE)
            throw new InvalidInputException("Choose 1 to " + MOST_PEOPLE + " people.");
        var reader = view.reader();
        var keys = people.stream()
                .map(key -> key.equals("me") ? PeopleService.memberKey(reader.accountId()) : key)
                .collect(Collectors.toSet());
        return this.people.named(view.seen(), reader, keys).stream()
                .flatMap(listed -> listed.person().accounts().stream()
                        .filter(account -> account.reference()
                                .origin()
                                .provider()
                                .equals(view.tool().name()))
                        .map(account -> new AccountMemberships(
                                listed.person().key(), account.key(), of(listed, account.key()))))
                .toList();
    }

    private static List<Member> of(Listed listed, String accountKey) {
        return listed.memberships().stream()
                .filter(membership -> membership.person().key().equals(accountKey))
                .toList();
    }

    /** The role in the tool's own words. Null if the tool did not say it, or said one that Hephaestus does not know. */
    public @Nullable ToolRoleDTO role(View view, Member membership) {
        var place = view.find(membership.placeKey());
        if (place == null) return null;
        return manifests.manifestFor(view.tool()).stream()
                .flatMap(manifest -> manifest.placeKinds().stream())
                .filter(kind -> kind.code().equals(place.kind()))
                .flatMap(kind -> kind.roles().stream())
                .filter(role -> role.code().equals(membership.role()))
                .findFirst()
                .map(role -> new ToolRoleDTO(role.code(), role.name()))
                .orElse(null);
    }

    public static String name(Place place) {
        var reference = place.reference();
        return Objects.requireNonNullElse(
                reference.title(), Objects.requireNonNullElse(reference.path(), reference.id()));
    }

    public static String server(Place place) {
        return Objects.requireNonNullElse(place.reference().origin().host(), "");
    }

    /** The stored id at the end of a key. */
    public static String storedId(String key) {
        return key.substring(key.lastIndexOf('.') + 1);
    }
}
