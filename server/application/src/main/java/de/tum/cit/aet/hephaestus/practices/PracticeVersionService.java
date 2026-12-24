package de.tum.cit.aet.hephaestus.practices;

import de.tum.cit.aet.hephaestus.accounts.auth.dto.AccountRefDTO;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.practices.curated.PracticeIdentities;
import de.tum.cit.aet.hephaestus.practices.dto.PracticeVersionDTO;
import de.tum.cit.aet.hephaestus.practices.model.Practice;
import de.tum.cit.aet.hephaestus.practices.model.PracticeState;
import de.tum.cit.aet.hephaestus.practices.model.PracticeVersion;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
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
    private final PracticeDrafts drafts;
    private final PracticeIdentities identities;
    private final PracticeReviewDigest digests;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    public PracticeDefinition definitionOf(PracticeVersion version) {
        return mapper.treeToValue(version.getDefinition(), PracticeDefinition.class);
    }

    @Transactional
    public PracticeVersion append(Practice practice, PracticeDefinition definition, @Nullable Long createdByAccountId) {
        return appendVersion(practice, definition, createdByAccountId, false);
    }

    /** The definition that an edit of the practice's current version saves, with the pins that it keeps. */
    public PracticeDefinition asEdit(Practice practice, PracticeDefinition definition) {
        return pins.forEdit(definitionOf(practice.getCurrentVersion()), definition);
    }

    /**
     * For each version, the versions of its practice that ask the same question, proposed ones and itself included. A
     * proposed version can be stored with another accepted pin than the version that is put in use, and it asked the same.
     * A version that the workspace lacks is absent.
     */
    @Transactional(readOnly = true)
    public Map<Long, Set<Long>> sameQuestion(long workspaceId, Set<Long> versionIds) {
        if (versionIds.isEmpty()) return Map.of();
        var asked = versions.findQuestions(workspaceId, versionIds);
        var forms = asked.stream()
                .collect(Collectors.toMap(
                        PracticeVersionRepository.Question::versionId,
                        version -> pins.acceptedForms(
                                mapper.treeToValue(version.definition(), PracticeDefinition.class))));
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
                    .filter(other -> other.versionId() == version.versionId() || same.contains(other.reviewDigest()))
                    .map(PracticeVersionRepository.ReviewDigestRow::versionId)
                    .collect(Collectors.toSet());
        }));
    }

    /**
     * As {@link #append(Practice, PracticeDefinition, Long)}, for a definition that the catalog holds: a reset and an
     * accepted release. Sources that differ from the current version keep the catalog's pin.
     */
    @Transactional
    public PracticeVersion appendFromCatalog(
            Practice practice, PracticeDefinition definition, @Nullable Long createdByAccountId) {
        return appendVersion(practice, definition, createdByAccountId, true);
    }

    private PracticeVersion appendVersion(
            Practice practice, PracticeDefinition requested, @Nullable Long createdByAccountId, boolean fromCatalog) {
        Practice locked = practices
                .findByIdForUpdate(practice.getId())
                .orElseThrow(() -> new EntityNotFoundException("Practice", practice.getSlug()));
        var definition = fromCatalog
                ? pins.forCatalog(definitionOf(locked.getCurrentVersion()), requested)
                : asEdit(locked, requested);
        pins.validateKeepingPin(locked.getKind(), definition);
        int number = versions.findFirstByPracticeIdOrderByNumberDesc(locked.getId())
                .map(version -> version.getNumber() + 1)
                .orElse(1);
        JsonNode tree = mapper.valueToTree(definition);
        String key = identityKeyOf(locked);
        PracticeVersion version = versions.saveAndFlush(new PracticeVersion(
                locked,
                number,
                tree,
                createdByAccountId,
                false,
                key,
                identities.comparabilityClass(key, digests.of(tree))));
        locked.setCurrentVersion(version);
        practice.setCurrentVersion(version);
        practices.save(locked);
        return version;
    }

    /**
     * A version of the practice with this definition to try, beside its current one (ADR 0118 decision 7): the current
     * version or a proposed one when either has the same definition, whatever accepted pin it was stored with, which
     * brings a dismissed one back; otherwise a new proposed version that never becomes current.
     */
    @Transactional
    public PracticeVersion tryOut(Practice practice, PracticeDefinition requested, @Nullable Long createdByAccountId) {
        Practice locked = practices
                .findByIdForUpdate(practice.getId())
                .orElseThrow(() -> new EntityNotFoundException("Practice", practice.getSlug()));
        var definition = asEdit(locked, requested);
        JsonNode tree = mapper.valueToTree(definition);
        // A definition that equals the current version is that version, whatever contract it pins.
        if (locked.getCurrentVersion().getDefinition().equals(tree)) return locked.getCurrentVersion();
        pins.validateKeepingPin(locked.getKind(), definition);
        var known = versions
                .findByWorkspaceIdAndPracticeIdAndProposedTrueOrderByNumberAsc(
                        locked.getWorkspace().getId(), locked.getId())
                .stream()
                .filter(version -> pins.same(definitionOf(version), definition))
                .findFirst();
        if (known.isPresent()) {
            var proposal = known.orElseThrow();
            versions.bringBackProposal(proposal.getWorkspaceId(), Objects.requireNonNull(proposal.getId()));
            return proposal;
        }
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
                identities.comparabilityClass(key, digests.of(tree))));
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
        if (request.catalogSlug() == null) pins.validate(kind, definition);
        else pins.validateKeepingPin(kind, definition);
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
                        identity_key, comparability_class)
                    VALUES (:id, :workspace, :practice, 1, CAST(:definition AS jsonb), :creator,
                        :identity, :class)
                    """)
                .setParameter("id", versionId)
                .setParameter("workspace", workspace)
                .setParameter("practice", practiceId)
                .setParameter("definition", mapper.writeValueAsString(definition))
                .setParameter("creator", createdByAccountId)
                .setParameter("identity", key)
                .setParameter("class", identities.comparabilityClass(key, digests.of(definition)))
                .executeUpdate();
        // Read with drafts visible, so a new draft is found too, with its version and group loaded.
        return drafts.withDrafts(() -> practices.findByWorkspaceIdAndSlug(workspace, slug))
                .orElseThrow();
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
            @Nullable String catalogSlug) {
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
            @Nullable AccountRefDTO createdBy) {
        PracticeDefinition definition;
        try {
            definition = definitionOf(version);
        } catch (JacksonException | IllegalArgumentException exception) {
            definition = null;
        }
        List<PracticeDefinitionField> changed = previous == null
                ? List.of()
                : Arrays.stream(PracticeDefinitionField.values())
                        .filter(field -> !Objects.equals(
                                previous.definition().get(key(field)),
                                version.getDefinition().get(key(field))))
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
                previous != null && !previous.reviewDigest().equals(version.getReviewDigest()),
                version.getSourceCommit());
    }

    public static String key(PracticeDefinitionField field) {
        return switch (field) {
            case NAME -> "name";
            case REVIEW_ON -> "reviewOn";
            case APPLIES_WHEN -> "appliesWhen";
            case ABOUT -> "about";
            case READS -> "reads";
            case REVIEWED_BY -> "reviewedBy";
            case CRITERIA -> "criteria";
            case SCRIPT -> "script";
            case SCAN -> "scan";
            case LINE_NOTES -> "lineNotes";
            case GUIDANCE -> "guidance";
            case QUESTIONS -> "questions";
        };
    }
}
