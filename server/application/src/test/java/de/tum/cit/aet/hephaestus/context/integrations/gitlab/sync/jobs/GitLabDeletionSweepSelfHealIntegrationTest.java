package de.tum.cit.aet.hephaestus.context.integrations.gitlab.sync.jobs;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.issue.ListedItemChanges;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.issue.StoredItem;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabTablesIntegrationTest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.common.GitLabWork;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What a complete list of GitLab changes in the stored issues and merge requests. A sweep that hid an item on bad data
 * is repaired by the next complete list that names the ID of the item.
 */
class GitLabDeletionSweepSelfHealIntegrationTest extends GitLabTablesIntegrationTest {
    private static final GitLabListedItems.Applied NOTHING = new GitLabListedItems.Applied(0, 0);

    @Autowired
    private GitLabListedItems listed;

    @Autowired
    private TransactionTemplate transactions;

    private GitLabIssue issue;
    private MergeRequest change;

    @BeforeEach
    void storeAnIssueAndAMergeRequestWithOneNumber() {
        issue = issue(5, 0);
        change = mergeRequest(5, true);
    }

    @Test
    void shouldShowOnlyTheHiddenItemWithTheListedId() {
        Instant hiddenAt = Instant.now().minusSeconds(60);
        applyToIssues(List.of(), List.of(5), hiddenAt);
        applyToMergeRequests(List.of(), List.of(5), hiddenAt);
        assertThat(listed.issues(project.getId())).singleElement().satisfies(item -> {
            assertThat(item.nativeId()).isEqualTo(issue.getNativeId());
            assertThat(item.deletedAt()).isNotNull();
        });
        var both = List.of(issue.getNativeId(), change.getNativeId());

        // GitLab gave the number 5 to a new issue: another ID, so the list does not name the hidden one.
        assertThat(applyToIssues(List.of(nativeId()), List.of(), Instant.now())).isEqualTo(NOTHING);
        assertThat(applyToIssues(both, List.of(), Instant.now())).isEqualTo(new GitLabListedItems.Applied(1, 0));

        assertThat(visibleIssues()).containsExactly(5);
        assertThat(visibleMergeRequests()).isEmpty();
        assertThat(applyToMergeRequests(both, List.of(), Instant.now())).isEqualTo(new GitLabListedItems.Applied(1, 0));
        assertThat(visibleMergeRequests()).containsExactly(5);
    }

    @Test
    void shouldKeepAConfidentialIssueHiddenWhenAListNamesItsId() {
        issue.setConfidential(true);
        hide(issue, Instant.now().minusSeconds(60));

        assertThat(listed.issues(project.getId()))
                .extracting(StoredItem::confidential)
                .containsExactly(true);
        assertThat(applyToIssues(List.of(issue.getNativeId()), List.of(), Instant.now()))
                .isEqualTo(NOTHING);
        assertThat(visibleIssues()).isEmpty();
    }

    @Test
    void shouldKeepAnIssueHiddenThatWasHiddenWhileTheListWasRead() {
        Instant beforeListing = Instant.now().minusSeconds(60);
        hide(issue, Instant.now());

        assertThat(applyToIssues(List.of(issue.getNativeId()), List.of(), beforeListing))
                .isEqualTo(NOTHING);
        assertThat(visibleIssues()).isEmpty();
    }

    /** GitLab counts issues and merge requests on their own, so issue 5 and merge request 5 both exist. */
    @Test
    void shouldHideOnlyTheKindThatTheListIsAbout() {
        assertThat(applyToIssues(List.of(), List.of(5), Instant.now())).isEqualTo(new GitLabListedItems.Applied(0, 1));
        assertThat(visibleIssues()).isEmpty();
        assertThat(visibleMergeRequests()).containsExactly(5);

        applyToIssues(List.of(issue.getNativeId()), List.of(), Instant.now());
        assertThat(applyToMergeRequests(List.of(), List.of(5), Instant.now()))
                .isEqualTo(new GitLabListedItems.Applied(0, 1));
        assertThat(visibleMergeRequests()).isEmpty();
        assertThat(visibleIssues()).containsExactly(5);
    }

    private GitLabListedItems.Applied applyToIssues(List<Long> show, List<Integer> hide, Instant listedAt) {
        return Objects.requireNonNull(transactions.execute(
                status -> listed.applyToIssues(project, new ListedItemChanges(hide, show), listedAt)));
    }

    private GitLabListedItems.Applied applyToMergeRequests(List<Long> show, List<Integer> hide, Instant listedAt) {
        return Objects.requireNonNull(transactions.execute(
                status -> listed.applyToMergeRequests(project, new ListedItemChanges(hide, show), listedAt)));
    }

    private void hide(GitLabIssue hidden, Instant at) {
        hidden.setDeletedAt(at);
        issues.saveAndFlush(hidden);
    }

    private List<Integer> visibleIssues() {
        return issues.findLive(project.getId()).stream().map(GitLabWork::getIid).toList();
    }

    private List<Integer> visibleMergeRequests() {
        return mergeRequests.findLive(project.getId()).stream()
                .map(GitLabWork::getIid)
                .toList();
    }
}
