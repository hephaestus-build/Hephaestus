package de.tum.cit.aet.hephaestus.context.queries.people;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.AccountSettings;
import de.tum.cit.aet.hephaestus.context.queries.people.PeopleService.Reader;
import de.tum.cit.aet.hephaestus.context.queries.people.PersonDTO.AutomatedBy;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.MembershipService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import java.util.List;
import java.util.Optional;
import java.util.function.Predicate;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * What an admin changes about a person: only what is Hephaestus's own. Each change starts from the person as the admin
 * sees them, so nobody can change somebody whom they cannot find. A repeated change does nothing.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(propagation = Propagation.NEVER)
public class PeopleAdministration {
    private final PeopleService people;
    private final PersonCollector collected;
    private final MembershipService memberships;
    private final List<AccountSettings> settings;

    public void hide(long workspaceId, Reader admin, String personKey, boolean hidden) {
        var person = people.one(workspaceId, admin, personKey);
        if (person.isHidden() == hidden) return;
        if (person.member() != null) {
            memberships.updateMemberVisibility(workspaceId, PeopleService.accountId(person.member()), hidden);
            return;
        }
        // The flag is the person's, so each account that they linked can take it back, also one that no tool can hide.
        var outside = hidden ? Optional.<Long>empty() : collected.hiddenOutside(workspaceId, personKey);
        if (outside.isPresent()) {
            settings.forEach(tool -> tool.showPerson(workspaceId, outside.get()));
        } else if (!set(tool -> tool.hideAccount(workspaceId, personKey, hidden))) {
            throw new InvalidInputException("This account cannot be hidden.");
        }
    }

    public void markAutomated(long workspaceId, Reader admin, String personKey, String accountKey, boolean automated) {
        var account = people.one(workspaceId, admin, personKey).accounts().stream()
                .filter(candidate -> candidate.key().equals(accountKey))
                .findFirst()
                .orElseThrow(() -> new EntityNotFoundException("Account", accountKey));
        if (account.automated() == automated) return;
        if (account.automatedBy() == AutomatedBy.TOOL)
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "The tool says that this account is automated. You cannot change it here.");
        if (!set(tool -> tool.markAutomated(workspaceId, accountKey, automated)))
            throw new InvalidInputException("This account cannot be marked as automated.");
    }

    /** Changes the role of a member, or brings back somebody who left. */
    public void giveRole(long workspaceId, Reader admin, String personKey, WorkspaceRole role) {
        memberships.assignRole(workspaceId, memberId(workspaceId, admin, personKey), role);
    }

    public void followTool(long workspaceId, Reader admin, String personKey) {
        memberships.followProviderRole(workspaceId, memberId(workspaceId, admin, personKey));
    }

    public void remove(long workspaceId, Reader admin, String personKey) {
        memberships.removeMembership(workspaceId, memberId(workspaceId, admin, personKey));
    }

    private long memberId(long workspaceId, Reader admin, String personKey) {
        var member = people.one(workspaceId, admin, personKey).member();
        if (member == null) throw new EntityNotFoundException("Membership", personKey);
        return PeopleService.accountId(member);
    }

    private boolean set(Predicate<AccountSettings> change) {
        return settings.stream().anyMatch(change);
    }
}
