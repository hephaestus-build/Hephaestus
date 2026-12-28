package de.tum.cit.aet.hephaestus.practices.catalog;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.practices.catalog.dto.AcceptPracticeReleaseRequestDTO;
import de.tum.cit.aet.hephaestus.practices.catalog.dto.PracticeReleaseProposalDTO;
import de.tum.cit.aet.hephaestus.practices.catalog.dto.PracticeReleaseTargetDTO;
import de.tum.cit.aet.hephaestus.practices.catalog.dto.PreviewPracticeReleaseRequestDTO;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeChangeRefusedException;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeChangeRefusedException.Reason;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeChanges;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeDefinitionSnapshot;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeGroup;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeGroupRepository;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeGroupService;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeGroupSnapshot;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.version.PracticePublication.Channel;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReleaseChoice;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.Publication.TestState;
import de.tum.cit.aet.hephaestus.practices.version.WorkflowPin;
import de.tum.cit.aet.hephaestus.practices.version.WorkflowVersionService;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
@ConditionalOnServerRole
public class PracticeReleaseService {
    private final CatalogService catalog;
    private final PracticeReleasePlanner planner;
    private final CatalogLock catalogLock;
    private final PracticeRepository practices;
    private final PracticeGroupRepository groupRepository;
    private final PracticeGroupService groups;
    private final PracticeVersionService versions;
    private final WorkspaceQueries workspaces;
    private final JsonMapper mapper;
    private final AuditLog audit;
    private final PracticeChanges changes;
    private final WorkflowVersionService packages;

    public List<PracticeReleaseProposalDTO> list(WorkspaceContext ctx, boolean includeDeclined) {
        return planner.list(ctx, includeDeclined);
    }

    public PracticeReleaseProposalDTO get(WorkspaceContext ctx, String slug, boolean includeDeclined) {
        return planner.get(ctx, slug, includeDeclined);
    }

    public PracticeReleaseProposalDTO preview(
            WorkspaceContext ctx, String slug, PreviewPracticeReleaseRequestDTO request) {
        return planner.preview(ctx, slug, request);
    }

    /** The reset tool obtains the expected version from the same read as the preview. */
    public PracticeReleaseProposalDTO previewReset(WorkspaceContext ctx, String slug) {
        return planner.previewReset(ctx, slug);
    }

    @Transactional
    public List<Practice> accept(
            WorkspaceContext ctx,
            String slug,
            @Nullable EntityTagPrecondition precondition,
            AcceptPracticeReleaseRequestDTO request,
            Channel channel) {
        return apply(
                ctx,
                slug,
                precondition,
                new PreviewPracticeReleaseRequestDTO(
                        request.choices(), request.workflowChoice(), request.targets(), false),
                request.confirmNotTested(),
                channel);
    }

    @Transactional
    public Practice reset(
            WorkspaceContext ctx,
            PracticeReleaseTargetDTO target,
            @Nullable EntityTagPrecondition precondition,
            Channel channel) {
        return apply(
                        ctx,
                        target.practiceSlug(),
                        precondition,
                        new PreviewPracticeReleaseRequestDTO(
                                Map.of(), PracticeReleaseChoice.OFFERED, List.of(target), true),
                        false,
                        channel)
                .getFirst();
    }

