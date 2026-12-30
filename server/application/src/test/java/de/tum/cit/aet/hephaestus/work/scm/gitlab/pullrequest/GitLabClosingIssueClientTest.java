package de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequest;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.scm.gitlab.pullrequest.GitLabClosingIssueClient.IssueRef;
import java.util.Collections;
import java.util.List;
import org.junit.jupiter.api.Test;

class GitLabClosingIssueClientTest extends BaseUnitTest {

    @Test
    void shouldKeepOnlyTheIidsOfThisProjectsIssues() {
        var issues = List.of(new IssueRef(1, 246765, 41), new IssueRef(2, 999, 41), new IssueRef(3, 246765, 42));

        assertThat(GitLabClosingIssueClient.ownIids(issues, 246765L)).containsExactly(41, 42);
    }

    @Test
    void shouldReadAnEmptyAnswerAsNoLinks() {
        assertThat(GitLabClosingIssueClient.ownIids(List.of(), 246765L)).isEmpty();
        assertThat(GitLabClosingIssueClient.ownIids(null, 246765L)).isNull();
        assertThat(GitLabClosingIssueClient.ownIids(List.of(new IssueRef(0, 246765, 41)), 246765L))
                .isNull();
        assertThat(GitLabClosingIssueClient.ownIids(Collections.nCopies(100, new IssueRef(1, 246765, 41)), 246765L))
                .isNull();
    }
}
