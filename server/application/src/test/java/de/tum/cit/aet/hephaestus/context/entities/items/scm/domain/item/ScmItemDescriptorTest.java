package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.connections.integrations.EventType;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabMergeRequestDescriptor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabProjectDescriptor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabWorkItemDescriptor;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import org.junit.jupiter.api.Test;

class ScmItemDescriptorTest extends BaseUnitTest {
    @Test
    void shouldOfferASubmittedReviewAndItsReviewersOnThePullRequest() {
        var change =
                ScmLabelFixtures.manifests().kind(ScmItemEvents.PULL_REQUEST).orElseThrow();
        assertThat(change.events()).containsKey(EventType.REVIEW_SUBMITTED);
        assertThat(change.roles()).contains(AboutRole.REVIEWER.person());
    }

    @Test
    void shouldKeepTheAncestorsAndEventsOfEachToolForOnePracticeKind() {
        var change = new GitLabMergeRequestDescriptor();
        var issue = new GitLabWorkItemDescriptor();
        var project = new GitLabProjectDescriptor();
        assertThat(change.ancestors()).containsExactly(project.kind());
        assertThat(issue.ancestors()).containsExactly(project.kind());
        var manifests = ScmLabelFixtures.manifests();
        assertThat(manifests.common(change.kind())).isEqualTo(manifests.common(ScmItemEvents.PULL_REQUEST));
        assertThat(manifests.common(issue.kind())).isEqualTo(manifests.common(ScmItemEvents.ISSUE));
        assertThat(manifests.kind(change.kind()).orElseThrow().events())
                .containsKeys(EventType.OPENED, EventType.NEW_VERSION, EventType.MERGED)
                .doesNotContainKeys(EventType.REVIEW_SUBMITTED, EventType.CI_COMPLETED);
        assertThat(manifests.kind(issue.kind()).orElseThrow().events())
                .containsKeys(EventType.OPENED, EventType.NEW_VERSION, EventType.CLOSED);
    }
}
