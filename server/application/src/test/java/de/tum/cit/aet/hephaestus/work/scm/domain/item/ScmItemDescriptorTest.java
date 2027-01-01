package de.tum.cit.aet.hephaestus.work.scm.domain.item;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabMergeRequestDescriptor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabProjectDescriptor;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabWorkItemDescriptor;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import org.junit.jupiter.api.Test;

class ScmItemDescriptorTest extends BaseUnitTest {
    @Test
    void shouldKeepSubmittedReviewOnItsOwnKind() {
        var review = new PullRequestReviewItemDescriptor();
        assertThat(review.kind()).isEqualTo(ScmItemEvents.PULL_REQUEST_REVIEW);
        assertThat(review.roles()).containsExactly(AboutRole.REVIEWER);
        assertThat(review.reviewParts())
                .extracting(part -> part.part())
                .containsExactlyInAnyOrder(
                        "description", "discussion", "checks", "change", "repository", "reviews", "discussion");
        assertThat(review.events())
                .extracting(e -> e.name().value())
                .containsExactly("github.pull_request_review.submitted");
        assertThat(new PullRequestItemDescriptor().events())
                .noneSatisfy(e -> assertThat(e.name().value()).contains("reviewed"));
    }

    @Test
    void shouldKeepNativeAncestorsAndEventsForEachPracticeKind() {
        var change = new GitLabMergeRequestDescriptor();
        var issue = new GitLabWorkItemDescriptor();
        var project = new GitLabProjectDescriptor();
        assertThat(change.kind().common())
                .isEqualTo(new PullRequestItemDescriptor().kind().common());
        assertThat(issue.kind().common())
                .isEqualTo(new IssueItemDescriptor().kind().common());
        assertThat(change.ancestors()).containsExactly(project.kind());
        assertThat(issue.ancestors()).containsExactly(project.kind());
        assertThat(change.events())
                .isNotEmpty()
                .allSatisfy(event -> assertThat(event.name().kind()).isEqualTo(change.kind()));
        assertThat(issue.events())
                .isNotEmpty()
                .allSatisfy(event -> assertThat(event.name().kind()).isEqualTo(issue.kind()));
    }
}
