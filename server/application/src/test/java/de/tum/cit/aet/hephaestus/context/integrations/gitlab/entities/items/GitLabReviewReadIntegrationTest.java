package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.AdditionalAnswers.delegatesTo;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.reset;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.account.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations.Access;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations.Entry;
import de.tum.cit.aet.hephaestus.context.entities.items.SourceOperations.Section;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.ChangeSections;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHRepositoryPermission;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.GitLabCalls;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssue;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.issue.GitLabIssueRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabClosingIssueClient;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabClosingIssueClient.IssueRef;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabClosingIssueClient.Reviewed;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.pullrequest.GitLabMergeRequestProcessor;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.workspace.GitLabProjectAdmission;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentMatchers;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.ResponseEntity;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** What a review reads of a merge request that GitLab merged, and of the issues that it closed. */
class GitLabReviewReadIntegrationTest extends GitLabTablesIntegrationTest {
    private static final Instant MERGED = Instant.parse("2026-06-08T11:20:00Z");
    /** The commit messages come from a mirror on disk, which the tests do not have, so each read says this. */
    private static final String NO_MIRROR = "Issues that only the commit messages name";

    private static final String NOT_LISTED = "Issues that GitLab links to this change and that Hephaestus has not read";

    @Autowired
    private ScmItemService items;

    @Autowired
    private GitLabActivity activity;

    @Autowired
    private ChangeSections sections;

    @Autowired
    private ObjectMapper mapper;

    @Autowired
    private GitLabMergeRequestProcessor processor;

    @Autowired
    private GitLabIssueRepository storedIssues;

    @Autowired
    private GitLabProjectAdmission admission;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    private final GitLabCalls gitlab = mock(GitLabCalls.class);
    private final GitLabCalls.Access answers = mock(GitLabCalls.Access.class);
    private GitLabSourceReader reader;
    private Access access;

    @BeforeEach
    void letTheAuthorRead() {
        jdbc.update("UPDATE workspace SET practices_enabled = TRUE WHERE id = ?", workspaceId);
        jdbc.update("UPDATE gitlab.project SET visibility = 'PRIVATE' WHERE id = ?", project.getId());
        WorkspaceTestFixtures.enabledGitLabFeatures(jdbc, project.getId());
        WorkspaceTestFixtures.completeListing(
                jdbc,
                project.getId(),
                Duration.ZERO,
                Map.of(author.getId(), GHRepositoryPermission.WRITE, reviewer.getId(), GHRepositoryPermission.WRITE));
        access = new Access(workspaceId, account(author), "review", "fixture", 1, "PERSONAL");
        account(reviewer);
        // GitLab is asked only which issues it closed.
        var stored = mock(ScmItemService.class, delegatesTo(items));
        doReturn(false).when(stored).fetchMissing(any());
        when(gitlab.ofWorkspace(workspaceId, connectionId)).thenReturn(answers);
        var closing = new GitLabClosingIssues(
                mergeRequests, storedIssues, processor, new GitLabClosingIssueClient(gitlab), admission);
        reader =
                new GitLabSourceReader(activity, stored, sections, closing, new GitLabClosingInventory(gitlab), mapper);
    }

    @Test
    void shouldReadTheMergeAndTheClosedIssueWhenTheWholeListIsStored() {
        var pinned = merged(reviewer);
        gitLabCloses(closedIssue(7));
        reader.prepare(access, pinned);
        assertThat(reader.read(access, pinned))
                .as("the closed issue is part of the revision, and the pinned revision lacks it")
                .isEmpty();

        var read = read(pinned);

        var record = json(section(read, "record"));
        assertThat(record.path("state").asString()).isEqualTo("MERGED");
        assertThat(record.path("mergedAt").asString()).isEqualTo(MERGED.toString());
        assertThat(record.path("mergedByAuthor").booleanValue(true)).isFalse();
        assertThat(record.toString()).doesNotContain(reviewer.getLogin());
        var linked = section(read, "issues");
        assertThat(linked.omissions()).containsExactly(NO_MIRROR);
        var item = json(linked).path("items").path(0);
        assertThat(item.path("number").asInt()).isEqualTo(7);
        assertThat(item.path("how").asString()).isEqualTo("closesOnMerge");
        assertThat(item.path("state").asString()).isEqualTo("CLOSED");
        assertThat(item.path("closedAt").asString()).isEqualTo(MERGED.toString());
        assertThat(reader.read(access, items.pin(pinned.item(), null)))
                .as("the stored rows alone")
                .isEqualTo(read);
    }

