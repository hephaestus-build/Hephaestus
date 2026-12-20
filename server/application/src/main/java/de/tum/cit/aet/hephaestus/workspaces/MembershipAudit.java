package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditPort;
import de.tum.cit.aet.hephaestus.accounts.event.RoleChangedEvent;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournal;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PrivacyJournalKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredMemberships;
import de.tum.cit.aet.hephaestus.workspaces.spi.MemberRemovalContributor;
import java.time.Clock;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Component;

/** Records membership changes in the configuration audit, and tells the people a role change affects. */
@Component
@RequiredArgsConstructor
class MembershipAudit {
    private final ConfigAuditPort configAudit;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final PrivacyJournal journal;
    // The project module records an admin's removal; a runtime role without it records none.
    private final ObjectProvider<MemberRemovalContributor> removalContributors;

    /**
     * Records an admin's removal of the member, or the confirmation of a removal that ended the membership before, for
     * every module that keeps one. The caller holds the workspace row locked for update.
     */
    void removedByAdmin(long workspaceId, long accountId) {
        removalContributors.orderedStream().forEach(contributor -> contributor.removedByAdmin(workspaceId, accountId));
    }

    /** Records unchanged roles and the initial provider roster, without a role-change event. */
    void record(ConfigAuditEntry entry) {
        configAudit.record(entry);
    }

    /**
     * Records a change of a member's role: the {@code WORKSPACE_ROLE} audit row, and the event that tells the people
     * the change affects once it commits. Every role change goes through here, whoever or whatever made it.
     *
     * @param member the membership as it is after the change; a member who left holds no role
     * @param previousRole the role before the change, or {@code null} when the account was not a current member
     * @param actingAccountId the person who made the change, or {@code null} for the provider sync
     */
    void roleChanged(
            ConfigAuditEntry entry,
            Membership member,
            Membership.@Nullable WorkspaceRole previousRole,
            @Nullable Long actingAccountId) {
        configAudit.record(entry);
        var role = member.getLeftAt() == null ? member.getRole() : null;
        if (previousRole == role) return;
        if (role == null) {
            long accountId = Objects.requireNonNull(member.getAccountId());
            journal.record(
                    PrivacyJournalKind.MEMBERSHIP_ENDED,
                    Map.of(
                            "workspaceId",
                            member.getWorkspace().getId(),
                            "accountId",
                            accountId,
                            "endedBy",
                            endedBy(member, accountId, actingAccountId)));
        }
        events.publishEvent(new RoleChangedEvent(
                UUID.randomUUID(),
                Objects.requireNonNull(member.getAccountId()),
                member.getWorkspace().getId(),
                eventRole(previousRole),
                eventRole(role),
                actingAccountId,
                clock.instant(),
                false));
    }

    /**
     * Who ended the membership, as its role source tells provider sync: no acting person is the provider, and a person
     * who ended their own membership leaves it with the {@code PERSON} source. Whoever else ended it is an administrator.
     */
    private static RestoredMemberships.EndedBy endedBy(
            Membership member, long accountId, @Nullable Long actingAccountId) {
        if (actingAccountId == null) return RestoredMemberships.EndedBy.PROVIDER;
        return actingAccountId == accountId && member.getRoleSource() == Membership.RoleSource.PERSON
                ? RestoredMemberships.EndedBy.PERSON
                : RestoredMemberships.EndedBy.ADMIN;
    }

    void confirmDeparture(long workspaceId, long accountId) {
        journal.confirmPending(
                PrivacyJournalKind.MEMBERSHIP_ENDED, Map.of("workspaceId", workspaceId, "accountId", accountId));
    }

    private static RoleChangedEvent.@Nullable Role eventRole(Membership.@Nullable WorkspaceRole role) {
        return role == null
                ? null
                : switch (role) {
                    case OWNER -> RoleChangedEvent.Role.OWNER;
                    case ADMIN -> RoleChangedEvent.Role.ADMIN;
                    case MEMBER -> RoleChangedEvent.Role.MEMBER;
                };
    }
}
