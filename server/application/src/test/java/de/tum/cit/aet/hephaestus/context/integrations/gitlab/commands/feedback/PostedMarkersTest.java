package de.tum.cit.aet.hephaestus.context.integrations.gitlab.commands.feedback;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.commands.scm.feedback.ScmCommentFormatter;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.context.WorkspaceScmProjection;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.FeedbackTestMarkers;
import org.junit.jupiter.api.Test;

/**
 * Comments already posted on GitHub and GitLab keep these markers forever, and readback and capture read them. A new
 * format takes a new name beside the old one. docs/admin/compatibility-policy.mdx promises them.
 */
class PostedMarkersTest extends BaseUnitTest {

    @Test
    void theMarkersKeepTheirExactText() {
        assertThat(GitLabLineNoteWriter.RANGE_PLACEMENT).isEqualTo("<!-- hephaestus-gitlab-placement=line-range -->");
    }

    @Test
    void capturedCommentsStayRecognizedByThePrefixOfEveryMarker() {
        assertThat(WorkspaceScmProjection.HEPHAESTUS_MARKER).isEqualTo("<!-- hephaestus");
        assertThat(FeedbackTestMarkers.marker("note", "line-1")).startsWith(WorkspaceScmProjection.HEPHAESTUS_MARKER);
        assertThat(GitLabLineNoteWriter.RANGE_PLACEMENT).startsWith(WorkspaceScmProjection.HEPHAESTUS_MARKER);
        assertThat(ScmCommentFormatter.REQUEST_ANSWER_MARKER).startsWith(WorkspaceScmProjection.HEPHAESTUS_MARKER);
    }

    @Test
    void anOlderPostedDeliveryTagStillReadsBack() {
        String posted = "A note.\n\n<!-- hephaestus-feedback-copy:00000000-0000-0000-0000-000000000001 -->\n"
                + "<!-- hephaestus-diff-note-ck=first -->\n<!-- hephaestus-diff-note-ck=last:1_a-b -->";

        assertThat(ScmCommentFormatter.lastDeliveryKey(posted)).isEqualTo("last:1_a-b");
    }
}
