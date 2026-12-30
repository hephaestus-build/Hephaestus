package de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.pullrequest.GitLabClosingIssueClient.IssueRef;
import java.util.Collections;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;

class GitLabClosingIssueClientTest extends BaseUnitTest {

    @Test
    void shouldKeepOnlyTheNativeIdentitiesOfThisProjectsIssues() {
        List<@Nullable IssueRef> issues =
                List.of(new IssueRef(1, 246765, 41), new IssueRef(2, 999, 41), new IssueRef(3, 246765, 42));

        assertThat(GitLabClosingIssueClient.ownIssues(issues, 246765L))
                .containsExactly(issues.getFirst(), issues.getLast());
    }

    @Test
    void shouldReadAnEmptyAnswerAsNoLinks() {
        assertThat(GitLabClosingIssueClient.ownIssues(List.of(), 246765L)).isEmpty();
        assertThat(GitLabClosingIssueClient.ownIssues(null, 246765L)).isNull();
        assertThat(GitLabClosingIssueClient.ownIssues(List.of(new IssueRef(0, 246765, 41)), 246765L))
                .isNull();
        assertThat(GitLabClosingIssueClient.ownIssues(Collections.nCopies(100, new IssueRef(1, 246765, 41)), 246765L))
                .isNull();
    }
}
