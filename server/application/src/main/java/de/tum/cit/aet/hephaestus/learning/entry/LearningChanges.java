package de.tum.cit.aet.hephaestus.learning.entry;

import de.tum.cit.aet.hephaestus.learning.LearningEntryChanged;
import de.tum.cit.aet.hephaestus.learning.entry.LearningEntryRepository.Entry;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import lombok.RequiredArgsConstructor;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The frame of every change of an entry: the lock of the workspace, the entry, and its line in the audit. */
@Service
@OwnerScope.StoredOwnerOperation
@ConditionalOnServerRole
@RequiredArgsConstructor
public class LearningChanges {
    private final LearningEntryRepository entries;
    private final WorkspaceQueries workspaces;
    private final OwnerScope owners;
    private final AuditLog audit;
    private final ApplicationEventPublisher events;

    /** One change of a published fact of an entry. */
    @FunctionalInterface
    public interface Change {
        void apply(Entry entry);
    }

    /** Runs one change under the lock of the workspace and records it in the audit. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void change(WorkspaceContext ctx, String key, Change change) {
        hold(ctx);
        var entry = entries.find(ctx.id(), key).orElseThrow(() -> new EntityNotFoundException("Entry", key));
        var before = entries.snapshot(ctx.id(), entry.id());
        change.apply(entry);
        audit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.LEARNING_ENTRY,
                entry.id(),
                ctx.id(),
                before,
                entries.snapshot(ctx.id(), entry.id())));
        events.publishEvent(new LearningEntryChanged(ctx.id(), entry.id()));
    }

    /** Binds the workspace and holds its lock: no second admin changes its entries until this transaction ends. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lock(WorkspaceContext ctx) {
        hold(ctx);
    }

    private void hold(WorkspaceContext ctx) {
        owners.ofWorkspaceJob(ctx.id());
        if (workspaces.findByIdForUpdate(ctx.id()).isEmpty())
            throw new EntityNotFoundException("Workspace", ctx.slug());
    }

    /** What an admin saw is still true, or the change is refused. */
    public static void requireSame(Object now, Object seen) {
        if (!now.equals(seen))
            throw ProblemType.CHANGED_SINCE_SHOWN.conflict("Somebody changed this list after you opened it.", null);
    }
}
