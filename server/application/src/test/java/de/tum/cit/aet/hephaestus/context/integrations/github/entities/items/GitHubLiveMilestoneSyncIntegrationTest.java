package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.milestone.GitHubMilestoneSyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.milestone.Milestone;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.milestone.MilestoneRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.GitHubRepositorySyncService;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

class GitHubLiveMilestoneSyncIntegrationTest extends AbstractGitHubLiveSyncIntegrationTest {

    @Autowired
    private GitHubRepositorySyncService repositorySyncService;

    @Autowired
    private GitHubMilestoneSyncService milestoneSyncService;

    @Autowired
    private MilestoneRepository milestoneRepository;

    @Autowired
    private RepositoryRepository repositoryRepository;

    @Test
    void syncsMilestonesAndReflectsUpdates() throws Exception {
        var repository = createEphemeralRepository("milestone-sync");
        var milestone =
                createRepositoryMilestone(repository.fullName(), "IT milestone", "Focused milestone sync coverage");

        assertThat(repositorySyncService.syncRepository(
                        workspace.getId(),
                        repository.fullName(),
                        githubServerId,
                        repository.databaseId(),
                        beginRepositoryRead(repository)))
                .isPresent();
        var localRepo =
                repositoryRepository.findByNameWithOwner(repository.fullName()).orElseThrow();

        assertThat(milestoneSyncService
                        .syncMilestonesForRepository(workspace.getId(), localRepo.getId())
                        .count())
                .isPositive();

        var storedMilestone = milestoneRepository.findAll().stream()
                .filter(candidate -> candidate.getRepository().getId().equals(localRepo.getId()))
                .findFirst()
                .orElseThrow();
        assertThat(storedMilestone.getTitle()).isEqualTo(milestone.title());
        assertThat(storedMilestone.getState()).isEqualTo(Milestone.State.OPEN);

        // Close milestone via REST API
        fixtureService.closeMilestone(repository.fullName(), milestone.number());

        milestoneSyncService.syncMilestonesForRepository(workspace.getId(), localRepo.getId());

        var updatedMilestone = milestoneRepository.findAll().stream()
                .filter(candidate -> candidate.getRepository().getId().equals(localRepo.getId()))
                .findFirst()
                .orElseThrow();
        assertThat(updatedMilestone.getState()).isEqualTo(Milestone.State.CLOSED);

        // Delete milestone via REST API
        fixtureService.deleteMilestone(repository.fullName(), milestone.number());
        awaitCondition("milestone removed remotely", () -> {
            var milestones = fixtureService.listMilestones(repository.fullName(), "all");
            return milestones.stream().noneMatch(m -> m.number() == milestone.number());
        });

        milestoneSyncService.syncMilestonesForRepository(workspace.getId(), localRepo.getId());

        assertThat(milestoneRepository.findAllByRepository_Id(localRepo.getId()))
                .isEmpty();
    }
}
