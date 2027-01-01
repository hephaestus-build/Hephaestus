package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issuecomment;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.DeliveredIssueCommentLookup.DeliveredComment;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubCommentReferences;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabCommentReferences;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class IssueCommentProvenanceTest extends BaseUnitTest {
    private static final List<DeliveredComment> RECORDED = List.of(
            new DeliveredComment("issue:600"), new DeliveredComment("note:601"),
            new DeliveredComment("review:602"), new DeliveredComment("note:601"));

    private static final List<DeliveredComment> UNUSABLE = List.of(
            new DeliveredComment("600"),
            new DeliveredComment("reaction:600"),
            new DeliveredComment("award:601"),
            new DeliveredComment("review:not-an-id"),
            new DeliveredComment("issue:99999999999999999999999999"));

    private final GitHubCommentReferences github = new GitHubCommentReferences();
    private final GitLabCommentReferences gitlab = new GitLabCommentReferences();

    @Test
    void shouldInterpretOnlyReceiptsOfTheIssuesProvider() {
        assertThat(github.issueIds(RECORDED)).isEqualTo(Set.of(600L));
        assertThat(gitlab.issueIds(RECORDED)).isEqualTo(Set.of(601L));
        assertThat(github.ids(RECORDED).inline()).containsExactly(602L);
        assertThat(gitlab.ids(RECORDED).inline()).containsExactly(601L);
    }

    @Test
    void shouldKeepEvidenceWhenRecordedIdentitiesCannotIdentifyAMirroredComment() {
        assertThat(github.issueIds(UNUSABLE)).isEmpty();
        assertThat(gitlab.issueIds(UNUSABLE)).isEmpty();
        for (String id : List.of("0", "01", "-1", "9223372036854775808", "123/456")) {
            assertThat(gitlab.issueIds(List.of(new DeliveredComment("note:" + id))))
                    .isEmpty();
            assertThat(github.issueIds(List.of(new DeliveredComment("issue:" + id))))
                    .isEmpty();
        }
    }
}
