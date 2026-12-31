package de.tum.cit.aet.hephaestus.work.integrations.gitlab.label;

import de.tum.cit.aet.hephaestus.work.integrations.gitlab.label.dto.GitLabLabelDTO;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.LabelIdUtils;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.Label;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.LabelRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Processor for GitLab labels.
 * <p>
 * Converts {@link GitLabLabelDTO} to {@link Label} entities, persists them, and publishes
 * domain events. Mirrors the {@link de.tum.cit.aet.hephaestus.work.integrations.github.label.GitHubLabelProcessor}
 * pattern with GitLab-specific field mapping ({@code title} &rarr; {@code name}).
 * <p>
 * Uses deterministic negative IDs via {@link LabelIdUtils} since GitLab group-level labels
 * share the same global ID across all projects but are stored per-repository in the database.
 */
@Service
public class GitLabLabelProcessor {

    private static final Logger log = LoggerFactory.getLogger(GitLabLabelProcessor.class);

    private final LabelRepository labelRepository;
    private final GitLabProjectAdmission admission;

    public GitLabLabelProcessor(LabelRepository labelRepository, GitLabProjectAdmission admission) {
        this.labelRepository = labelRepository;
        this.admission = admission;
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public @Nullable Label process(
            @Nullable GitLabLabelDTO dto, Repository repository, GitLabProjectAdmission.ProjectRead read) {
        return admission.hold(read) ? persistLabel(dto, repository) : null;
    }

    @Transactional
    public boolean delete(@Nullable Long labelId, GitLabProjectAdmission.ProjectRead read) {
        if (!admission.hold(read)) return false;
        deleteLabel(labelId);
        return true;
    }

    /**
     * Processes a GitLab label DTO and persists it as a Label entity.
     * <p>
     * Lookup is always by (repository_id, name) — the unique constraint.
     * For new labels, a deterministic negative ID is generated from (repositoryId, title).
     *
     * @param dto        the GitLab label DTO
     * @param repository the repository this label belongs to
     * @return the persisted Label entity, or null if the DTO is invalid
     */
    @Transactional(propagation = Propagation.REQUIRES_NEW)
    @Nullable
    public Label process(@Nullable GitLabLabelDTO dto, Repository repository) {
        return persistLabel(dto, repository);
    }

    private @Nullable Label persistLabel(@Nullable GitLabLabelDTO dto, Repository repository) {
        if (dto == null || dto.title() == null || dto.title().isBlank()) {
            log.warn(
                    "Skipped label processing: reason=nullOrMissingTitle, repoId={}",
                    repository != null ? repository.getId() : null);
            return null;
        }

        Optional<Label> existingOpt = labelRepository.findByRepositoryIdAndName(repository.getId(), dto.title());
        boolean isNew = existingOpt.isEmpty();

        Label label = existingOpt.orElseGet(Label::new);

        if (isNew) {
            label.setNativeId(LabelIdUtils.generateDeterministicId(repository.getId(), dto.title()));
            label.setProviderId(repository.getProviderId());
        }
        label.setName(dto.title());
        if (dto.color() != null) {
            label.setColor(dto.color());
        } else if (isNew) {
            label.setColor(""); // Label.color is @NonNull
        }
        label.setDescription(dto.description());
        label.setRepository(repository);

        if (dto.createdAt() != null) {
            label.setCreatedAt(parseIsoTimestamp(dto.createdAt()));
        }
        if (dto.updatedAt() != null) {
            label.setUpdatedAt(parseIsoTimestamp(dto.updatedAt()));
        }
        label.setLastSyncAt(Instant.now());

        Label saved = labelRepository.save(label);

        if (isNew) {
            log.debug("Created label: labelId={}, labelName={}", saved.getId(), saved.getName());
        } else {
            log.debug("Updated label: labelId={}, labelName={}", saved.getId(), saved.getName());
        }

        return saved;
    }

    /**
     * Deletes a label by its ID, cleaning up bidirectional relationships first.
     *
     * @param labelId the label database ID
     */
    @Transactional
    public void delete(@Nullable Long labelId) {
        deleteLabel(labelId);
    }

    private void deleteLabel(@Nullable Long labelId) {
        if (labelId == null) {
            return;
        }

        labelRepository.findById(labelId).ifPresent(label -> {
            label.removeAllIssues();
            labelRepository.delete(label);
            log.info("Deleted label: labelId={}, labelName={}", labelId, label.getName());
        });
    }

    @Nullable
    private static Instant parseIsoTimestamp(@Nullable String timestamp) {
        if (timestamp == null || timestamp.isBlank()) {
            return null;
        }
        try {
            return OffsetDateTime.parse(timestamp).toInstant();
        } catch (DateTimeParseException e) {
            log.warn("Could not parse timestamp: value={}", timestamp);
            return null;
        }
    }
}