    @Test
    void shouldSayThatNoIssueIsLinkedOnlyAfterGitLabSaidSoForTheseWords() {
        var pinned = merged(author);
        when(answers.read(
                        any(),
                        ArgumentMatchers.<ParameterizedTypeReference<List<IssueRef>>>any(),
                        any(),
                        any(Object[].class)))
                .thenThrow(new IllegalStateException("unavailable"));
        assertThat(section(read(pinned), "issues").omissions()).containsExactly(NOT_LISTED, NO_MIRROR);
        reset(answers);

        gitLabCloses();
        assertThat(section(read(pinned), "issues").omissions()).containsExactly(NO_MIRROR);
        assertThat(json(section(read(pinned), "record")).path("mergedByAuthor").booleanValue(false))
                .isTrue();

        jdbc.update("UPDATE gitlab.merge_request SET description = 'Other words.' WHERE id = ?", source(pinned));
        var later = items.pin(pinned.item(), null);
        assertThat(section(reader.read(access, later), "issues").omissions()).containsExactly(NOT_LISTED, NO_MIRROR);
        assertThat(section(read(later), "issues").omissions()).containsExactly(NO_MIRROR);
    }

    @Test
    void shouldCountTheIssuesThatItMayNotNameTheSameForEachReason() {
        var other = closedIssue(8);
        jdbc.update("UPDATE gitlab.issue SET confidential = TRUE WHERE id = ?", other.getId());
        var pinned = merged(reviewer);
        gitLabCloses(closedIssue(7), other);
        var confidential = section(read(pinned), "issues");
        assertThat(confidential.status()).isEqualTo("partial");
        assertThat(confidential.omissions())
                .containsExactly(
                        NO_MIRROR, "1 issue that GitLab links to this change and that Hephaestus has not read");
        assertThat(json(confidential).path("items")).hasSize(1);

        jdbc.update("""
                UPDATE gitlab.issue SET confidential = FALSE, title = NULL, description = NULL, state = NULL
                WHERE id = ?
                """, other.getId());
        assertThat(told(section(read(pinned), "issues"))).as("only named").isEqualTo(told(confidential));

        jdbc.update("UPDATE gitlab.issue SET deleted_at = now() WHERE id = ?", other.getId());
        assertThat(told(section(read(pinned), "issues"))).as("deleted").isEqualTo(told(confidential));
    }

    @Test
    void shouldNameNoStoredIssueToAPersonWhoLostTheIssuesOfTheProject() {
        var pinned = merged(reviewer);
        gitLabCloses(closedIssue(7));
        assertThat(section(read(pinned), "issues").omissions()).containsExactly(NO_MIRROR);

        jdbc.update("UPDATE gitlab.project SET issues_access = 'DISABLED' WHERE id = ?", project.getId());

        var linked = section(read(pinned), "issues");
        assertThat(linked.omissions())
                .containsExactly(
                        NOT_LISTED,
                        NO_MIRROR,
                        "The issues of this repository, which this reader may not read on GitLab");
        assertThat(linked.entries()).hasSize(1);
        assertThat(json(linked).path("items")).isEmpty();
        assertThat(json(linked).path("unresolved")).isEmpty();
    }

    @Test
    void shouldCountAnIssueOfAnotherProjectThatAMergeRequestClosedWithoutAMergeNames() {
        var pinned = merged(null);
        jdbc.update(
                "UPDATE gitlab.merge_request SET state = 'closed', draft = TRUE, closed_at = merged_at, merged_at = NULL WHERE id = ?",
                source(pinned));
        gitLabLists(List.of(new IssueRef(99, project.getNativeId() + 1, 7)));

        var read = read(pinned);

        var record = json(section(read, "record"));
        assertThat(record.path("state").asString()).isEqualTo("CLOSED");
        assertThat(record.path("closedAt").asString()).isEqualTo(MERGED.toString());
        assertThat(record.path("is_draft").booleanValue(false)).isTrue();
        assertThat(record.has("mergedAt")).isFalse();
        assertThat(record.has("mergedByAuthor")).isFalse();
        assertThat(section(read, "issues").omissions())
                .containsExactly(
                        NO_MIRROR, "1 issue that GitLab links to this change and that Hephaestus has not read");
    }

