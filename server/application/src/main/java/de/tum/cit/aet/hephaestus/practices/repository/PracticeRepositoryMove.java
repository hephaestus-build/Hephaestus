package de.tum.cit.aet.hephaestus.practices.repository;

import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.practices.PracticeService;
import de.tum.cit.aet.hephaestus.practices.catalog.CatalogPracticeDocument;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Applies Move to repository, once its folder was read outside a transaction. The setting the folder came from must
 * still be the workspace's: a set or unset in between would leave the practice bound to a repository that does not hold
 * its folder, and the next sync would take it for removed. A setting unset and set again is a new row whose revision
 * starts at 0 again, so its update time tells it apart. Set, unset and this move each lock the workspace row first, so
 * they run one after another.
 */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class PracticeRepositoryMove {
    private final PracticeRepositorySettingRepository settings;
    private final PracticeService practices;
    private final WorkspaceQueries workspaces;

    @Transactional
    public void apply(
            WorkspaceContext ctx,
            String slug,
            CatalogPracticeDocument document,
            PracticeRepositoryFolders.Folder folder) {
        if (workspaces.findByIdForUpdate(ctx.id()).isEmpty())
            throw new EntityNotFoundException("Workspace", ctx.slug());
        if (!folder.readUnder().isCurrent(settings.findById(ctx.id()).orElse(null)))
            throw new ResponseStatusException(
                    HttpStatus.CONFLICT, "The practice repository changed while its folder was read. Try again.");
        practices.moveToRepository(ctx, slug, document, folder.commit());
    }
}
