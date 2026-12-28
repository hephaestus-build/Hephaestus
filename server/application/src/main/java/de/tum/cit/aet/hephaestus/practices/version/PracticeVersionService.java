package de.tum.cit.aet.hephaestus.practices.version;

import de.tum.cit.aet.hephaestus.accounts.auth.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.practices.contract.PinnedWorkflow;
import de.tum.cit.aet.hephaestus.practices.practice.Practice;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeRepository;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeState;
import de.tum.cit.aet.hephaestus.practices.version.dto.PracticeFieldChangeDTO;
import de.tum.cit.aet.hephaestus.practices.version.dto.PracticePackageChangesDTO;
import de.tum.cit.aet.hephaestus.practices.version.dto.PracticeVersionDTO;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
@RequiredArgsConstructor
public class PracticeVersionService {
    private final PracticeRepository practices;
    private final PracticeVersionRepository versions;
    private final JsonMapper mapper;
    private final SourceContractPins pins;
    private final PracticeIdentities identities;
    private final PracticeReviewDigest digests;
    private final StoredWorkflows workflows;
    private final PracticeFiles files;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    public PracticeDefinition definitionOf(PracticeVersion version) {
        return mapper.treeToValue(version.getDefinition(), PracticeDefinition.class);
    }

    @Transactional
    public PracticeVersion append(Practice practice, PracticeDefinition definition, @Nullable Long createdByAccountId) {
        return appendVersion(practice, definition, createdByAccountId, PracticeVersion::getWorkflow);
    }

    /** As {@link #append}, and this package checks the new version; null for none. An edit after it keeps the package. */
    @Transactional
    public PracticeVersion appendWithWorkflow(
            Practice practice,
            PracticeDefinition definition,
            @Nullable WorkflowPin workflow,
            @Nullable Long createdByAccountId) {
        return appendVersion(practice, definition, createdByAccountId, current -> workflow);
    }

    /** The definition that an edit of the practice's current version saves, with the pins that it keeps. */
    public PracticeDefinition asEdit(Practice practice, PracticeDefinition definition) {
        return pins.forEdit(definitionOf(practice.getCurrentVersion()), definition);
    }

    /**
     * For each version, the versions of its practice that ask the same question, proposed ones and itself included. A
     * proposed version can be stored with another accepted pin than the version that is put in use, and it asked the same.
     * A version that the workspace lacks is absent. The digest and the package decide, not the
     * meaning key: a trial is about the check. A version that this release cannot read asks the same question only as
     * itself.
     */
    @Transactional(readOnly = true)
    public Map<Long, Set<Long>> sameQuestion(long workspaceId, Set<Long> versionIds) {
        if (versionIds.isEmpty()) return Map.of();
        var asked = versions.findQuestions(workspaceId, versionIds);
        var forms = asked.stream().collect(Collectors.toMap(PracticeVersionRepository.Question::versionId, version -> {
            var definition = PracticeDefinition.readable(mapper, version.definition());
            return definition == null ? List.<PracticeDefinition>of() : pins.acceptedForms(definition);
        }));
        var digestOf =
                digests.ofEach(forms.values().stream().flatMap(List::stream).collect(Collectors.toSet()));
        var all = versions.findReviewDigests(
                workspaceId,
                asked.stream()
                        .map(PracticeVersionRepository.Question::practiceId)
                        .collect(Collectors.toSet()));
        return asked.stream().collect(Collectors.toMap(PracticeVersionRepository.Question::versionId, version -> {
            var same = Objects.requireNonNull(forms.get(version.versionId())).stream()
                    .map(digestOf::get)
                    .collect(Collectors.toSet());
            return all.stream()
                    .filter(other -> other.practiceId() == version.practiceId())
                    .filter(other -> other.versionId() == version.versionId()
                            || (same.contains(other.reviewDigest())
                                    && Objects.equals(other.workflowVersionId(), version.workflowVersionId())
                                    && Objects.equals(other.workflowPracticeKey(), version.workflowPracticeKey())))
                    .map(PracticeVersionRepository.ReviewDigestRow::versionId)
                    .collect(Collectors.toSet());
        }));
    }