    private List<Practice> apply(
            WorkspaceContext ctx,
            String slug,
            @Nullable EntityTagPrecondition precondition,
            PreviewPracticeReleaseRequestDTO request,
            boolean confirm,
            Channel channel) {
        lock(ctx);
        var data = planner.data(ctx);
        var open = data.practice(slug);
        var plan = planner.plan(open, data, request, precondition, true);
        var answers = request.targets().stream()
                .collect(Collectors.toMap(PracticeReleaseTargetDTO::practiceSlug, Function.identity()));
        for (var candidate : plan.selected()) {
            var view = candidate.view();
            if (view.blockedReason() != null)
                throw new PracticeChangeRefusedException(
                        Reason.INCOMPATIBLE_WORKFLOW, view.practiceSlug(), view.blockedReason());
            if (view.mixed() && !confirm)
                throw new PracticeChangeRefusedException(
                        Reason.MIXED_NOT_CONFIRMED,
                        view.practiceSlug(),
                        "Confirm that you want to use this combination without a test.");
        }
        plan.selected().stream()
                .map(candidate -> candidate.practice().getId())
                .sorted()
                .forEach(practices::findWithDraftsByIdForUpdate);
        var commands = new LinkedHashMap<PracticeChanges.Answered, TestState>();
        for (var candidate : plan.selected()) {
            var practice = candidate.practice();
            var folder = candidate.folder();
            var pin = candidate.keepWorkflow()
                    ? practice.getCurrentVersion().getWorkflow()
                    : folder == null
                            ? null
                            : new WorkflowPin(
                                    packages.save(ctx.id(), folder.key(), folder.files(), null), folder.practice());
            var answer = Objects.requireNonNull(answers.get(practice.getSlug()));
            var version = versions.prepareCatalog(
                    practice,
                    candidate.definition(),
                    pin,
                    candidate.exact(),
                    SecurityUtils.getCurrentAccountId().orElseThrow());
            if (candidate.exact()) {
                commands.put(
                        new PracticeChanges.Answered(
                                new PracticeChanges.Target(
                                        practice.getSlug(),
                                        Long.parseLong(answer.expectedVersionId()),
                                        Objects.requireNonNull(version.getId())),
                                answer.expectation(),
                                answer.reason()),
                        candidate.view().testState());
            }
        }
        changes.stageCatalog(ctx, commands, channel);
        for (var candidate : plan.selected()) {
            var row = candidate.practice();
            // A companion takes the shared package only. Keep an unrelated offer for its other fields open.
            if (!row.getSlug().equals(open.getSlug()) && !candidate.exact()) continue;
            var document = data.offer(row).effective();
            var before = PracticeDefinitionSnapshot.of(row, mapper);
            if (request.reset()) groups.restoreCatalogBinding(ctx, row, document.groupSlug());
            row.setCatalogBase(document);
            practices.save(row);
            auditPractice(ctx, row, before);
        }
        return plan.selected().stream().map(candidate -> candidate.practice()).toList();
    }

    @Transactional
    public void decline(
            WorkspaceContext ctx, String slug, @Nullable EntityTagPrecondition precondition, String expectedVersionId) {
        lock(ctx);
        var data = planner.data(ctx);
        var row = data.practice(slug);
        planner.selection(row, data, List.of(new PracticeReleaseTargetDTO(slug, expectedVersionId, null, null)));
        var plan = planner.plan(row, data, null, precondition, true);
        var before = PracticeDefinitionSnapshot.of(row, mapper);
        row.setCatalogBase(plan.document());
        practices.save(row);
        auditPractice(ctx, row, before);
    }

    @Transactional
    public PracticeGroup resetGroup(WorkspaceContext ctx, String slug, @Nullable EntityTagPrecondition precondition) {
        lock(ctx);
        PracticeGroup group = groupRepository
                .findByWorkspaceIdAndSlug(ctx.id(), slug)
                .orElseThrow(() -> new EntityNotFoundException("Practice group", slug));
        if (group.getCatalogSlug() == null) throw new EntityNotFoundException("Catalog group", slug);
        var offer = catalog.group(group.getCatalogSlug());
        EntityTagPrecondition.requireExact(precondition, groupResetTag(ctx, slug));
        var before = PracticeGroupSnapshot.of(group);
        var definition = offer.effective();
        group.setName(definition.name());
        group.setDescription(definition.description());
        group.setIcon(definition.icon());
        group.setColor(definition.color());
        group.setCatalogBase(definition);
        groupRepository.save(group);
        audit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.PRACTICE_GROUP,
                group.getId(),
                ctx.id(),
                before,
                PracticeGroupSnapshot.of(group)));
        return group;
    }

    public String groupResetTag(WorkspaceContext ctx, String slug) {
        var group = groups.getGroup(ctx, slug);
        var offer = group.getCatalogSlug() == null
                ? null
                : catalog.effectiveCatalog().group(group.getCatalogSlug()).orElse(null);
        return new CanonicalDigest()
                .add(group.getId().toString())
                .add(mapper.writeValueAsString(PracticeGroupSnapshot.of(group)))
                .addNullable(group.getCatalogBase() == null ? null : mapper.writeValueAsString(group.getCatalogBase()))
                .addNullable(offer == null ? null : offer.etag())
                .hex();
    }

    private void auditPractice(WorkspaceContext ctx, Practice practice, PracticeDefinitionSnapshot before) {
        audit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.PRACTICE_DEFINITION,
                practice.getId(),
                ctx.id(),
                before,
                PracticeDefinitionSnapshot.of(practice, mapper)));
    }

    private void lock(WorkspaceContext ctx) {
        catalogLock.acquire();
        if (workspaces.findByIdForUpdate(ctx.id()).isEmpty())
            throw new EntityNotFoundException("Workspace", ctx.slug());
    }
}
