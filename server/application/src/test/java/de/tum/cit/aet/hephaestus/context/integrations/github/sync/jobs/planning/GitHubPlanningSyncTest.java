package de.tum.cit.aet.hephaestus.context.integrations.github.sync.jobs.planning;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.integrations.github.connections.GitHubApp;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;

class GitHubPlanningSyncTest extends BaseUnitTest {
    @Test
    void shouldNameOnlyTheOutstandingPermissionsForTheInstallationOwner() {
        assertThat(GitHubPlanningSync.missing(new GitHubApp.Permissions(false, true, true)))
                .contains("Discussions")
                .doesNotContain("Projects");
        assertThat(GitHubPlanningSync.missing(new GitHubApp.Permissions(true, false, true)))
                .contains("Projects")
                .doesNotContain("Discussions");
        assertThat(GitHubPlanningSync.missing(new GitHubApp.Permissions(true, false, false)))
                .isEmpty();
    }
}