    /** Prepare the accepted check before the workspace records its expectation and puts the version in use. */
    @Transactional
    public PracticeVersion prepareCatalog(
            Practice practice,
            PracticeDefinition definition,
            @Nullable WorkflowPin pin,
            boolean exact,
            @Nullable Long account) {
        var current = practice.getCurrentVersion();
        if (holds(current, definition, pin)) return current;
        pins.validateKeepingPin(practice.getKind(), definition);
        workflows.requireFit(current.getWorkspaceId(), practice.getKind(), definition, pin);
        if (!exact) requireSavable(practice, definition, pin);
        return newVersion(practice, definition, account, pin, true);
    }

    private PracticeVersion appendVersion(
            Practice practice,
            PracticeDefinition requested,
            @Nullable Long createdByAccountId,
            Function<PracticeVersion, @Nullable WorkflowPin> workflowOf) {
        Practice locked = practices
                .findWithDraftsByIdForUpdate(practice.getId())
                .orElseThrow(() -> new EntityNotFoundException("Practice", practice.getSlug()));
        var definition = asEdit(locked, requested);
        pins.validateKeepingPin(locked.getKind(), definition);
        var workflow = workflowOf.apply(locked.getCurrentVersion());
        workflows.requireFit(locked.getCurrentVersion().getWorkspaceId(), locked.getKind(), definition, workflow);
        requireSavable(locked, definition, workflow);
        var version = newVersion(locked, definition, createdByAccountId, workflow, false);
        locked.setCurrentVersion(version);
        practice.setCurrentVersion(version);
        practices.save(locked);
        return version;
    }

    private PracticeVersion newVersion(
            Practice locked,
            PracticeDefinition definition,
            @Nullable Long createdByAccountId,
            @Nullable WorkflowPin workflow,
            boolean proposed) {
        long workspaceId = locked.getCurrentVersion().getWorkspaceId();
        int number = versions.findFirstByPracticeIdOrderByNumberDesc(locked.getId())
                .map(version -> version.getNumber() + 1)
                .orElse(1);
        JsonNode tree = mapper.valueToTree(definition);
        String key = identityKeyOf(locked);
        return versions.saveAndFlush(new PracticeVersion(
                locked,
                number,
                tree,
                createdByAccountId,
                proposed,
                key,
                classOf(workspaceId, locked, key, definition, digests.of(tree), workflow),
                workflow));
    }

    /**
     * A version of the practice with this definition, saved beside its current one (ADR 0118 decision 7): the current
     * version or a proposed one that was never in use, when either has the same definition and package, whatever accepted
     * pin it was stored with, which brings a dismissed one back; otherwise a new proposed version. It keeps the package of the current version.
     */
    @Transactional
    public PracticeVersion propose(Practice practice, PracticeDefinition requested, @Nullable Long createdByAccountId) {
        return propose(practice, requested, PracticeVersion::getWorkflow, createdByAccountId);
    }

    /** As the other method, and this package checks the version; null for none. */
    @Transactional
    public PracticeVersion proposeWithWorkflow(
            Practice practice,
            PracticeDefinition requested,
            @Nullable WorkflowPin workflow,
            @Nullable Long createdByAccountId) {
        return propose(practice, requested, current -> workflow, createdByAccountId);
    }

    private PracticeVersion propose(
            Practice practice,
            PracticeDefinition requested,
            Function<PracticeVersion, @Nullable WorkflowPin> workflowOf,
            @Nullable Long createdByAccountId) {
        Practice locked = practices
                .findWithDraftsByIdForUpdate(practice.getId())
                .orElseThrow(() -> new EntityNotFoundException("Practice", practice.getSlug()));
        var definition = asEdit(locked, requested);
        JsonNode tree = mapper.valueToTree(definition);
        var workflow = workflowOf.apply(locked.getCurrentVersion());
        // A definition that equals the current version is that version, whatever contract it pins.
        if (locked.getCurrentVersion().getDefinition().equals(tree)
                && Objects.equals(locked.getCurrentVersion().getWorkflow(), workflow))
            return locked.getCurrentVersion();
        pins.validateKeepingPin(locked.getKind(), definition);
        workflows.requireFit(locked.getCurrentVersion().getWorkspaceId(), locked.getKind(), definition, workflow);
        long workspaceId = locked.getCurrentVersion().getWorkspaceId();
        var used = Set.copyOf(versions.findUses(workspaceId, locked.getId()));
        var known =
                versions
                        .findByWorkspaceIdAndPracticeIdAndProposedTrueOrderByNumberAsc(workspaceId, locked.getId())
                        .stream()
                        .filter(version -> !used.contains(Objects.requireNonNull(version.getId())))
                        .filter(version -> holds(version, definition, workflow))
                        .findFirst();
        if (known.isPresent()) {
            var proposal = known.orElseThrow();
            versions.bringBackProposal(proposal.getWorkspaceId(), Objects.requireNonNull(proposal.getId()));
            return proposal;
        }
        requireSavable(locked, definition, workflow);
        int number = versions.findFirstByPracticeIdOrderByNumberDesc(locked.getId())
                .map(version -> version.getNumber() + 1)
                .orElse(1);
        String key = identityKeyOf(locked);
        return versions.saveAndFlush(new PracticeVersion(
                locked,
                number,
                tree,
                createdByAccountId,
                true,
                key,
                classOf(workspaceId, locked, key, definition, digests.of(tree), workflow),
                workflow));
    }

