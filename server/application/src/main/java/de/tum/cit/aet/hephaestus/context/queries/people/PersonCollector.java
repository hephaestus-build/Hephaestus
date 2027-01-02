package de.tum.cit.aet.hephaestus.context.queries.people;

import de.tum.cit.aet.hephaestus.accounts.identities.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.accounts.identities.dto.ProviderIdentityRefDTO;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference.Visible;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.AccountSettings;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceReader;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceReader.Member;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceReader.Person;
import de.tum.cit.aet.hephaestus.context.queries.people.PeopleService.Listed;
import de.tum.cit.aet.hephaestus.context.queries.people.PersonDTO.AutomatedBy;
import de.tum.cit.aet.hephaestus.context.queries.people.PersonDTO.PersonAccountDTO;
import de.tum.cit.aet.hephaestus.context.queries.people.PersonDTO.PersonMembershipDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.ManagedMembership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipViews;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Puts the accounts that a reader sees together into people: the members, and the accounts that no member linked. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class PersonCollector {
    private final PersonKeys keys;
    private final List<AccountSettings> settings;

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

    List<Listed> everybody(WorkPlaces.Seen seen, boolean admin) {
        var rosters = seen.members();
        var active = seen.people();
        var standing = keys.standing(
                seen.workspaceId(),
                Stream.concat(rosters.stream().map(Member::person), active.stream())
                        .toList());
        var drafts = new LinkedHashMap<String, Draft>();
        standing.members().forEach((id, member) -> {
            if (!standing.withheld().contains(id))
                drafts.put(PersonKeys.ofMember(id), new Draft(PersonKeys.ofMember(id), member));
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
            var key = PersonKeys.ofMember(membership.accountId());
            if (membership.joinedAt() != null)
                drafts.put(key, new Draft(key, row.account(), new LinkedHashMap<>(), membership, membership.hidden()));
            if (!hiddenOutside(row)) continue;
            linked(row.account()).forEach(reference -> {
                var account = new Person(accountKey(reference), reference, false, membership.accountId());
                var draft = new Draft(account.key(), null, new LinkedHashMap<>(), null, true);
                draft.accounts().put(account.key(), new Account(account, List.of()));
                drafts.put(account.key(), draft);
            });
        }
    }

    private static boolean hiddenOutside(MembershipViews.Managed row) {
        return row.membership().hidden() && row.membership().leftAt() != null;
    }

    /** The Hephaestus account of a hidden person who is not a member now, by the key of any account that they linked. */
    Optional<Long> hiddenOutside(long workspaceId, String accountKey) {
        return keys.managed(workspaceId).stream()
                .filter(PersonCollector::hiddenOutside)
                .filter(row -> linked(row.account())
                        .anyMatch(reference -> accountKey(reference).equals(accountKey)))
                .map(row -> row.membership().accountId())
                .findFirst();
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
                                membership.role(),
                                membership.roleSource(),
                                Objects.requireNonNull(membership.joinedAt()),
                                membership.leftAt()),
                draft.hidden() ? true : null,
                accounts,
                null);
    }

    /**
     * The reader, if they are here now and the list of people leaves them out for everybody. Their accounts have the ids
     * that the places name: a link alone does not know the id in every tool.
     */
    Optional<PersonDTO> hiddenMember(WorkPlaces.Seen seen) {
        long accountId = seen.accountId();
        return keys.managed(seen.workspaceId()).stream()
                .filter(row -> row.membership().accountId() == accountId
                        && row.membership().leftAt() == null)
                .findFirst()
                .map(row -> {
                    var draft = new Draft(PersonKeys.ofMember(accountId), row.account());
                    Stream.concat(seen.ownMemberships().stream().map(Member::person), seen.people().stream())
                            .filter(person -> Objects.equals(person.accountId(), accountId))
                            .forEach(person ->
                                    draft.accounts().putIfAbsent(person.key(), new Account(person, List.of())));
                    addLinked(draft, row.account());
                    return person(draft, account -> null);
                });
    }
}
