package de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.capture;

import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubStoredWorkFixtures.complete;
import static de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.GitHubStoredWorkFixtures.stored;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.issue.Issue;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.Test;

class LinkedWorkItemContentSourceTest extends BaseUnitTest {

    private static final long REPO_ID = 123L;
    private static final long PR_ID = 456L;
    private static final String HEAD = "b".repeat(40);

    private Issue issue(int number, String title, String body) {
        Issue issue = new Issue();
        var repository = new Repository();
        repository.setId(REPO_ID);
        issue.setRepository(repository);
        issue.setNumber(number);
        issue.setTitle(title);
        issue.setBody(body);
        issue.setState(Issue.State.OPEN);
        issue.setHtmlUrl("https://example.com/issues/" + number);
        return complete(issue);
    }

    @Test
    void tombstonedClosingIssueHasNoCurrentMaterialKey() {
        var pr = new PullRequest();
        pr.setId(PR_ID);
        var repository = new Repository();
        repository.setId(REPO_ID);
        pr.setRepository(repository);
        pr.setHeadRefOid(HEAD);
        pr.setTitle("Closes #18");
        Issue linked = issue(18, "Acceptance criteria", "- [x] Confirm repair");
        assertThat(LinkedWorkItemContentSource.currentClosingMaterialVersion(stored(pr), List.of(stored(linked))))
                .isPresent();
        linked.setDeletedAt(Instant.now());
        assertThat(LinkedWorkItemContentSource.currentClosingMaterialVersion(stored(pr), List.of(stored(linked))))
                .isEmpty();
    }

    private static IssueMentions mentions(String body) {
        var work = new ScmCapturedWork(
                PR_ID,
                REPO_ID,
                1,
                "https://scm.example/owner/repo/pull/1",
                "owner/repo",
                "Fix #7",
                body,
                HEAD,
                null,
                "feature/7-fix",
                "main",
                null,
                null);
        return new LinkedWorkItemContentSource(mock()).mentions(work, null);
    }

    @Test
    void shouldKeepEachOccurrenceAndMatchOnlyThePinnedRepository() {
        var body =
                "<!-- #7 --> See #7 and #7. See group/sub/api#7 and [this](https://scm.example/owner/repo/-/issues/7). "
                        + "Compare https://other.example/owner/repo/issues/7 and #99.";
        var refs = mentions(body);
        assertThat(refs.numbers()).containsExactlyInAnyOrder(7, 99);
        assertThat(refs.elsewhere()).containsExactly(new IssueMentions.Elsewhere("group/sub/api#7", false));
        assertThat(refs.occurrences()).hasSize(8);
        assertThat(refs.occurrences().stream().filter(ref -> !ref.local())).hasSize(2);
        assertThat(refs.occurrences().stream()
                        .filter(ref -> ref.field().equals("body"))
                        .map(ref -> body.substring(ref.start(), ref.end())))
                .containsExactlyInAnyOrder(
                        "#7",
                        "#7",
                        "group/sub/api#7",
                        "https://scm.example/owner/repo/-/issues/7",
                        "https://other.example/owner/repo/issues/7",
                        "#99");
    }

    @Test
    void shouldLocateMarkdownDestinationsAcrossLinesAndInDefinitions() {
        var body = "See [issue][ticket] and [another](\nhttps://scm.example/owner/repo/issues/9?x=1&amp;y=2)."
                + "\n\n[ticket]: https://scm.example/owner/repo/issues/8"
                + "\n[unused]: https://scm.example/owner/repo/issues/10";
        assertThat(mentions(body).numbers()).containsExactlyInAnyOrder(7, 8, 9);
    }

    @Test
    void shouldIgnoreFragmentsAndCodeWithoutHidingLocalNumbers() {
        var refs = mentions("""
                <!-- hint --> Closes org/lib#7
                C#12 PR#3 api#1 docs/setup.md#1-install [page](docs/setup.md#1)
                `team/api#2` and `Closes #4`
                Fixes team/docs#7. <!-- Closes org/docs#9 -->
                """);
        assertThat(refs.numbers()).containsExactlyInAnyOrder(4, 7);
        assertThat(refs.elsewhere())
                .containsExactly(
                        new IssueMentions.Elsewhere("org/lib#7", true),
                        new IssueMentions.Elsewhere("team/docs#7", true));
    }
}
