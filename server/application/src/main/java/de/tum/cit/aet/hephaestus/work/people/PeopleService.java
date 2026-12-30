package de.tum.cit.aet.hephaestus.work.people;

import static java.util.Objects.requireNonNull;

import de.tum.cit.aet.hephaestus.accounts.auth.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.accounts.auth.dto.ProviderIdentityRefDTO;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.CursorPageDTO;
import de.tum.cit.aet.hephaestus.work.people.PersonDTO.AutomatedBy;
import de.tum.cit.aet.hephaestus.work.people.PersonDTO.PersonAccountDTO;
import de.tum.cit.aet.hephaestus.work.people.PersonDTO.PersonMembershipDTO;
import de.tum.cit.aet.hephaestus.work.spi.AccountSettings;
import de.tum.cit.aet.hephaestus.work.spi.PlaceReader;
import de.tum.cit.aet.hephaestus.work.spi.PlaceReader.Member;
import de.tum.cit.aet.hephaestus.work.spi.PlaceReader.Person;
import de.tum.cit.aet.hephaestus.work.spi.PlaceReader.Place;
import de.tum.cit.aet.hephaestus.workspaces.ManagedMembership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipViews;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The members of a workspace and the accounts that no member linked, with the memberships that the reader may see. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
public class PeopleService {
    private static final Comparator<PersonDTO> ORDER =
            Comparator.comparing(PeopleService::name).thenComparing(PersonDTO::key);

    private final WorkPlaces places;
    private final PersonKeys keys;
    private final List<AccountSettings> settings;
    private final PersonLinks links;

    static String memberKey(long accountId) {
        return PersonKeys.ofMember(accountId);
    }

    /**
     * @param member whether they are in the workspace. An instance admin can administer a workspace that they are not in,
     *     and sees no place and no work of it
     */
    public record Reader(long accountId, boolean member, boolean admin) {}

    /** What a list of people is narrowed by. A repeated part widens, another part narrows, an absent part does nothing. */
    public record Filter(
            @Nullable List<String> tool,
            @Nullable String q,
            @Nullable Boolean member,
            @Nullable Boolean automated,
            @Nullable Boolean hidden,
            @Nullable Boolean left,
            @Nullable List<String> unlinked) {
        boolean keeps(PersonDTO person) {
            var accounts = person.accounts();
            return (tool == null
                            || accounts.stream()
                                    .anyMatch(account -> WorkPlaces.names(
                                            tool, account.reference().origin().provider())))
                    && (member == null || member == (person.member() != null))
                    && (automated == null || automated == accounts.stream().anyMatch(PersonAccountDTO::automated))
                    && (hidden == null || hidden == person.isHidden())
                    // Who left is asked for: they are nobody that a workspace has now.
                    && Boolean.TRUE.equals(left) == person.left();
        }
    }

    /** One person with the memberships of their accounts that the reader may see. */
    public record Listed(PersonDTO person, List<Member> memberships) {}

    public CursorPageDTO<PersonDTO> page(
            long workspaceId, Reader reader, Filter filter, @Nullable String cursor, int size) {
        var page = page(places.seen(workspaceId, reader), reader, null, filter, cursor, size);
        return new CursorPageDTO<>(page.content().stream().map(Listed::person).toList(), page.nextCursor());
    }

    /** @param within keeps the people of this place, each with their memberships of it only */
    public CursorPageDTO<Listed> page(
            WorkPlaces.Seen seen,
            Reader reader,
            @Nullable Place within,
            Filter filter,
            @Nullable String cursor,
            int size) {
        long workspaceId = seen.workspaceId();
        var query = filter.q();
        if (size < 1 || size > 50) throw new InvalidInputException("Choose a page size from 1 to 50.");
        places.requireTools(filter.tool());
        var unlinked = filter.unlinked();
        if (unlinked != null && !(reader.member() && reader.admin()))
            throw new InvalidInputException("Only workspace admins can ask who has not linked an account.");
        places.requireTools(unlinked);
        var after = cursor == null ? null : decode(cursor);
        var words = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
        var everybody = all(seen, reader.admin()).stream()
                .map(listed -> within == null ? listed : inside(listed, within.key()))
                .filter(listed -> within == null || !listed.memberships().isEmpty())
                .toList();
        var missing = unlinked == null
                ? null
                : links.read(
                        workspaceId,
                        members(everybody.stream().map(Listed::person).toList()));
        var people = everybody.stream()
                .filter(listed -> filter.keeps(listed.person()))
                .filter(listed -> missing == null
                        || (isMember(listed.person())
                                && missing.missing(accountId(listed.person()), requireNonNull(unlinked))))
                .filter(listed -> words.isEmpty() || matches(listed.person(), words))
                .filter(listed -> after == null || after.isBefore(listed.person()))
                .sorted(Comparator.comparing(Listed::person, ORDER))
                .limit(size + 1L)
                .toList();
        var shown = people.subList(0, Math.min(size, people.size()));
        return new CursorPageDTO<>(
                linked(workspaceId, reader, shown),
                people.size() <= size
                        ? null
                        : Position.of(people.get(size - 1).person()).encode());
    }

