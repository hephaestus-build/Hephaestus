package de.tum.cit.aet.hephaestus.work.scm.github.label;

import static de.tum.cit.aet.hephaestus.platform.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.DocumentName;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.Label;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.LabelRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.work.scm.github.common.listing.GitHubRepositoryPages;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHLabel;
import de.tum.cit.aet.hephaestus.work.scm.github.label.dto.GitHubLabelDTO;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.TransactionException;

@Service
@RequiredArgsConstructor
@Slf4j
public class GitHubLabelSyncService {
    private final RepositoryRepository repositoryRepository;
    private final GitHubRepositoryPages pages;
    private final GitHubLabelProcessor labelProcessor;
    private final SourceWrites sourceWrites;
    private final LabelRepository labelRepository;
    private final GitHubExceptionClassifier failures;

    public int syncLabelsForRepository(Long scopeId, Long repositoryId) {
        Repository repository = repositoryRepository.findById(repositoryId).orElse(null);
        if (repository == null) return 0;
        var listing = pages.list(scopeId, repository, DocumentName.GetRepositoryLabels, "labels", GHLabel.class)
                .orElse(null);
        if (listing == null) return 0;
        var labels = listing.nodes().stream()
                .map(label -> Objects.requireNonNull(GitHubLabelDTO.fromLabel(label)))
                .toList();
        try {
            return writeLabels(listing.grant(), repositoryId, labels, listing.complete());
        } catch (DataAccessException | TransactionException failure) {
            failures.recordFailure(failure);
            log.warn("Failed to store labels: repoId={}", repositoryId, failure);
            return 0;
        }
    }

    /** Each label commits separately. Only a complete listing can remove stale labels. */
    private int writeLabels(SourceGrant grant, Long repositoryId, List<GitHubLabelDTO> fetched, boolean complete) {
        Repository repository = repositoryRepository.findById(repositoryId).orElse(null);
        if (repository == null) {
            return 0;
        }
        ProcessingContext context =
                ProcessingContext.forSync(grant.workspaceId(), repository, IdentityProviderType.GITHUB);
        Set<String> syncedNames = new HashSet<>();
        int synced = 0;
        for (GitHubLabelDTO dto : fetched) {
            Label label = sourceWrites.writeWithRetry(grant, () -> labelProcessor.process(dto, repository, context));
            if (label != null) {
                synced++;
                syncedNames.add(label.getName());
            }
        }
        complete = complete && synced == fetched.size();
        int removed = complete ? removeStaleLabels(grant, repositoryId, syncedNames, context) : 0;
        log.info(
                "Synced labels: repoId={}, count={}, removed={}, complete={}", repositoryId, synced, removed, complete);
        return synced;
    }

    /** Delete through the processor so that it clears both sides of each issue association. */
    private int removeStaleLabels(
            SourceGrant grant, Long repositoryId, Set<String> syncedNames, ProcessingContext context) {
        List<Label> existingLabels = labelRepository.findAllByRepository_Id(repositoryId);
        int removedCount = 0;

        for (Label existingLabel : existingLabels) {
            if (!syncedNames.contains(existingLabel.getName())) {
                sourceWrites.writeWithRetry(grant, () -> {
                    labelProcessor.delete(existingLabel.getId(), context);
                    return null;
                });
                removedCount++;
                log.debug(
                        "Removed stale label: labelName={}, repoId={}",
                        sanitizeForLog(existingLabel.getName()),
                        repositoryId);
            }
        }

        return removedCount;
    }
}
