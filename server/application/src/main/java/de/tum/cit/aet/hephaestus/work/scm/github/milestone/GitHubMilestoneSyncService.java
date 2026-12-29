package de.tum.cit.aet.hephaestus.work.scm.github.milestone;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.connections.contract.github.GitHubContent.DocumentName;
import de.tum.cit.aet.hephaestus.work.scm.common.SourceWrites;
import de.tum.cit.aet.hephaestus.work.scm.domain.common.ProcessingContext;
import de.tum.cit.aet.hephaestus.work.scm.domain.milestone.Milestone;
import de.tum.cit.aet.hephaestus.work.scm.domain.milestone.MilestoneRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.work.scm.github.common.listing.GitHubRepositoryPages;
import de.tum.cit.aet.hephaestus.work.scm.github.graphql.model.GHMilestone;
import de.tum.cit.aet.hephaestus.work.scm.github.milestone.dto.GitHubMilestoneDTO;
import de.tum.cit.aet.hephaestus.work.scm.github.user.dto.GitHubUserDTO;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;

@Service
@RequiredArgsConstructor
@Slf4j
public class GitHubMilestoneSyncService {
    private final RepositoryRepository repositoryRepository;
    private final GitHubRepositoryPages pages;
    private final GitHubMilestoneProcessor milestoneProcessor;
    private final SourceWrites sourceWrites;
    private final MilestoneRepository milestoneRepository;

    public int syncMilestonesForRepository(Long scopeId, Long repositoryId) {
        Repository repository = repositoryRepository.findById(repositoryId).orElse(null);
        if (repository == null) return 0;
        // An equal version can settle only a write that preceded this read.
        Instant readStartedAt = Instant.now();
        var listing = pages.list(
                        scopeId, repository, DocumentName.GetRepositoryMilestones, "milestones", GHMilestone.class)
                .orElse(null);
        if (listing == null) return 0;
        var fetched = listing.nodes().stream()
                .map(node -> new FetchedMilestone(
                        Objects.requireNonNull(GitHubMilestoneDTO.fromMilestone(node)),
                        GitHubUserDTO.fromActor(node.getCreator())))
                .toList();
        return sourceWrites.writeWithRetry(
                listing.grant(),
                () -> writeMilestones(scopeId, repositoryId, fetched, listing.complete(), readStartedAt));
    }

    private record FetchedMilestone(
            GitHubMilestoneDTO milestone, @Nullable GitHubUserDTO creator) {}

    /** Stores the milestones that GitHub listed, and removes the stale ones if the listing is complete. */
    private int writeMilestones(
            Long scopeId, Long repositoryId, List<FetchedMilestone> fetched, boolean complete, Instant readStartedAt) {
        Repository repository = repositoryRepository.findById(repositoryId).orElse(null);
        if (repository == null) {
            return 0;
        }
        ProcessingContext context = ProcessingContext.forSync(scopeId, repository, IdentityProviderType.GITHUB)
                .withObservedAt(readStartedAt);
        Set<Integer> syncedNumbers = new HashSet<>();
        int synced = 0;
        for (FetchedMilestone entry : fetched) {
            Milestone milestone = milestoneProcessor.process(entry.milestone(), repository, entry.creator(), context);
            if (milestone != null) {
                syncedNumbers.add(milestone.getNumber());
                synced++;
            }
        }
        if (complete && synced == fetched.size()) {
            removeDeletedMilestones(repositoryId, syncedNumbers, context);
        }
        return synced;
    }

    private void removeDeletedMilestones(Long repositoryId, Set<Integer> syncedNumbers, ProcessingContext context) {
        List<Milestone> existing = milestoneRepository.findAllByRepository_Id(repositoryId);
        int removed = 0;
        for (Milestone milestone : existing) {
            if (!syncedNumbers.contains(milestone.getNumber())) {
                milestoneProcessor.delete(milestone.getNativeId(), context);
                removed++;
            }
        }
        if (removed > 0) {
            log.info("Removed stale milestones: removedCount={}, repoId={}", removed, repositoryId);
        }
    }
}
