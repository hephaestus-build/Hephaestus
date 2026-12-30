package de.tum.cit.aet.hephaestus.work.integrations.github.milestone;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.Page;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.listing.GitHubReads;
import de.tum.cit.aet.hephaestus.work.integrations.github.common.listing.GitHubReads.Listing;
import de.tum.cit.aet.hephaestus.work.integrations.github.graphql.model.GHMilestone;
import de.tum.cit.aet.hephaestus.work.integrations.github.milestone.dto.GitHubMilestoneDTO;
import de.tum.cit.aet.hephaestus.work.integrations.github.user.dto.GitHubUserDTO;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.milestone.MilestoneRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import java.util.HashSet;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class GitHubMilestoneSyncService {
    private final RepositoryRepository repositoryRepository;
    private final GitHubReads pages;
    private final GitHubMilestoneProcessor milestoneProcessor;
    private final SourceWrites sourceWrites;
    private final MilestoneRepository milestoneRepository;

    public int syncMilestonesForRepository(Long scopeId, Long repositoryId) {
        var repository = repositoryRepository.findById(repositoryId).orElse(null);
        if (repository == null) return 0;
        var listing = pages.completeRepositoryList(
                        scopeId,
                        repository,
                        "GetRepositoryMilestones",
                        "milestones",
                        new Page(100, true),
                        GHMilestone.class)
                .orElse(null);
        if (listing == null) return 0;
        return sourceWrites.writeWithRetry(listing.grant(), () -> writeMilestones(repositoryId, listing));
    }

    /** An equal version can settle only a write that preceded the read. */
    private int writeMilestones(Long repositoryId, Listing<GHMilestone> listing) {
        var repository = repositoryRepository.findById(repositoryId).orElse(null);
        if (repository == null) return 0;
        ProcessingContext context = ProcessingContext.forSync(
                        listing.grant().workspaceId(), repository, IdentityProviderType.GITHUB)
                .withObservedAt(listing.observedAt());
        var syncedNumbers = new HashSet<Integer>();
        int synced = 0;
        for (var node : listing.nodes()) {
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
        if (synced != listing.nodes().size()) return synced;

        int removed = 0;
        for (var existing : milestoneRepository.findAllByRepository_Id(repositoryId)) {
            if (syncedNumbers.contains(existing.getNumber())) continue;
            milestoneProcessor.delete(existing.getNativeId(), context);
            removed++;
        }
        if (removed > 0) {
            log.info("Removed stale milestones: removedCount={}, repoId={}", removed, repositoryId);
        }
        return synced;
    }
}
