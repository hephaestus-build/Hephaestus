package de.tum.cit.aet.hephaestus.work.scm.domain.capture;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Place;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Work;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContentState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureContribution;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.IssueEvidenceVersion;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** An issue of GitHub and one of GitLab give the same record, each from the tables of its tool. */
class IssueContentSourceIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private IssueContentSource source;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private IssueEvidenceVersion revisions;

    @Autowired
    private JsonMapper mapper;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private TransactionTemplate transactions;

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldCallADiscussionWholeOnlyWhenTheToolToldItsSize(IdentityProviderType tool) {
        var issue = StoredWorkFixtures.work(fixtureRows, place(tool), false, 1, "Work", null);
        var unknown = capture(issue, IssueContentSource.COMMENTS);
        assertThat(unknown.contentStates()).containsEntry(IssueContentSource.COMMENTS, SourceContentState.EMPTY);
        assertPartial(unknown, "COMMENT_COUNT_UNKNOWN");

        count(issue, 0);
        if (tool == IdentityProviderType.GITLAB) {
            assertPartial(capture(issue, IssueContentSource.COMMENTS), "DISCUSSION_NOT_READ_WHOLE");
            StoredWorkFixtures.change(fixtureRows, issue, Map.of("discussions_unstored_notes", "NONE"));
        }
        assertWhole(capture(issue, IssueContentSource.COMMENTS));

        count(issue, 2);
        assertPartial(capture(issue, IssueContentSource.COMMENTS), "COMMENTS_NOT_READ_WHOLE");

        for (String body : List.of("The first comment", "The second comment"))
            StoredWorkFixtures.message(fixtureRows, issue, null, body, Instant.now());
        var whole = capture(issue, IssueContentSource.COMMENTS);
        assertWhole(whole);
        assertThat(whole.contentStates()).containsEntry(IssueContentSource.COMMENTS, SourceContentState.NON_EMPTY);
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldCountTheStoredChildrenWhenTheToolToldNoCounts(IdentityProviderType tool) {
        var place = place(tool);
        var parent = StoredWorkFixtures.work(fixtureRows, place, false, 1, "Parent", null);
        var other = StoredWorkFixtures.work(fixtureRows, place, false, 2, "Another parent", null);
        child(place, 3, parent, true);
        var last = child(place, 4, parent, false);
        child(place, 5, other, true);
        var deleted = child(place, 6, parent, true);
        fixtureRows.update("UPDATE " + deleted.table() + " SET deleted_at = now() WHERE id = ?", deleted.id());

        var counted = metadata(parent);
        assertThat(counted.get("sub_issues_total").asLong()).isEqualTo(2);
        assertThat(counted.get("sub_issues_completed").asLong()).isEqualTo(1);
        assertThat(counted.get("sub_issues_source").asString()).isEqualTo("children");

        fixtureRows.update(
                "UPDATE " + last.table() + " SET parent_issue_id = NULL WHERE parent_issue_id = ?", parent.id());
        var unknown = metadata(parent);
        assertThat(unknown.get("sub_issues_total").isNull()).isTrue();
        assertThat(unknown.get("sub_issues_completed").isNull()).isTrue();
        assertThat(unknown.has("sub_issues_source")).isFalse();
    }

    private static void assertPartial(CaptureContribution captured, String limitation) {
        assertThat(captured.completeness()).containsEntry(IssueContentSource.COMMENTS, SourceCompleteness.PARTIAL);
        assertThat(captured.captureLimitations()).containsEntry(IssueContentSource.COMMENTS, List.of(limitation));
    }

    private static void assertWhole(CaptureContribution captured) {
        assertThat(captured.completeness()).containsEntry(IssueContentSource.COMMENTS, SourceCompleteness.COMPLETE);
        assertThat(captured.captureLimitations()).isEmpty();
    }

    private Place place(IdentityProviderType tool) {
        var provider =
                providers.saveAndFlush(new IdentityProvider(tool, "https://" + UUID.randomUUID() + ".example.com"));
        return StoredWorkFixtures.place(fixtureRows, provider, "example/repo", 1L, "PRIVATE");
    }

    private Work child(Place place, int number, Work parent, boolean closed) {
        var child = StoredWorkFixtures.work(fixtureRows, place, false, number, "Child " + number, null);
        StoredWorkFixtures.change(
                fixtureRows,
                child,
                Map.of(
                        "parent_issue_id",
                        parent.id(),
                        "state",
                        place.gitHub() ? (closed ? "CLOSED" : "OPEN") : (closed ? "closed" : "opened")));
        return child;
    }

    private void count(Work issue, int comments) {
        StoredWorkFixtures.change(
                fixtureRows, issue, Map.of(issue.place().gitHub() ? "comments_count" : "user_notes_count", comments));
    }

    private JsonNode metadata(Work issue) {
        var files = capture(issue, IssueContentSource.CORE).files();
        return mapper.readTree(Objects.requireNonNull(files.get("context/metadata.json")));
    }

    private CaptureContribution capture(Work issue, SourceKind kind) {
        var metadata = mapper.createObjectNode()
                .put("issue_id", issue.id())
                .put("repository_id", issue.place().id());
        // The product captures an item in one transaction.
        return Objects.requireNonNull(transactions.execute(status -> source.capture(
                ScmCaptureFixtures.withVersion(
                        ScmCaptureFixtures.context(metadata, 1L, true), revisions.of(1L, issue.id())),
                Set.of(kind))));
    }
}