    /**
     * The comparability class of a new version. A package judges too, and the review digest does not hold it: a version
     * with the check of the current version, or else of the version in use last, takes the class of that one. The catalog
     * declares that each package that it ships judges as the script that it was made from.
     */
    private String classOf(
            long workspaceId,
            @Nullable Practice practice,
            String key,
            PracticeDefinition definition,
            String reviewDigest,
            @Nullable WorkflowPin workflow) {
        if (workflow == null) return identities.comparabilityClass(key, reviewDigest);
        if (practice != null) {
            var same = versions.findClassesOfCheck(
                    workspaceId,
                    Objects.requireNonNull(practice.getId()),
                    Objects.requireNonNull(practice.getCurrentVersion().getId()),
                    reviewDigest,
                    workflow.workflowVersionId(),
                    workflow.practiceKey());
            if (!same.isEmpty()) return same.getFirst();
        }
        var filesDigest =
                WorkflowFiles.digest(new TreeMap<>(workflows.files(workspaceId, workflow.workflowVersionId())));
        // An unchanged practice keeps its accepted pin when a release raises the pin that the catalog ships.
        return identities.comparabilityClass(
                key, digests.of(pins.comparable(definition)), workflow.practiceKey(), filesDigest);
    }

    /** A version from before the limit can be used and saved again, so only a new change is refused. */
    private void requireSavable(Practice practice, PracticeDefinition definition, @Nullable WorkflowPin workflow) {
        long workspaceId = practice.getCurrentVersion().getWorkspaceId();
        var refusal = files.refusal(
                new CatalogPracticeDocument(practice.getKind(), null, definition),
                workflow == null ? Map.of() : workflows.files(workspaceId, workflow.workflowVersionId()));
        if (refusal == null) return;
        long practiceId = Objects.requireNonNull(practice.getId());
        boolean isHeld = Stream.concat(
                        versions
                                .findByWorkspaceIdAndPracticeIdAndProposedTrueOrderByNumberAsc(workspaceId, practiceId)
                                .stream(),
                        versions
                                .findByWorkspaceIdAndPracticeIdAndProposedFalseOrderByNumberAsc(workspaceId, practiceId)
                                .stream())
                .anyMatch(version -> holds(version, definition, workflow));
        if (!isHeld) throw refusal;
    }

    /**
     * Whether the version has this definition, whatever accepted pin it was stored with, and this package. A version
     * whose stored definition this release cannot read holds none that somebody can save.
     */
    public boolean holds(PracticeVersion version, PracticeDefinition definition, @Nullable WorkflowPin workflow) {
        if (!Objects.equals(version.getWorkflow(), workflow)) return false;
        var held = PracticeDefinition.readable(mapper, version.getDefinition());
        return held != null && pins.same(held, definition);
    }

    /**
     * Whether this release can check work with the stored version. It could when somebody saved it, but a later release can
     * read another format, accept other source contracts or offer other sources.
     */
    public boolean canRun(ItemKind kind, PracticeVersion version) {
        if (!canReview(kind, version)) return false;
        try {
            workflows.requireFit(version.getWorkspaceId(), kind, definitionOf(version), version.getWorkflow());
            return true;
        } catch (IllegalArgumentException refused) {
            return false;
        }
    }

    public boolean needsWorkflowRewrite(PracticeVersion version) {
        var id = version.getId();
        return id != null && version.getWorkflow() != null && workflows.needsRewrite(version.getWorkspaceId(), id);
    }

