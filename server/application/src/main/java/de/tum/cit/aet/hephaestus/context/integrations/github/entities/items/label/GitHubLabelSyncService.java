package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.label;

import static de.tum.cit.aet.hephaestus.platform.telemetry.logging.LoggingUtils.sanitizeForLog;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWrites.SourceGrant;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ListRead.Incomplete;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ListRead.Whole;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Page;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.GitHubExceptionClassifier;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.listing.GitHubReads;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHLabel;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.label.dto.GitHubLabelDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import java.util.HashSet;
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
    private final GitHubReads reads;
    private final GitHubLabelProcessor labelProcessor;
    private final SourceWrites sourceWrites;
    private final LabelRepository labelRepository;
    private final GitHubExceptionClassifier failures;

    public SyncResult syncLabelsForRepository(Long scopeId, Long repositoryId) {
        var repository = repositoryRepository.findById(repositoryId).orElse(null);
        if (repository == null) return SyncResult.completed(0);
        var grant = reads.begin(scopeId);
        var listed = reads.repositoryList(
                grant, repository, "GetRepositoryLabels", "labels", new Page(100, false), GHLabel.class);
        return switch (listed) {
            case Whole<GHLabel> labels -> storeLabels(GitHubReads.writeGrant(grant), labels, repositoryId);
            case Incomplete<GHLabel> incomplete -> SyncResult.ofIncompleteListing(incomplete.stop());
        };
    }

    private SyncResult storeLabels(SourceGrant grant, Whole<GHLabel> labels, Long repositoryId) {
        try {
            return writeLabels(grant, labels, repositoryId);
        } catch (DataAccessException | TransactionException failure) {
            failures.recordFailure(failure);
            log.warn("Failed to store labels: repoId={}", repositoryId, failure);
            return SyncResult.abortedError(0);
        }
    }

    /** Each label commits separately. Only a list that was stored whole can remove stale labels. */
    private SyncResult writeLabels(SourceGrant grant, Whole<GHLabel> labels, Long repositoryId) {
        var repository = repositoryRepository.findById(repositoryId).orElse(null);
        if (repository == null) return SyncResult.completed(0);
        var context = ProcessingContext.forSync(grant.workspaceId(), repository, IdentityProviderType.GITHUB);
        var syncedNames = new HashSet<String>();
        int synced = 0;
        for (var node : labels.items()) {
            var dto = GitHubLabelDTO.fromLabel(node);
            var label = sourceWrites.writeWithRetry(grant, () -> labelProcessor.process(dto, repository, context));
            if (label != null) {
                synced++;
                syncedNames.add(label.getName());
            }
        }
        boolean complete = synced == labels.items().size();
        int removed = complete ? removeStaleLabels(grant, repositoryId, syncedNames) : 0;
        log.info(
                "Synced labels: repoId={}, count={}, removed={}, complete={}", repositoryId, synced, removed, complete);
        return complete ? SyncResult.completed(synced) : SyncResult.completedWithWarnings(synced);
    }

    /** Delete through the processor so that it clears both sides of each issue association. */
    private int removeStaleLabels(SourceGrant grant, Long repositoryId, Set<String> syncedNames) {
        int removedCount = 0;
        for (var label : labelRepository.findAllByRepository_Id(repositoryId)) {
            if (syncedNames.contains(label.getName())) continue;
            sourceWrites.writeWithRetry(grant, () -> {
                labelProcessor.delete(label.getId());
                return null;
            });
            removedCount++;
            log.debug("Removed stale label: labelName={}, repoId={}", sanitizeForLog(label.getName()), repositoryId);
        }
        return removedCount;
    }
}
