package de.tum.cit.aet.hephaestus.work.people;

import de.tum.cit.aet.hephaestus.accounts.auth.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.accounts.auth.dto.ProviderIdentityRefDTO;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.work.people.PersonDTO.PersonAccountDTO;
import de.tum.cit.aet.hephaestus.work.people.PersonDTO.PersonPlaceDTO;
import de.tum.cit.aet.hephaestus.work.spi.PlaceReader;
import de.tum.cit.aet.hephaestus.work.spi.PlaceReader.Member;
import de.tum.cit.aet.hephaestus.work.spi.PlaceReader.Person;
import de.tum.cit.aet.hephaestus.work.spi.PlaceReader.Place;
import de.tum.cit.aet.hephaestus.workspaces.MembershipService;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The members of a workspace and the accounts that no member linked, with the memberships that the reader may see. */
@NamedInterface(name = "people", propagate = false)
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
public class PeopleService {
    private static final Comparator<PersonDTO> ORDER =
            Comparator.comparing(PeopleService::name).thenComparing(PersonDTO::key);

    private final WorkPlaces places;
    private final PersonKeys keys;
    private final MembershipService memberships;

    static String memberKey(long accountId) {
        return PersonKeys.ofMember(accountId);
    }

    /** What a list of people is narrowed by. An absent part narrows nothing. */
    public record Filter(
            @Nullable String place,
            @Nullable String tool,
            @Nullable String q,
            @Nullable Boolean member,
            @Nullable Boolean automated) {
        boolean keeps(PersonDTO person) {
            var accounts = person.accounts();
            return (place == null || isIn(person, place))
                    && (tool == null
                            || accounts.stream()
                                    .anyMatch(account -> tool.equalsIgnoreCase(
                                            account.reference().origin().provider())))
                    && (member == null || member == (person.member() != null))
                    && (automated == null || automated == accounts.stream().anyMatch(PersonAccountDTO::automated));
        }
    }

    public CursorPageDTO<PersonDTO> page(
            long workspaceId, long accountId, Filter filter, @Nullable String cursor, int size, boolean withRoles) {
        var place = filter.place();
        var query = filter.q();
        if (size < 1 || size > 100) throw new InvalidInputException("Choose a page size from 1 to 100.");
        var after = cursor == null ? null : decode(cursor);
        var seen = places.seen(workspaceId, accountId);
        if (place != null) requirePlace(seen.all(), place);
        var words = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
        var people = all(seen).stream()
                .filter(filter::keeps)
                .filter(person -> words.isEmpty() || matches(person, words))
                .filter(person -> after == null || after.isBefore(person))
                .sorted(ORDER)
                .limit(size + 1L)
                .toList();
        var shown = people.subList(0, Math.min(size, people.size()));
        return new CursorPageDTO<>(
                withRoles ? withRoles(workspaceId, shown) : shown,
                people.size() <= size ? null : Position.of(people.get(size - 1)).encode());
    }

    public PersonDTO one(long workspaceId, long accountId, String key, boolean withRoles) {
        var person = all(places.seen(workspaceId, accountId)).stream()
                .filter(candidate -> candidate.key().equals(key))
                .findFirst()
                .orElseThrow(() -> new EntityNotFoundException("Person", key));
        return withRoles ? withRoles(workspaceId, List.of(person)).getFirst() : person;
    }

    private List<PersonDTO> withRoles(long workspaceId, List<PersonDTO> people) {
        var roles = memberships.standingRoles(
                workspaceId,
                people.stream()
                        .flatMap(person -> Stream.ofNullable(person.member()))
                        .map(PeopleService::accountId)
                        .toList());
        return people.stream()
                .map(person -> person.member() == null
                        ? person
                        : person.withWorkspaceRole(roles.get(accountId(person.member()))))
                .toList();
    }

    private static long accountId(AccountRefDTO member) {
        return Long.parseLong(member.id());
    }

    /**
     * The accounts that the key names for this reader, who is {@code me}. Empty for a person that the reader may not
     * see.
     */
    public List<Visible> accounts(long workspaceId, long accountId, String key) {
        String wanted = key.equals("me") ? memberKey(accountId) : key;
        return all(places.seen(workspaceId, accountId)).stream()
                .filter(person -> person.key().equals(wanted))
                .flatMap(person -> person.accounts().stream().map(PersonAccountDTO::reference))
                .toList();
    }

    /** The same answer for a place that is not there and for one that the reader may not see. */
    static Place requirePlace(List<Place> places, String key) {
        return places.stream()
                .filter(candidate -> candidate.key().equals(key))
                .findFirst()
                .orElseThrow(() -> new EntityNotFoundException("Place", key));
    }

    private static boolean isIn(PersonDTO person, String place) {
        return person.accounts().stream()
                .flatMap(account -> account.places().stream())
                .anyMatch(membership -> membership.placeKey().equals(place));
    }

    /** One person while their accounts are collected. */
    private record Draft(String key, @Nullable AccountRefDTO member, Map<String, Account> accounts) {}

    private record Account(Person person, List<PersonPlaceDTO> places) {}