    private static Listed inside(Listed listed, String place) {
        return new Listed(
                listed.person(),
                listed.memberships().stream()
                        .filter(membership -> membership.placeKey().equals(place))
                        .toList());
    }

    /** The people behind these keys. A key of somebody whom the reader may not see is left out. */
    public List<Listed> named(WorkPlaces.Seen seen, Reader reader, Collection<String> keys) {
        var found = new ArrayList<>(all(seen, reader.admin()).stream()
                .filter(listed -> keys.contains(listed.person().key()))
                .toList());
        var mine = memberKey(reader.accountId());
        if (keys.contains(mine)
                && found.stream().noneMatch(listed -> listed.person().key().equals(mine)))
            hiddenSelf(seen.workspaceId(), reader)
                    .ifPresent(self -> found.add(new Listed(self, seen.ownMemberships())));
        return found;
    }

    /** Admins also read a person who left, so that they can bring them back. */
    public PersonDTO one(long workspaceId, Reader reader, String key) {
        return find(workspaceId, reader, key).orElseThrow(() -> new EntityNotFoundException("Person", key));
    }

    /** The reader, who is a member. A hidden member gets their accounts too, and is not told that they are hidden. */
    public PersonDTO me(long workspaceId, Reader reader) {
        var key = memberKey(reader.accountId());
        return find(workspaceId, reader, key)
                .or(() -> hiddenSelf(workspaceId, reader)
                        .map(self ->
                                withLinks(workspaceId, reader, List.of(self)).getFirst()))
                .orElseThrow(() -> new EntityNotFoundException("Person", key));
    }

    /** The reader, a member whom the list of people leaves out for everybody. */
    private Optional<PersonDTO> hiddenSelf(long workspaceId, Reader reader) {
        return keys.managed(workspaceId).stream()
                .filter(row -> row.membership().accountId() == reader.accountId()
                        && row.membership().leftAt() == null)
                .findFirst()
                .map(row -> {
                    var draft = new Draft(memberKey(reader.accountId()), row.account());
                    addLinked(draft, row.account());
                    return person(draft, account -> null);
                });
    }

    private Optional<PersonDTO> find(long workspaceId, Reader reader, String key) {
        return all(places.seen(workspaceId, reader), reader.admin()).stream()
                .map(Listed::person)
                .filter(candidate -> candidate.key().equals(key))
                .findFirst()
                .map(person -> withLinks(workspaceId, reader, List.of(person)).getFirst());
    }

    private List<Listed> linked(long workspaceId, Reader reader, List<Listed> people) {
        var told = withLinks(
                workspaceId, reader, people.stream().map(Listed::person).toList());
        return IntStream.range(0, people.size())
                .mapToObj(at -> new Listed(told.get(at), people.get(at).memberships()))
                .toList();
    }

    /** Links tell which tools the workspace connects, so an instance admin outside it does not get them. */
    private List<PersonDTO> withLinks(long workspaceId, Reader reader, List<PersonDTO> people) {
        var told = people.stream()
                .filter(person -> reader.member()
                        && isMember(person)
                        && (reader.admin() || accountId(person) == reader.accountId()))
                .toList();
        if (told.isEmpty()) return people;
        var read = links.read(workspaceId, members(told));
        return people.stream()
                .map(person -> {
                    if (!told.contains(person)) return person;
                    long account = accountId(person);
                    return person.withLinks(links.of(read, account, account == reader.accountId()));
                })
                .toList();
    }

    private static boolean isMember(PersonDTO person) {
        return person.member() != null && !person.left();
    }

    private static List<Long> members(List<PersonDTO> people) {
        return people.stream()
                .filter(PeopleService::isMember)
                .map(PeopleService::accountId)
                .toList();
    }

    private static long accountId(PersonDTO member) {
        return accountId(requireNonNull(member.member()));
    }

    static long accountId(AccountRefDTO member) {
        return Long.parseLong(member.id());
    }

    /** The accounts that the key names for this reader. Empty for a person that the reader may not see. */
    public List<Visible> accounts(long workspaceId, long accountId, String key) {
        return all(places.seen(workspaceId, accountId), false).stream()
                .map(Listed::person)
                .filter(person -> person.key().equals(key))
                .flatMap(person -> person.accounts().stream().map(PersonAccountDTO::reference))
                .toList();
    }

