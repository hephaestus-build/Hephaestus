package de.tum.cit.aet.hephaestus.practices;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntityType;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditEntry;
import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditPort;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.practices.model.PracticeEditedIn;
import de.tum.cit.aet.hephaestus.practices.model.PracticeGroup;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.practices.FeedbackModeChoice;
import de.tum.cit.aet.hephaestus.workspaces.spi.FeedbackMode;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceQueries;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PracticeGroupService {
    private final PracticeGroupRepository groups;
    private final PracticeRepository practices;
    private final WorkspaceQueries workspaces;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    private final ConfigAuditPort audit;
    private final JsonMapper mapper;

    public List<PracticeGroup> listGroups(WorkspaceContext ctx, @Nullable Boolean shownOnly) {
        return Boolean.TRUE.equals(shownOnly)
                ? groups.findByWorkspaceIdAndShownToPeopleTrueOrderByPositionAscNameAsc(ctx.id())
                : groups.findByWorkspaceIdOrderByPositionAscNameAsc(ctx.id());
    }

    public PracticeGroup getGroup(WorkspaceContext ctx, String slug) {
        return groups.findByWorkspaceIdAndSlug(ctx.id(), slug)
                .orElseThrow(() -> new EntityNotFoundException("Practice group", slug));
    }

    @Transactional
    public PracticeGroup createGroup(
            WorkspaceContext ctx, String slug, GroupAttributes attributes, boolean shownToPeople) {
        return create(ctx, slug, attributes, shownToPeople, null);
    }

    private PracticeGroup create(
            WorkspaceContext ctx,
            String slug,
            GroupAttributes attributes,
            boolean shownToPeople,
            @Nullable GroupDefinition catalogDefinition) {
        lock(ctx);
        if (!slug.matches("[a-z0-9]+(?:-[a-z0-9]+)*") || slug.length() > 64)
            throw new InvalidInputException("Use a lowercase group slug with single hyphens.");
        if (groups.existsByWorkspaceIdAndSlug(ctx.id(), slug))
            throw new PracticeGroupSlugConflictException("This practice group slug already exists.");
        PracticeGroup group = new PracticeGroup();
        group.setWorkspace(Objects.requireNonNull(entityManager).getReference(Workspace.class, ctx.id()));
        group.setSlug(slug);
        group.setShownToPeople(shownToPeople);
        apply(group, attributes);
        group.setPosition(attributes.position() == null ? groups.findMaxPosition(ctx.id()) + 1 : attributes.position());
        if (catalogDefinition != null) {
            group.setCatalogSlug(slug);
            group.setCatalogBase(catalogDefinition);
        }
        groups.save(group);
        audit.record(ConfigAuditEntry.created(
                ConfigAuditEntityType.PRACTICE_GROUP, group.getId(), ctx.id(), PracticeGroupSnapshot.of(group)));
        return group;
    }

    /** Installs and adopts a catalog group alike: it sets no feedback mode, so it follows the workspace default. */
    @Transactional
    public PracticeGroup createGroupFromCatalog(
            WorkspaceContext ctx, String slug, GroupDefinition definition, int position) {
        return create(
                ctx,
                slug,
                new GroupAttributes(
                        definition.name(), definition.description(), position, definition.icon(), definition.color()),
                true,
                definition);
    }

    @Transactional
    public PracticeGroup updateGroup(
            WorkspaceContext ctx, String slug, GroupAttributes attributes, @Nullable Boolean shownToPeople) {
        lock(ctx);
        PracticeGroup group = getGroup(ctx, slug);
        var before = PracticeGroupSnapshot.of(group);
        apply(group, attributes);
        if (shownToPeople != null) group.setShownToPeople(shownToPeople);
        groups.save(group);
        record(ctx, group, before);
        return group;
    }

    @Transactional
    public PracticeGroup setFeedbackMode(
            WorkspaceContext ctx, String slug, @Nullable FeedbackMode mode, @Nullable Boolean workCopyEnabled) {
        FeedbackModeChoice.requireOffered(mode);
        lock(ctx);
        PracticeGroup group = getGroup(ctx, slug);
        var before = PracticeGroupSnapshot.of(group);
        group.setFeedbackMode(mode);
        // An override that sets no mode has no switch of its own, so a reset also turns its switch back on.
        if (mode == null) group.setWorkCopyEnabled(true);
        else if (workCopyEnabled != null) group.setWorkCopyEnabled(workCopyEnabled);
        groups.save(group);
        record(ctx, group, before);
        return group;
    }

    @Transactional
    public void reorder(WorkspaceContext ctx, List<String> slugs) {
        lock(ctx);
        List<PracticeGroup> all = listGroups(ctx, null);
        if (slugs.size() != new HashSet<>(slugs).size()
                || !new HashSet<>(slugs)
                        .equals(new HashSet<>(
                                all.stream().map(PracticeGroup::getSlug).toList()))) {
            throw new InvalidInputException("List every practice group once in the order.");
        }
        for (int i = 0; i < slugs.size(); i++) {
            PracticeGroup group = getGroup(ctx, slugs.get(i));
            group.setPosition(i);
            groups.save(group);
        }
    }

    @Transactional
    public Practice bindPractice(WorkspaceContext ctx, String practiceSlug, @Nullable String groupSlug) {
        lock(ctx);
        Practice practice = practices
                .findByWorkspaceIdAndSlug(ctx.id(), practiceSlug)
                .orElseThrow(() -> new EntityNotFoundException("Practice", practiceSlug));
        var before = PracticeDefinitionSnapshot.of(practice, mapper);
        var current = practice.getGroup() == null ? null : practice.getGroup().getSlug();
        if (!Objects.equals(current, groupSlug)) PracticeEditing.requireEditedInHephaestus(practice);
        if (changeBinding(ctx, practice, groupSlug)) {
            practices.save(practice);
            audit.record(ConfigAuditEntry.updated(
                    ConfigAuditEntityType.PRACTICE_DEFINITION,
                    practice.getId(),
                    ctx.id(),
                    before,
                    PracticeDefinitionSnapshot.of(practice, mapper)));
        }
        return practice;
    }

    @Transactional
    public void restoreCatalogBinding(WorkspaceContext ctx, Practice practice, @Nullable String groupSlug) {
        lock(ctx);
        if (changeBinding(ctx, practice, groupSlug)) practices.save(practice);
    }

    /**
     * Moves the practice as part of the caller's change. The caller holds the workspace lock and owns the audit
     * entry, so this runs only in the caller's transaction.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void bindWithinCallerTransaction(WorkspaceContext ctx, Practice practice, @Nullable String groupSlug) {
        changeBinding(ctx, practice, groupSlug);
    }

    private boolean changeBinding(WorkspaceContext ctx, Practice practice, @Nullable String groupSlug) {
        PracticeGroup group = groupSlug == null ? null : getGroup(ctx, groupSlug);
        if (Objects.equals(
                practice.getGroup() == null ? null : practice.getGroup().getId(), group == null ? null : group.getId()))
            return false;
        int destinationPosition = practices.findMaxPosition(ctx.id(), group == null ? null : group.getId()) + 1;
        practice.setGroup(group);
        practice.setPosition(destinationPosition);
        return true;
    }

    @Transactional
    public void deleteGroup(WorkspaceContext ctx, String slug) {
        lock(ctx);
        PracticeGroup group = getGroup(ctx, slug);
        var members = practices.findByWorkspaceIdAndGroupIdOrderByPositionAsc(ctx.id(), group.getId());
        // Deleting the group would move its practices to Unassigned, and a folder owns its practice's group.
        if (members.stream().anyMatch(practice -> practice.getEditedIn() == PracticeEditedIn.REPOSITORY))
            throw new PracticeEditedInRepositoryException(
                    "A practice in this group is edited in the practice repository. Move it to another group in its"
                            + " folder, or choose Edit in Hephaestus first.");
        int position = practices.findMaxPosition(ctx.id(), null) + 1;
        for (Practice practice : members) {
            practice.setGroup(null);
            practice.setPosition(position++);
            practices.save(practice);
        }
        audit.record(ConfigAuditEntry.deleted(
                ConfigAuditEntityType.PRACTICE_GROUP, group.getId(), ctx.id(), PracticeGroupSnapshot.of(group)));
        groups.delete(group);
    }

    private static void apply(PracticeGroup group, GroupAttributes attributes) {
        new GroupDefinition(attributes.name(), attributes.description(), attributes.icon(), attributes.color());
        group.setName(attributes.name());
        group.setDescription(attributes.description());
        group.setIcon(attributes.icon());
        group.setColor(attributes.color());
        if (attributes.position() != null) {
            if (attributes.position() < 0) throw new InvalidInputException("Use a nonnegative position.");
            group.setPosition(attributes.position());
        }
    }

    private void lock(WorkspaceContext ctx) {
        if (workspaces.findByIdForUpdate(ctx.id()).isEmpty())
            throw new EntityNotFoundException("Workspace", ctx.slug());
    }

    private void record(WorkspaceContext ctx, PracticeGroup group, PracticeGroupSnapshot before) {
        audit.record(ConfigAuditEntry.updated(
                ConfigAuditEntityType.PRACTICE_GROUP,
                group.getId(),
                ctx.id(),
                before,
                PracticeGroupSnapshot.of(group)));
    }
}