    /** As {@link #canRun}, without checking the fit of a new workflow. */
    public boolean canReview(ItemKind kind, PracticeVersion version) {
        try {
            pins.validateKeepingPin(kind, definitionOf(version));
            return !needsWorkflowRewrite(version);
        } catch (JacksonException | IllegalArgumentException refused) {
            return false;
        }
    }

    /** What changes in the check from one version to another, apart from accepted pins of the same sources. */
    public PracticeChange change(PracticeVersion before, PracticeVersion after) {
        return PracticeChange.between(content(before), content(after));
    }

    private PracticeChange.Content content(PracticeVersion version) {
        return new PracticeChange.Content(pins.comparable(definitionOf(version)), version.getWorkflow());
    }

    /**
     * A practice keeps the key of its current version, so a later catalog edit cannot move it to another identity. The
     * upgrade gave every stored version a key, with every role stopped, and every write path sets one.
     */
    private static String identityKeyOf(Practice practice) {
        return Objects.requireNonNull(
                practice.getCurrentVersion().getIdentityKey(),
                "A practice version has its identity from the upgrade on.");
    }

    @Transactional
    public Practice create(NewPractice request) {
        var workspace = request.workspaceId();
        var slug = request.slug();
        var kind = request.kind();
        var groupId = request.groupId();
        var position = request.position();
        var createdByAccountId = request.createdByAccountId();
        // A catalog practice is a definition that the catalog already holds, so it keeps its pin while its sources
        // match. A draft saves at the current contract.
        var definition =
                request.state() == PracticeState.DRAFT ? pins.forNew(request.definition()) : request.definition();
        var workflow = request.workflow();
        workflows.requireFit(workspace, kind, definition, workflow);
        if (request.catalogSlug() == null) {
            pins.validate(kind, definition);
            files.requireSavable(
                    new CatalogPracticeDocument(kind, null, definition),
                    workflow == null ? Map.of() : workflows.files(workspace, workflow.workflowVersionId()));
        } else pins.validateKeepingPin(kind, definition);
        // The deferred current-version link permits reserving both identities before inserting
        // the practice and its first version.
        Long practiceId = (Long) Objects.requireNonNull(entityManager)
                .createNativeQuery("SELECT nextval(pg_get_serial_sequence('practice', 'id'))", Long.class)
                .getSingleResult();
        Long versionId = (Long) Objects.requireNonNull(entityManager)
                .createNativeQuery("SELECT nextval(pg_get_serial_sequence('practice_version'," + " 'id'))", Long.class)
                .getSingleResult();
        String key = identities.keyOf(request.catalogSlug(), kind.value(), workspace, practiceId);
        Objects.requireNonNull(entityManager)
                .createNativeQuery("""
                    INSERT INTO practice(id, workspace_id, slug, kind, group_id, position, current_version_id, state)
                    VALUES (:id, :workspace, :slug, :kind, :group, :position, :version, :state)
                    """)
                .setParameter("id", practiceId)
                .setParameter("workspace", workspace)
                .setParameter("slug", slug)
                .setParameter("kind", kind.value())
                .setParameter("group", groupId)
                .setParameter("position", position)
                .setParameter("version", versionId)
                .setParameter("state", request.state().name())
                .executeUpdate();
        Objects.requireNonNull(entityManager)
                .createNativeQuery("""
                    INSERT INTO practice_version(
                        id, workspace_id, practice_id, number, definition, created_by_account_id,
                        identity_key, comparability_class, workflow_version_id, workflow_practice_key)
                    VALUES (:id, :workspace, :practice, 1, CAST(:definition AS jsonb), :creator,
                        :identity, :class, :workflow, :workflowPractice)
                    """)
                .setParameter("id", versionId)
                .setParameter("workspace", workspace)
                .setParameter("practice", practiceId)
                .setParameter("definition", mapper.writeValueAsString(definition))
                .setParameter("creator", createdByAccountId)
                .setParameter("identity", key)
                .setParameter("class", classOf(workspace, null, key, definition, digests.of(definition), workflow))
                .setParameter("workflow", workflow == null ? null : workflow.workflowVersionId())
                .setParameter("workflowPractice", workflow == null ? null : workflow.practiceKey())
                .executeUpdate();
        // A new draft is found too, with its version and group loaded.
        return practices.findWithDraftsByWorkspaceIdAndSlug(workspace, slug).orElseThrow();
    }

