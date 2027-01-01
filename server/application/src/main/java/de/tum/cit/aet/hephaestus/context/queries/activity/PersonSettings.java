package de.tum.cit.aet.hephaestus.context.queries.activity;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.spi.ActivityScmFacts;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceMemberships;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditSnapshot;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** What an admin sets about a mirrored account. The caller proves that the workspace may name the account. */
@Service
@RequiredArgsConstructor
public class PersonSettings {
    private final ActivityAutomationRepository automation;
    private final WorkspaceQueries workspaces;
    private final WorkspaceMemberships memberships;
    private final ActivityScmFacts scm;
    private final AuditLog audit;
    private final PersonDataCopyFence fence;
    private final Removals removals;

    @Transactional(readOnly = true)
    public Set<Long> automated(long workspaceId) {
        return automation.findUserIds(workspaceId);
    }

    @Transactional
    public void markAutomated(long workspaceId, long userId, boolean automated) {
        fence.holdForCapture();
        if (!holdUser(userId)) throw new EntityNotFoundException("Person", userId);
        var _ = workspaces
                .findByIdForUpdate(workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceId));
        var id = new ActivityAutomation.Id(workspaceId, userId);
        boolean before = automation.existsById(id);
        if (before == automated) return;
        if (automated) {
            var mark = new ActivityAutomation();
            mark.setId(id);
            mark.setUser(scm.userReference(userId));
            automation.save(mark);
        } else {
            automation.deleteById(id);
        }
        audit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.ACTIVITY_AUTOMATION,
                userId,
                workspaceId,
                new AutomationSnapshot(before),
                new AutomationSnapshot(automated)));
    }

    @Transactional
    public void hide(long workspaceId, long userId, boolean hidden) {
        fence.holdForCapture();
        setHidden(workspaceId, memberships.accountIdForUser(userId), hidden);
    }

    @Transactional
    public void show(long workspaceId, long accountId) {
        fence.holdForCapture();
        setHidden(workspaceId, accountId, false);
    }

    /** Holds the person whose mirrored account this is. No account, or one of an erased person, is not held. */
    private boolean holdUser(long userId) {
        return scm.user(userId)
                .map(user -> removals.holdForWrite(List.of(new PersonIdentity(
                        user.getServerId(), user.getNativeId().toString(), null))))
                .orElse(false);
    }

    private void setHidden(long workspaceId, long accountId, boolean hidden) {
        if (!removals.holdForAccount(accountId, Removals.AccountWrite.CONTENT))
            throw new EntityNotFoundException("Person", accountId);
        memberships.setContributorHidden(workspaceId, accountId, hidden);
    }

    record AutomationSnapshot(boolean treatAsAutomation) implements ConfigAuditSnapshot {}
}
