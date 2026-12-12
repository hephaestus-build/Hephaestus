package de.tum.cit.aet.hephaestus.integration.scm.gitlab.team;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("unit")
class GitLabTeamProcessorTest {

    @Test
    void rootSlug_usesLastSegment() {
        assertThat(GitLabTeamProcessor.rootSlug("training.fixture.invalid/program/RUN01/Workshop.fixture.invalid"))
                .isEqualTo("Workshop.fixture.invalid");
        assertThat(GitLabTeamProcessor.rootSlug("workshop.fixture.invalid")).isEqualTo("workshop.fixture.invalid");
    }

    @Test
    @DisplayName("rootSlug tolerates null and blank input")
    void rootSlug_handlesEdgeCases() {
        assertThat(GitLabTeamProcessor.rootSlug(null)).isEmpty();
        assertThat(GitLabTeamProcessor.rootSlug("")).isEmpty();
    }

    @Test
    void computeRelativePath_stripsRootPrefix() {
        String root = "training.fixture.invalid/workshop";
        assertThat(GitLabTeamProcessor.computeRelativePath(root + "/alpha", root))
                .isEqualTo("alpha");
        assertThat(GitLabTeamProcessor.computeRelativePath(root + "/group1/alpha", root))
                .isEqualTo("group1/alpha");
    }
}