    private List<PersonDTO> all(WorkPlaces.Seen seen) {
        var rosters = seen.members();
        var active = seen.people();
        var standing = keys.standing(
                seen.workspaceId(),
                Stream.concat(rosters.stream().map(Member::person), active.stream())
                        .toList());
        var drafts = new LinkedHashMap<String, Draft>();
        standing.members().forEach((id, member) -> {
            if (!standing.withheld().contains(id))
                drafts.put(memberKey(id), new Draft(memberKey(id), member, new LinkedHashMap<>()));
        });
        for (var membership : rosters) {
            var key = standing.key(membership.person());
            if (key != null) account(drafts, key, membership.person()).places().add(place(membership));
        }
        for (var person : active) {
            var key = standing.key(person);
            if (key != null) account(drafts, key, person);
        }
        for (var draft : drafts.values()) if (draft.member() != null) addLinked(draft, draft.member());
        return drafts.values().stream().map(PeopleService::person).toList();
    }

    private static PersonPlaceDTO place(Member membership) {
        return new PersonPlaceDTO(
                membership.placeKey(),
                membership.role(),
                membership.origin(),
                membership.grantedBy(),
                membership.expiresAt());
    }

    private static Account account(Map<String, Draft> drafts, String key, Person person) {
        var draft = drafts.computeIfAbsent(key, ignored -> new Draft(key, null, new LinkedHashMap<>()));
        return draft.accounts().computeIfAbsent(person.key(), ignored -> new Account(person, new ArrayList<>()));
    }

    /** A member can have linked an account that is in no visible place and did no visible work. */
    private static void addLinked(Draft draft, AccountRefDTO member) {
        var known = new HashMap<String, List<String>>();
        draft.accounts().values().forEach(account -> {
            var reference = account.person().reference();
            known.computeIfAbsent(reference.origin().provider(), ignored -> new ArrayList<>())
                    .add(reference.id());
        });
        member.identities().stream()
                .map(ProviderIdentityRefDTO::reference)
                .flatMap(reference -> reference instanceof Visible visible ? Stream.of(visible) : Stream.empty())
                .filter(reference -> !known.getOrDefault(reference.origin().provider(), List.of())
                        .contains(reference.id()))
                .forEach(reference -> {
                    var key = PlaceReader.key(
                            IntegrationKind.fromName(reference.origin().provider()), "account", reference.id());
                    draft.accounts().putIfAbsent(key, new Account(new Person(key, reference, false, null), List.of()));
                });
    }

    private static PersonDTO person(Draft draft) {
        var member = draft.member();
        var accounts = draft.accounts().values().stream()
                .map(account -> new PersonAccountDTO(
                        account.person().key(),
                        account.person().reference(),
                        account.person().automated(),
                        List.copyOf(account.places())))
                .toList();
        var references = accounts.stream().map(PersonAccountDTO::reference).toList();
        var name = Stream.concat(
                        Stream.ofNullable(member == null ? null : member.displayName()),
                        references.stream().flatMap(reference -> Stream.of(reference.title(), reference.nativeLabel())))
                .filter(candidate -> candidate != null && !candidate.isBlank())
                .findFirst()
                .orElse("");
        var avatarUrl = Stream.concat(
                        Stream.ofNullable(member == null ? null : member.avatarUrl()),
                        references.stream().map(Visible::avatarUrl))
                .filter(Objects::nonNull)
                .findFirst()
                .orElse(null);
        return new PersonDTO(draft.key(), name, avatarUrl, member, null, accounts);
    }

    private static Stream<String> names(PersonDTO person) {
        var member = person.member();
        return Stream.concat(
                Stream.ofNullable(member == null ? null : member.displayName()),
                person.accounts().stream()
                        .flatMap(account -> Stream.of(
                                        account.reference().title(),
                                        account.reference().nativeLabel())
                                .flatMap(Stream::ofNullable)));
    }

    static String name(PersonDTO person) {
        return person.name().toLowerCase(Locale.ROOT);
    }

    static boolean matches(PersonDTO person, String words) {
        return names(person).anyMatch(name -> name.toLowerCase(Locale.ROOT).contains(words));
    }

    /** It grants nothing: every page reads and filters the people again. */
    private record Position(String name, String key) {
        static Position of(PersonDTO person) {
            return new Position(PeopleService.name(person), person.key());
        }

        boolean isBefore(PersonDTO person) {
            int byName = name.compareTo(PeopleService.name(person));
            return byName < 0 || (byName == 0 && key.compareTo(person.key()) < 0);
        }

        String encode() {
            return Base64.getUrlEncoder()
                    .withoutPadding()
                    .encodeToString((key + "\n" + name).getBytes(StandardCharsets.UTF_8));
        }
    }

    private static Position decode(String cursor) {
        try {
            var parts = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8).split("\n", 2);
            if (cursor.length() <= 2048 && parts.length == 2) return new Position(parts[1], parts[0]);
        } catch (IllegalArgumentException ignored) {
            // Falls through to the answer for every cursor that this list did not give out.
        }
        throw new InvalidInputException("Reload the people and try again.");
    }
}
