package de.tum.cit.aet.hephaestus.work.integrations.github.issuecomment;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integrations.github.GitHubCommentReferences;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabCommentReferences;
import de.tum.cit.aet.hephaestus.work.spi.DeliveredIssueCommentLookup.DeliveredComment;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class IssueCommentProvenanceTest extends BaseUnitTest {
    private static final List<DeliveredComment> RECORDED = List.of(
            new DeliveredComment("IC_opaque", "https://github.com/org/repo/issues/7#issuecomment-600"),
            new DeliveredComment("gid://gitlab/Note/601", null),
            new DeliveredComment("602", null),
            new DeliveredComment("gid://gitlab/Note/601", "https://gitlab.example.com/org/repo/-/issues/7#note_601"));

    private static final List<DeliveredComment> UNUSABLE = List.of(
            new DeliveredComment("IC_opaque", null),
            new DeliveredComment("IC_opaque", "not a URI"),
            new DeliveredComment("gid://gitlab/Discussion/600", "https://example.com/#note_600"),
            new DeliveredComment("gid://gitlab/Note/not-an-id", "https://example.com/#issuecomment-quoted-marker"),
            new DeliveredComment(
                    "99999999999999999999999999", "https://example.com/#issuecomment-99999999999999999999999999"));

    private final GitHubCommentReferences github = new GitHubCommentReferences();
    private final GitLabCommentReferences gitlab = new GitLabCommentReferences();

    @Test
    void shouldInterpretOnlyReceiptsOfTheIssuesProvider() {
        assertThat(github.issueIds(RECORDED)).isEqualTo(Set.of(600L, 602L));
        assertThat(gitlab.issueIds(RECORDED)).isEqualTo(Set.of(601L, 602L));
    }

    @Test
    void shouldKeepEvidenceWhenRecordedIdentitiesCannotIdentifyAMirroredComment() {
        assertThat(github.issueIds(UNUSABLE)).isEmpty();
        assertThat(gitlab.issueIds(UNUSABLE)).isEmpty();
        for (String id : List.of("0", "01", "-1", "9223372036854775808", "123/456")) {
            assertThat(gitlab.issueIds(List.of(new DeliveredComment("gid://gitlab/Note/" + id, null))))
                    .isEmpty();
        }
        assertThat(gitlab.issueIds(List.of(new DeliveredComment("gid://gitlab/DiffNote/123", null))))
                .isEmpty();
    }
}
