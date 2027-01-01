package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.milestone;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ListRead.Incomplete;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ListRead.Whole;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SyncResult;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.contract.GitHubContent.Page;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.actors.dto.GitHubUserDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.common.listing.GitHubReads;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHMilestone;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.milestone.dto.GitHubMilestoneDTO;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import java.time.Instant;
import java.util.HashSet;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class GitHubMilestoneSyncService {
    private final RepositoryRepository repositoryRepository;
    private final GitHubReads reads;
    private final GitHubMilestoneProcessor milestoneProcessor;
    private final SourceWrites sourceWrites;
    private final MilestoneRepository milestoneRepository;

    public SyncResult syncMilestonesForRepository(Long scopeId, Long repositoryId) {
        var repository = repositoryRepository.findById(repositoryId).orElse(null);
        if (repository == null) return SyncResult.completed(0);
        var grant = reads.begin(scopeId);
        Instant observedAt = Instant.now();
        var listed = reads.repositoryList(
                grant, repository, "GetRepositoryMilestones", "milestones", new Page(100, true), GHMilestone.class);
        return switch (listed) {
            case Whole<GHMilestone> milestones ->
                sourceWrites.writeWithRetry(
                        GitHubReads.writeGrant(grant),
                        () -> writeMilestones(scopeId, repositoryId, milestones, observedAt));
            case Incomplete<GHMilestone> incomplete -> SyncResult.ofIncompleteListing(incomplete.stop());
        };
    }

    /** An equal version can settle only a write that preceded the read. */
    private SyncResult writeMilestones(
            long scopeId, Long repositoryId, Whole<GHMilestone> milestones, Instant observedAt) {
        var repository = repositoryRepository.findById(repositoryId).orElse(null);
        if (repository == null) return SyncResult.completed(0);
        ProcessingContext context = ProcessingContext.forSync(scopeId, repository, IdentityProviderType.GITHUB)
                .withObservedAt(observedAt);
        var syncedNumbers = new HashSet<Integer>();
        int synced = 0;
        for (var node : milestones.items()) {
            var milestone = milestoneProcessor.process(
                    GitHubMilestoneDTO.fromMilestone(node),
                    repository,
                    GitHubUserDTO.fromActor(node.getCreator()),
                    context);
            if (milestone != null) {
                syncedNumbers.add(milestone.getNumber());
                synced++;
            }
        }
        if (synced != milestones.items().size()) return SyncResult.completedWithWarnings(synced);

        int removed = 0;
        for (var existing : milestoneRepository.findAllByRepository_Id(repositoryId)) {
            if (syncedNumbers.contains(existing.getNumber())) continue;
            milestoneProcessor.delete(repositoryId, existing.getNumber());
            removed++;
        }
        if (removed > 0) {
            log.info("Removed stale milestones: removedCount={}, repoId={}", removed, repositoryId);
        }
        return SyncResult.completed(synced);
    }
}
