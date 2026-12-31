package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The repository files that a saved case was made with. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ScmSavedFiles {
    private final ScmItemService items;
    private final ScmWorkCapture workCapture;
    private final ScmGitTree tree;
    private final ScmItemTransactions transactions;

    /**
     * The files at {@code commit}, also after the work got newer commits. The caller has checked the access to the
     * case. It fetches nothing: a commit that the mirror no longer holds cannot be read.
     */
    public SourceOperations.Files at(ItemRef item, String commit) {
        var key = transactions.read(() ->
                workCapture.reviewedRepository(items.pin(item, null), null).key());
        return tree.files(key, commit);
    }
}
