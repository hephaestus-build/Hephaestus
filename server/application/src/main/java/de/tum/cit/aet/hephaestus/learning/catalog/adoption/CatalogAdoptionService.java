package de.tum.cit.aet.hephaestus.learning.catalog.adoption;

import de.tum.cit.aet.hephaestus.learning.catalog.CatalogLock;
import de.tum.cit.aet.hephaestus.learning.practice.Practice;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeGroupService;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeService;
import de.tum.cit.aet.hephaestus.learning.practice.PracticeSlugConflictException;
import de.tum.cit.aet.hephaestus.organizations.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceQueries;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.web.errors.PreconditionFailedException;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@ConditionalOnServerRole
public class CatalogAdoptionService {

    private final CatalogAdoptionPlanAssembler plans;
    private final CatalogLock catalogLock;
    private final WorkspaceQueries workspaceRepository;
    private final PracticeGroupService groupService;
    private final PracticeService practiceService;

    @Transactional(readOnly = true)
    public List<CatalogPracticeSummaryDTO> list(WorkspaceContext context) {
        return plans.list(context);
    }

    @Transactional(readOnly = true)
    public CatalogAdoptionPlan preview(WorkspaceContext context, String slug) {
        return plans.plan(context, slug);
    }

    @Transactional(readOnly = true)
    public CatalogGroupAdoptionPlan previewGroup(WorkspaceContext context, String slug) {
        return plans.groupPlan(context, slug);
    }

    @Transactional
    public Practice adopt(WorkspaceContext context, String slug, String ifMatch) {
        catalogLock.acquire();
        lockWorkspace(context);

        CatalogAdoptionPlan plan;
        try {
            plan = plans.plan(context, slug);
        } catch (EntityNotFoundException exception) {
            throw new PreconditionFailedException(exception);
        }
        EntityTagPrecondition.requireExact(EntityTagPrecondition.parse(ifMatch), plan.etag());
        if (plan.availability() != CatalogAdoptionAvailability.AVAILABLE) {
            throw new PracticeSlugConflictException(
                    "A practice with slug “" + slug + "” already exists in this workspace.");
        }
        if (plan.groupDisposition() == CatalogGroupDisposition.CREATE_CATALOG_GROUP) {
            groupService.createGroupFromCatalog(
                    context,
                    Objects.requireNonNull(plan.groupSlug()),
                    Objects.requireNonNull(plan.groupDefinition()),
                    plan.groupPosition());
        }
        return practiceService.createPracticeFromCatalog(context, slug, plan.document());
    }

    @Transactional
    public CatalogGroupAdoptionResult adoptGroup(WorkspaceContext context, String slug, String ifMatch) {
        catalogLock.acquire();
        lockWorkspace(context);

        CatalogGroupAdoptionPlan plan;
        try {
            plan = plans.groupPlan(context, slug);
        } catch (EntityNotFoundException exception) {
            throw new PreconditionFailedException(exception);
        }
        EntityTagPrecondition.requireExact(EntityTagPrecondition.parse(ifMatch), plan.etag());
        if (plan.disposition() == CatalogGroupDisposition.CREATE_CATALOG_GROUP) {
            groupService.createGroupFromCatalog(context, slug, plan.definition(), plan.position());
        }
        List<Practice> added = plan.practices().stream()
                .filter(practice -> practice.availability() == CatalogAdoptionAvailability.AVAILABLE)
                .map(practice ->
                        practiceService.createPracticeFromCatalog(context, practice.slug(), practice.document()))
                .toList();
        List<Practice> moved = new ArrayList<>();
        int position = 0;
        for (CatalogGroupPracticeActionDTO action : plan.actions()) {
            if (action.action() == CatalogGroupPracticeAction.MOVE_TO_GROUP) {
                practiceService.movePractice(context, action.slug(), slug, position++);
                moved.add(practiceService.getPractice(context, action.slug()));
            } else if (action.action() == CatalogGroupPracticeAction.ADD) {
                position++;
            }
        }
        return new CatalogGroupAdoptionResult(added, List.copyOf(moved));
    }

    public record CatalogGroupAdoptionResult(List<Practice> added, List<Practice> moved) {}

    /** Serialises adoptions into one workspace; nothing here writes the workspace row itself. */
    private void lockWorkspace(WorkspaceContext context) {
        if (workspaceRepository.findByIdForUpdate(context.id()).isEmpty()) {
            throw new EntityNotFoundException("Workspace", context.slug());
        }
    }
}
