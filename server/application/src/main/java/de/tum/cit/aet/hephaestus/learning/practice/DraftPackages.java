package de.tum.cit.aet.hephaestus.learning.practice;

import de.tum.cit.aet.hephaestus.learning.version.FolderWorkflow;
import de.tum.cit.aet.hephaestus.learning.version.WorkflowDrafts;
import de.tum.cit.aet.hephaestus.learning.version.WorkflowVersionService;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.ProblemType;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Stores the workflow package of a practice draft. The caller holds the catalog lock and the transaction. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class DraftPackages {
    private final WorkflowVersionService packages;
    private final WorkflowDrafts workflows;

    /** The stored version of the package. A compiled package becomes the draft of its workflow. */
    long save(long ws, FolderWorkflow folder, PracticeChanges.@Nullable Compiled compiled) {
        return compiled == null ? packages.save(ws, folder.key(), folder.files(), null) : draft(ws, folder, compiled);
    }

    private long draft(long ws, FolderWorkflow folder, PracticeChanges.Compiled compiled) {
        var state = workflows.read(ws, compiled.account(), folder.key(), null, true);
        if (state.draft() != null && state.files().equals(folder.files()))
            return Long.parseLong(Objects.requireNonNull(state.draft()));
        // Without a base the caller has not said which draft it replaces, so a newer draft stays. The expected version
        // of the practice guards a draft that the practice already has. This read holds the workflow until the
        // transaction ends.
        var base = compiled.base();
        if (base == null && workflows.hasNewerDraft(ws, state))
            throw ProblemType.PRACTICE_VERSION_CHANGED.conflict(
                    "This workflow has a newer draft. Open the draft before you replace it.", null);
        if (!workflows.edit(
                ws,
                compiled.account(),
                folder.key(),
                new WorkflowDrafts.Edit(
                        base == null ? state.draft() : base.expectedVersion(),
                        base == null ? state.draftRevision() : base.draftRevision(),
                        base == null ? state.practices() : base.practices(),
                        folder.files(),
                        compiled.content())))
            throw ProblemType.PRACTICE_VERSION_CHANGED.conflict(
                    "The workflow changed. Open the draft again before you save.", null);
        return Long.parseLong(Objects.requireNonNull(workflows
                .read(ws, compiled.account(), folder.key(), null, false)
                .draft()));
    }
}
