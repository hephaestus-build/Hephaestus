package de.tum.cit.aet.hephaestus.context.queries.people;

import de.tum.cit.aet.hephaestus.accounts.identities.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.PlaceReader.Person;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipViews;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;

/**
 * The key of the person behind an account in a tool. One person has one key: a member's accounts carry the key of the
 * member, and an account that no member linked carries its own.
 */
@NamedInterface("people")
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class PersonKeys {
    private final MembershipViews memberships;
    private final Removals removals;

    /**
     * Who of a workspace is shown, for the accounts of one read. Pass every account that the read names, so that one
     * question answers which of them are being removed.
     */
    public Standing standing(long workspaceId, Collection<Person> accounts) {
        return standing(workspaceId, accounts, null);
    }

    /**
     * The same for one reader, who sees their own work also while the workspace hides them. Somebody who is being
     * removed is shown to nobody.
     */
    public Standing standing(long workspaceId, Collection<Person> accounts, long readerAccountId) {
        return standing(workspaceId, accounts, Long.valueOf(readerAccountId));
    }

    private Standing standing(long workspaceId, Collection<Person> accounts, @Nullable Long reader) {
        var members = memberships.shown(workspaceId);
        var linking = accounts.stream()
                .map(Person::accountId)
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(HashSet::new));
        linking.addAll(members.keySet());
        var withheld = new HashSet<>(memberships.hidden(workspaceId));
        boolean own = reader != null && withheld.remove(reader);
        withheld.addAll(removals.removedAccounts(linking));
        return new Standing(members, Set.copyOf(withheld), own ? reader : null);
    }

    /** What the workspace stores about each person, for its admins. Nobody who is being removed is in it. */
    List<MembershipViews.Managed> managed(long workspaceId) {
        var stored = memberships.managed(workspaceId);
        var removed = removals.removedAccounts(
                stored.stream().map(row -> row.membership().accountId()).toList());
        return stored.stream()
                .filter(row -> !removed.contains(row.membership().accountId()))
                .toList();
    }

    public static String ofMember(long accountId) {
        return "member." + accountId;
    }

    /**
     * @param members the members that the work pages show, by account id; a hidden or removed one stays in
     *     {@code withheld}
     * @param withheld the accounts of hidden members and of everybody who is being removed
     * @param own the account of the reader if the workspace hides them; null otherwise
     */
    public record Standing(
            Map<Long, AccountRefDTO> members,
            Set<Long> withheld,
            @Nullable Long own) {
        /** The key of the person, or null for an account of a hidden member or of somebody who is being removed. */
        public @Nullable String key(Person account) {
            var linkedBy = account.accountId();
            if (linkedBy == null) return account.key();
            if (withheld.contains(linkedBy)) return null;
            return members.containsKey(linkedBy) || linkedBy.equals(own) ? ofMember(linkedBy) : account.key();
        }
    }
}