    /**
     * A practice to create with its first version. {@code catalogSlug} names the catalog practice it was
     * adopted from, or is null for a practice of the workspace.
     */
    public record NewPractice(
            long workspaceId,
            String slug,
            ItemKind kind,
            PracticeDefinition definition,
            @Nullable Long groupId,
            int position,
            @Nullable Long createdByAccountId,
            PracticeState state,
            @Nullable String catalogSlug,
            @Nullable WorkflowPin workflow) {
        public NewPractice(
                long workspaceId,
                String slug,
                ItemKind kind,
                PracticeDefinition definition,
                @Nullable Long groupId,
                int position,
                @Nullable Long createdByAccountId,
                PracticeState state,
                @Nullable String catalogSlug) {
            this(workspaceId, slug, kind, definition, groupId, position, createdByAccountId, state, catalogSlug, null);
        }

        public NewPractice(
                long workspaceId,
                String slug,
                ItemKind kind,
                PracticeDefinition definition,
                @Nullable Long groupId,
                int position,
                @Nullable Long createdByAccountId) {
            this(
                    workspaceId,
                    slug,
                    kind,
                    definition,
                    groupId,
                    position,
                    createdByAccountId,
                    PracticeState.ACTIVE,
                    null);
        }
    }

    public PracticeVersionDTO view(
            PracticeVersion version,
            PracticeVersionRepository.@Nullable PreviousDefinition previous,
            @Nullable AccountRefDTO createdBy,
            @Nullable PracticePackageChangesDTO packageChanges) {
        var definition = PracticeDefinition.readable(mapper, version.getDefinition());
        List<PracticeDefinitionField> changed = previous == null
                ? List.of()
                : Arrays.stream(PracticeDefinitionField.values())
                        .filter(field -> !Objects.equals(
                                previous.definition().get(field.key()),
                                version.getDefinition().get(field.key())))
                        .toList();
        return new PracticeVersionDTO(
                Objects.requireNonNull(version.getId()).toString(),
                version.getNumber(),
                version.getName(),
                definition,
                version.getReviewDigest(),
                version.getCreatedAt(),
                createdBy,
                changed,
                previous != null && previous.meaningKey() != version.getMeaningKey(),
                version.getSourceCommit(),
                packageChanges,
                null);
    }

    /**
     * The fields that differ between two versions, with both values. An accepted pin of the same sources is no
     * difference. A version whose stored definition this release cannot read is compared as it is stored.
     */
    @Transactional(readOnly = true)
    public List<PracticeFieldChangeDTO> differences(PracticeVersion before, PracticeVersion after) {
        var one = comparableTree(before);
        var other = comparableTree(after);
        var changes = Arrays.stream(PracticeDefinitionField.values())
                .filter(field -> !Objects.equals(one.get(field.key()), other.get(field.key())))
                .map(field -> new PracticeFieldChangeDTO(
                        field.name(), text(one.get(field.key())), text(other.get(field.key()))))
                .collect(Collectors.toCollection(ArrayList::new));
        if (!Objects.equals(before.getWorkflow(), after.getWorkflow())) {
            var pinned = workflows.pinned(
                    before.getWorkspaceId(),
                    Set.of(Objects.requireNonNull(before.getId()), Objects.requireNonNull(after.getId())));
            changes.add(new PracticeFieldChangeDTO(
                    PracticeFieldChangeDTO.WORKFLOW,
                    title(pinned.get(before.getId())),
                    title(pinned.get(after.getId()))));
        }
        return List.copyOf(changes);
    }

    private JsonNode comparableTree(PracticeVersion version) {
        var definition = PracticeDefinition.readable(mapper, version.getDefinition());
        return definition == null ? version.getDefinition() : mapper.valueToTree(pins.comparable(definition));
    }

    private static @Nullable String text(@Nullable JsonNode value) {
        if (value == null || value.isNull()) return null;
        return value.isString() ? value.asString() : value.toString();
    }

    private static @Nullable String title(@Nullable PinnedWorkflow pinned) {
        return pinned == null
                ? null
                : pinned.workflow().name() + ", version " + pinned.workflow().version() + ", " + pinned.practiceKey();
    }
}