    @Test
    void shouldReadALockedMergeRequestAsOpen() {
        var pinned = merged(null);
        gitLabCloses();
        jdbc.update("UPDATE gitlab.merge_request SET state = 'locked', merged_at = NULL WHERE id = ?", source(pinned));

        var record = json(section(read(pinned), "record"));

        assertThat(record.path("state").asString()).isEqualTo("OPEN");
        assertThat(record.has("mergedAt")).isFalse();
        assertThat(record.has("mergedByAuthor")).isFalse();
    }

    @Test
    void shouldReadNothingForAPersonWhoLostTheProject() {
        var pinned = merged(reviewer);
        gitLabCloses();
        assertThat(read(pinned)).isNotEmpty();

        WorkspaceTestFixtures.completeListing(
                jdbc, project.getId(), Duration.ZERO, Map.of(reviewer.getId(), GHRepositoryPermission.WRITE));

        assertThat(reader.authorize(access, pinned.item(), pinned.version().value()))
                .isEmpty();
        assertThat(read(pinned)).isEmpty();
    }

    /** The preparation can store a closed issue, which makes a new revision. So this pins the item again. */
    private List<Section> read(ItemSnapshot pinned) {
        reader.prepare(access, pinned);
        return reader.read(access, items.pin(pinned.item(), null));
    }

    /** What the section says, without the revision that it says it of. */
    private static List<Object> told(Section section) {
        return List.of(
                section.status(),
                section.omissions(),
                section.entries().stream().map(Entry::text).toList());
    }

    private static Section section(List<Section> read, String scope) {
        return read.stream()
                .filter(section -> section.scope().equals(scope))
                .findFirst()
                .orElseThrow();
    }

    /** The first entry of a section is its record. The others are texts. */
    private JsonNode json(Section section) {
        return mapper.readTree(section.entries().getFirst().text());
    }

    private GitLabIssue closedIssue(int iid) {
        var issue = issue(iid, 0);
        issue.setState(GitLabIssue.State.CLOSED);
        issue.setClosedAt(MERGED);
        issue = issues.saveAndFlush(issue);
        item(ScmItemEvents.WORK_ITEM, issue);
        return issue;
    }

    private ItemSnapshot merged(@Nullable ProviderUser by) {
        var change = mergeRequest(7, true);
        change.setState(MergeRequest.State.MERGED);
        change.setMergedAt(MERGED);
        change.setMergeUser(by);
        change = mergeRequests.saveAndFlush(change);
        return items.pin(item(ScmItemEvents.MERGE_REQUEST, change), null);
    }

    private void gitLabCloses(GitLabIssue... closed) {
        gitLabLists(Arrays.stream(closed)
                .map(issue -> new IssueRef(issue.getNativeId(), project.getNativeId(), issue.getIid()))
                .toList());
    }

    /** GitLab has the head and the words that are stored. */
    private void gitLabLists(List<IssueRef> listed) {
        when(answers.read(any(), eq(Reviewed.class), any(), any(Object[].class)))
                .thenAnswer(call -> ResponseEntity.ok(jdbc.queryForObject(
                        "SELECT head_sha, title, description FROM gitlab.merge_request WHERE project_id = ? AND iid = ?",
                        (rs, row) -> new Reviewed(rs.getString(1), rs.getString(2), rs.getString(3)),
                        project.getId(),
                        call.<Object>getArgument(4))));
        when(answers.read(
                        any(),
                        ArgumentMatchers.<ParameterizedTypeReference<List<IssueRef>>>any(),
                        any(),
                        any(Object[].class)))
                .thenReturn(ResponseEntity.ok(listed));
    }

    private static long source(ItemSnapshot pinned) {
        return StoredWorkFixtures.mirrorId(pinned.item());
    }

    private long account(ProviderUser user) {
        TestUserFactory.ensureAccountForUser(fixtureSql, accounts, identities, user);
        long account = Objects.requireNonNull(jdbc.queryForObject(
                "SELECT account_id FROM identity WHERE server_id = ? AND provider_user_key = ?",
                Long.class,
                serverId,
                Long.toString(user.getNativeId())));
        jdbc.update("UPDATE account SET ai_choice = 'CLOUD', ai_choice_at = now() WHERE id = ?", account);
        return account;
    }
}