    /** One person while their accounts are collected. */
    private record Draft(
            String key,
            @Nullable AccountRefDTO member,
            Map<String, Account> accounts,
            @Nullable ManagedMembership membership,
            boolean hidden) {
        Draft(String key, @Nullable AccountRefDTO member) {
            this(key, member, new LinkedHashMap<>(), null, false);
        }
    }

    private record Account(Person person, List<Member> memberships) {}

    private List<Listed> all(WorkPlaces.Seen seen, boolean admin) {
        var rosters = seen.members();
        var active = seen.people();
        var standing = keys.standing(
                seen.workspaceId(),
                Stream.concat(rosters.stream().map(Member::person), active.stream())
                        .toList());
        var drafts = new LinkedHashMap<String, Draft>();
        standing.members().forEach((id, member) -> {
            if (!standing.withheld().contains(id)) drafts.put(memberKey(id), new Draft(memberKey(id), member));
        });
        if (admin) addManaged(drafts, keys.managed(seen.workspaceId()));
        for (var membership : rosters) {
            var key = standing.key(membership.person());
            if (key != null)
                account(drafts, key, membership.person()).memberships().add(membership);
        }
        for (var person : active) {
            var key = standing.key(person);
            if (key != null) account(drafts, key, person);
        }
        for (var draft : drafts.values()) if (draft.member() != null) addLinked(draft, draft.member());
        var marked = admin
                ? settings.stream()
                        .flatMap(tool -> tool.automatedAccounts(seen.workspaceId()).stream())
                        .collect(Collectors.toSet())
                : Set.<String>of();
        return drafts.values().stream()
                .map(draft -> new Listed(
                        person(draft, account -> admin ? automatedBy(account, marked) : null),
                        draft.accounts().values().stream()
                                .flatMap(account -> account.memberships().stream())
                                .toList()))
                .toList();
    }

    /**
     * What the workspace stores about each person, with the people whom no member sees. Somebody who is hidden and not a
     * member now is found by each of their accounts, as they were before they were hidden.
     */
    private static void addManaged(Map<String, Draft> drafts, List<MembershipViews.Managed> stored) {
        for (var row : stored) {
            var membership = row.membership();
            var key = memberKey(membership.accountId());
            if (!membership.neverJoined())
                drafts.put(key, new Draft(key, row.account(), new LinkedHashMap<>(), membership, membership.hidden()));
            if (!membership.hidden() || membership.leftAt() == null) continue;
            linked(row.account()).forEach(reference -> {
                var account = new Person(accountKey(reference), reference, false, membership.accountId());
                var draft = new Draft(account.key(), null, new LinkedHashMap<>(), null, true);
                draft.accounts().put(account.key(), new Account(account, List.of()));
                drafts.put(account.key(), draft);
            });
        }
    }

    private static @Nullable AutomatedBy automatedBy(Person account, Set<String> marked) {
        if (marked.contains(account.key())) return AutomatedBy.ADMIN;
        return account.automated() ? AutomatedBy.TOOL : null;
    }

    private static Stream<Visible> linked(AccountRefDTO account) {
        return account.identities().stream()
                .map(ProviderIdentityRefDTO::reference)
                .flatMap(reference -> reference instanceof Visible visible ? Stream.of(visible) : Stream.empty());
    }

    private static String accountKey(Visible reference) {
        return PlaceReader.key(IntegrationKind.fromName(reference.origin().provider()), "account", reference.id());
    }

    private static Account account(Map<String, Draft> drafts, String key, Person person) {
        var draft = drafts.computeIfAbsent(key, ignored -> new Draft(key, null));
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
        linked(member)
                .filter(reference -> !known.getOrDefault(reference.origin().provider(), List.of())
                        .contains(reference.id()))
                .forEach(reference -> {
                    var key = accountKey(reference);
                    draft.accounts().putIfAbsent(key, new Account(new Person(key, reference, false, null), List.of()));
                });
    }

    private static PersonDTO person(Draft draft, Function<Person, @Nullable AutomatedBy> automatedBy) {
        var member = draft.member();
        var accounts = draft.accounts().values().stream()
                .map(account -> {
                    var by = automatedBy.apply(account.person());
                    return new PersonAccountDTO(
                            account.person().key(),
                            account.person().reference(),
                            account.person().automated() || by != null,
                            by);
                })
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
        var membership = draft.membership();
        return new PersonDTO(
                draft.key(),
                name,
                avatarUrl,
                member,
                membership == null
                        ? null
                        : new PersonMembershipDTO(
                                membership.role(), membership.roleSource(), membership.joinedAt(), membership.leftAt()),
                draft.hidden() ? true : null,
                accounts,
                null);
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
