package de.tum.cit.aet.hephaestus.practices.catalog;

import de.tum.cit.aet.hephaestus.accounts.access.SecurityUtils;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditPort;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.CanonicalDigest;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.practices.catalog.dto.PracticeReleaseFieldDTO;
import de.tum.cit.aet.hephaestus.practices.catalog.dto.PracticeReleaseProposalDTO;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeDefinitionSnapshot;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeGroup;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeGroupRepository;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeGroupService;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeGroupSnapshot;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinitionField;
import de.tum.cit.aet.hephaestus.practices.version.PracticeDefinitionMerge;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReleaseChoice;
import de.tum.cit.aet.hephaestus.practices.version.PracticeReviewDigest;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.practices.version.SourceContractPins;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
    private final PracticeReviewDigest digest;
    private final CatalogLock catalogLock;
    private final PracticeRepository practices;
    private final PracticeGroupRepository groupRepository;
    private final PracticeGroupService groups;
    private final PracticeVersionService versions;
    private final SourceContractPins pins;
    private final WorkspaceQueries workspaces;
    private final JsonMapper mapper;
    private final ConfigAuditPort audit;

    public List<PracticeReleaseProposalDTO> list(WorkspaceContext ctx) {
        var effective = catalog.effectiveCatalog();
        return practices.findAllForCatalog(ctx.id()).stream()
                .filter(practice -> practice.getCatalogSlug() != null)
                .filter(practice -> effective
                        .practice(Objects.requireNonNull(practice.getCatalogSlug()))
                        .map(offer -> !pins.same(practice.getCatalogBase(), offer.effective()))
                        .orElse(false))
                .map(practice -> proposal(practice, effective))
                .toList();
    }

    public PracticeReleaseProposalDTO get(WorkspaceContext ctx, String slug) {
        return proposal(practice(ctx, slug));
    }

    private PracticeReleaseProposalDTO proposal(Practice practice) {
        return proposal(practice, catalog.effectiveCatalog());
    }

    private PracticeReleaseProposalDTO proposal(Practice practice, EffectiveCatalog effective) {
        var source = practice.getCatalogSlug();
        if (source == null) throw new EntityNotFoundException("Practice release", practice.getSlug());
        var offer =
                effective.practice(source).orElseThrow(() -> new EntityNotFoundException("Catalog practice", source));
        var base = practice.getCatalogBase();
        var current = versions.definitionOf(practice.getCurrentVersion());
        // The preview shows what a reset saves, so a pin that the reset keeps is no difference.
        var offered = pins.forCatalog(current, offer.effective().definition());
        String tag = tag(practice, offer.etag());
        return new PracticeReleaseProposalDTO(
                practice.getSlug(),
                Objects.requireNonNull(practice.getCurrentVersion().getId()).toString(),
                current,
                base == null ? null : base.definition(),
                offered,
                digest.of(offered),
                tag,
                pins.changes(base == null ? null : base.definition(), current, offered).stream()
                        .map(change -> new PracticeReleaseFieldDTO(
                                change.field(), change.changedLocally(), change.offeredChanged(), change.conflict()))
                        .toList());
    }

    @Transactional
    public Practice accept(
            WorkspaceContext ctx,
            String slug,
            @Nullable EntityTagPrecondition precondition,
            Map<PracticeDefinitionField, PracticeReleaseChoice> choices) {
        lock(ctx);
        Practice practice = practice(ctx, slug);
        var proposal = proposal(practice);
        EntityTagPrecondition.requireExact(precondition, proposal.etag());
        var before = PracticeDefinitionSnapshot.of(practice, mapper);
        var merged = PracticeDefinitionMerge.apply(
                pins.changes(proposal.base(), proposal.current(), proposal.offered()),
                proposal.current(),
                proposal.offered(),
                choices);
        versions.appendFromCatalog(
                practice, merged, SecurityUtils.getCurrentAccountId().orElseThrow());
        practice.setCatalogBase(catalog.practice(Objects.requireNonNull(practice.getCatalogSlug()))
                .effective());
        practices.save(practice);
        auditPractice(ctx, practice, before);
        return practice;
    }

    @Transactional
    public void decline(WorkspaceContext ctx, String slug, @Nullable EntityTagPrecondition precondition) {
        lock(ctx);
        Practice practice = practice(ctx, slug);
        EntityTagPrecondition.requireExact(precondition, proposal(practice).etag());
        var before = PracticeDefinitionSnapshot.of(practice, mapper);
        practice.setCatalogBase(catalog.practice(Objects.requireNonNull(practice.getCatalogSlug()))
                .effective());
        practices.save(practice);
        auditPractice(ctx, practice, before);
    }

    @Transactional
    public Practice reset(WorkspaceContext ctx, String slug, @Nullable EntityTagPrecondition precondition) {
        lock(ctx);
        Practice practice = practice(ctx, slug);
        var proposal = proposal(practice);
        EntityTagPrecondition.requireExact(precondition, proposal.etag());
        var before = PracticeDefinitionSnapshot.of(practice, mapper);
        var document = catalog.practice(Objects.requireNonNull(practice.getCatalogSlug()))
                .effective();
        if (!practice.getKind().equals(document.kind()))
            throw new InvalidInputException("A catalog reset cannot change the practice's item kind.");
        groups.restoreCatalogBinding(ctx, practice, document.groupSlug());
        versions.appendFromCatalog(
                practice,
                document.definition(),
                SecurityUtils.getCurrentAccountId().orElseThrow());
        practice.setCatalogBase(document);
        practices.save(practice);
        auditPractice(ctx, practice, before);
        return practice;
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

    private String tag(Practice practice, String offeredTag) {
        return new CanonicalDigest()
                .add(practice.getId().toString())
                .add(Objects.requireNonNull(practice.getCurrentVersion().getId())
                        .toString())
                .addNullable(
                        practice.getCatalogBase() == null ? null : mapper.writeValueAsString(practice.getCatalogBase()))
                .add(offeredTag)
                // A reset also restores the catalog group, so a move after the preview makes the preview stale.
                .addNullable(
                        practice.getGroup() == null
                                ? null
                                : Objects.requireNonNull(practice.getGroup().getId())
                                        .toString())
                .addInt(practice.getPosition())
                .hex();
    }

    private Practice practice(WorkspaceContext ctx, String slug) {
        return practices
                .findByWorkspaceIdAndSlug(ctx.id(), slug)
                .orElseThrow(() -> new EntityNotFoundException("Practice", slug));
    }

    private void lock(WorkspaceContext ctx) {
        catalogLock.acquire();
        if (workspaces.findByIdForUpdate(ctx.id()).isEmpty())
            throw new EntityNotFoundException("Workspace", ctx.slug());
    }
}
