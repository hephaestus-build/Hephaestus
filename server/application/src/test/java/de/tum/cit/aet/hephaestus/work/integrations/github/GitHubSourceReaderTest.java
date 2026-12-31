package de.tum.cit.aet.hephaestus.work.integrations.github;

import static de.tum.cit.aet.hephaestus.work.scm.domain.capture.PullRequestContentSource.DIFF;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.people.People;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.CitationSide;
import de.tum.cit.aet.hephaestus.work.evidence.SourceAdmissions;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureContribution;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CitableText;
import de.tum.cit.aet.hephaestus.work.integrations.github.issue.GitHubWork;
import de.tum.cit.aet.hephaestus.work.integrations.scm.ChangeDiscussion;
import de.tum.cit.aet.hephaestus.work.integrations.scm.ChangeFiles;
import de.tum.cit.aet.hephaestus.work.integrations.scm.ChangeSections;
import de.tum.cit.aet.hephaestus.work.integrations.scm.IssueDetails;
import de.tum.cit.aet.hephaestus.work.integrations.scm.LinkedIssues;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.PullRequestContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.RepositoryTreeContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmSavedFiles;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.HeadCheckRuns;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredReview;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemSource;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.IntStream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

class GitHubSourceReaderTest extends BaseUnitTest {
    private static final PersonIdentity ALICE = new PersonIdentity(9, "22", null);
    private static final PersonIdentity BOB = new PersonIdentity(9, "23", null);
    private static final PersonIdentity CAROL = new PersonIdentity(9, "24", null);
    private final GitHubActivity activity = mock();
    private final PersonIdentityResolver identities = mock();
    private final People people = mock();
    private final JsonMapper mapper = JsonMapper.builder().build();
    private final ScmItemService items = mock();
    private static final LinkedIssues.Linked NO_ISSUES = new LinkedIssues.Linked(
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of(),
            List.of("Issues that GitHub links to this change and that Hephaestus has not read"),
            List.of(),
            true);
    private final GitHubClosingInventory inventory = mock();
    private final ScmSavedFiles savedFiles = mock();
    private final GitHubSourceReader reader = new GitHubSourceReader(
            activity, identities, people, mapper, items, savedFiles, inventory, new ChangeSections(items, mapper));

    @Test
    void refusesOtherWorkspacesAndUnprovenAudiencesBeforeLookingUpTheItem() {
        var item = new ItemRef(1, 2, ScmItemEvents.ISSUE, 3L, 4L, 5L, "GITHUB");
        for (var access : List.of(
                new SourceOperations.Access(2, 7, "review", "1", 1, "PERSONAL"),
                new SourceOperations.Access(1, 0, "review", "1", 1, "PERSONAL"),
                new SourceOperations.Access(1, 0, "review", "1", 1, "OPERATIONAL"),
                new SourceOperations.Access(1, 7, "review", "1", 1, "BOARD"))) {
            assertThat(reader.authorize(access, item, "version")).isEmpty();
            assertThat(reader.standing(access, item)).isEmpty();
        }
        verifyNoInteractions(activity);
    }

    @Test
    void readsTheFilesOfASavedCaseAtItsOwnCommitAndThoseOfAReviewAtItsPin() {
        var item = new ItemRef(1, 2, ScmItemEvents.PULL_REQUEST, 3L, 4L, 5L, "GITHUB");
        var head = "b".repeat(40);
        var version = new ItemVersion(
                ScmVersion.pullRequest("a".repeat(40), head, "Title", null).value(), null);
        var tree = new SourceOperations.Tree(RepositoryTreeContentSource.KIND, head);
        SourceOperations.Files saved = mock();
        when(savedFiles.at(item, head)).thenReturn(saved);

        assertThat(reader.files(
                        new SourceOperations.Access(1, 7, "calibration", "1", 1, "OPERATIONAL"),
                        item,
                        version.value(),
                        tree))
                .contains(saved);
        verify(items, never()).pin(any(), any());

        var pinned = new ItemSnapshot(item, version, null, Map.of(), List.of(), mock());
        SourceOperations.Files reviewed = mock();
        when(items.pin(item, version)).thenReturn(pinned);
        when(items.reviewedFiles(pinned)).thenReturn(reviewed);
        assertThat(reader.files(
                        new SourceOperations.Access(1, 7, "run", "1", 1, "OPERATIONAL"), item, version.value(), tree))
                .contains(reviewed);
    }

    @Test
    void namesAWriterWhoHasNoAccount() {
        var access = new SourceOperations.Access(1, 7, "review", "1", 1, "PERSONAL");
        var item = new ItemRef(1, 2, ScmItemEvents.ISSUE, 3L, 4L, 5L, "GITHUB");
        var version = new ItemVersion("version", null);
        var writer = new PersonIdentity(9, "42", null);
        var ticket =
                new GitHubActivity.Ticket(4L, 1, "Title", null, GitHubWork.State.OPEN, null, null, List.of(), null);
        var current = new GitHubActivity.Snapshot(
                new GitHubActivity.Origin(1, 5, 3, "example/repo", "main"),
                version,
                new GitHubActivity.Tracked(
                        ticket, new IssueDetails.Read(null, null, new IssueProgress(null, null, null), null)),
                new RepositoryReadAccess.Grant(Instant.MAX, "grant"),
                "epoch",
                Set.of(writer),
                List.of(),
                Set.of(),
                null,
                null);
        when(activity.read(item, version, 7, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .thenReturn(Optional.of(current));
        when(identities.accountFor(writer)).thenReturn(Optional.empty());
        when(people.findAll(Set.of(7L)))
                .thenReturn(Map.of(7L, new People.AccountView(7, Account.Status.ACTIVE, "Reader", null, null, true)));

        var proof = reader.authorize(access, item, "version").orElseThrow();

        assertThat(proof.accounts()).containsExactly(7L);
        assertThat(proof.dependencies()).contains(SourceDependencies.writer(writer));
        assertThat(reader.authorize(
                        new SourceOperations.Access(1, 7, "run", "trial", 1, "OPERATIONAL"), item, "version"))
                .contains(proof);
    }

    @Test
    void preservesTheSubmittedRevisionWithoutDatingTheDismissal() {
        var submitted = Instant.parse("2026-01-02T03:04:05Z");
        var review = new GitHubActivity.Submitted(new ChangeDiscussion.Decision(
                11,
                "alice",
                22,
                false,
                true,
                submitted,
                "b".repeat(40),
                StoredReview.State.APPROVED,
                true,
                "Reviewed",
                ALICE));
        var snapshot = new GitHubActivity.Snapshot(
                new GitHubActivity.Origin(1, 2, 3, "example/repo", "main"),
                new ItemVersion("revision", null),
                review,
                new RepositoryReadAccess.Grant(submitted.plusSeconds(60), "grant"),
                "epoch",
                Set.of(),
                List.of(),
                Set.of(),
                null,
                null);
        var section = reader.sections(snapshot).getFirst();
        assertThat(section.scope()).isEqualTo("decisions");
        assertThat(section.status()).isEqualTo("partial");
        assertThat(section.omissions()).containsExactly("INCOMPLETE");
        var entry = section.entries().getFirst();
        assertThat(entry.side()).isNull();
        assertThat(entry.path()).isEqualTo("item/decisions.json");
        var decision = mapper.readTree(entry.text()).path("decisions").get(0);
        assertThat(decision.path("dismissed").asBoolean()).isTrue();
        assertThat(decision.path("commitId").asString()).isEqualTo("b".repeat(40));
        assertThat(decision.has("dismissedAt")).isFalse();
    }

    @Test
    void readsTheWholeDiscussionAndNamesWhatIsMissing() {
        var head = "b".repeat(40);
        var at = Instant.parse("2026-01-02T03:04:05Z");
        var general = new ChangeDiscussion.Comment(
                1, "alice", null, at.plusSeconds(1), null, "Why not reuse the reader?", ALICE);
        var inline = new ChangeDiscussion.Inline(
                1,
                "bob",
                true,
                at,
                null,
                "This can return null.",
                "thread-a",
                ChangeDiscussion.Resolution.RESOLVED,
                at.plusSeconds(2),
                false,
                new ChangeDiscussion.Position("src/A.java", head, null, 7, null, null),
                null,
                BOB);
        var checks = new HeadCheckRuns(
                head,
                List.of(
                        new HeadCheckRuns.Run("Unit tests", null, "success", true, null, at, at),
                        new HeadCheckRuns.Run("Route tests", null, "in_progress", false, null, at, null)),
                false,
                at,
                null);

        var whole = reader.sections(pull(head, checks, List.of(inline), List.of(general), ChangeDiscussion.Gaps.NONE));

        var discussion = section(whole, "discussion");
        assertThat(discussion.status()).isEqualTo("complete");
        assertThat(discussion.entries())
                .extracting(SourceOperations.Entry::path)
                .containsExactly("item/comments/1.json", "item/general-comments/1.json");
        var decisions = section(whole, "decisions");
        assertThat(decisions.status()).isEqualTo("complete");
        var thread = mapper.readTree(decisions.entries().getFirst().text());
        assertThat(thread.path("resolution").asString()).isEqualTo("RESOLVED");
        assertThat(thread.at("/position/path").asString()).isEqualTo("src/A.java");
        assertThat(thread.at("/position/line").asInt()).isEqualTo(7);
        assertThat(thread.at("/comments/0/body").asString()).isEqualTo("This can return null.");
        var tests = section(whole, "tests");
        assertThat(tests.status()).isEqualTo("partial");
        assertThat(tests.omissions())
                .containsExactly("The result of the check \"Route tests\", which has not finished");

        var gaps = new ChangeDiscussion.Gaps(List.of(), List.of("1 comment that Hephaestus may not read"));
        var partial = reader.sections(pull(head, null, List.of(inline), List.of(), gaps));
        assertThat(section(partial, "discussion").omissions()).isEqualTo(gaps.discussion());
        assertThat(section(partial, "decisions").status()).isEqualTo("complete");
        assertThat(section(partial, "tests").omissions()).containsExactly("The checks of commit " + head);
    }

    @Test
    void namesEachPersonWhoseWordsAreInAnEntryAndNeverInItsText() {
        var head = "b".repeat(40);
        var at = Instant.parse("2026-01-02T03:04:05Z");
        var first = new ChangeDiscussion.Inline(
                1, "alice", null, at, null, "Is this safe?", "thread-a", null, null, false, null, null, ALICE);
        var answer = new ChangeDiscussion.Inline(
                2, "bob", null, at.plusSeconds(1), null, "Yes.", "thread-a", null, null, false, null, null, BOB);
        var checks = new HeadCheckRuns(head, List.of(), true, at, null);

        var sections =
                reader.sections(pull(head, checks, List.of(first, answer), List.of(), ChangeDiscussion.Gaps.NONE));

        assertThat(section(sections, "decisions").entries().getFirst().writers())
                .containsExactly(ALICE, BOB);
        assertThat(section(sections, "discussion").entries())
                .extracting(SourceOperations.Entry::writers)
                .containsExactly(List.of(ALICE), List.of(BOB));
        // A check run names no person.
        assertThat(section(sections, "tests").entries().getFirst().writers()).isEmpty();
        assertThat(sections)
                .flatExtracting(SourceOperations.Section::entries)
                .extracting(SourceOperations.Entry::text)
                .noneMatch(text -> text.contains("writer") || text.contains("providerId"));
    }

    @Test
    void saysThatNoIssueIsLinkedOnlyAfterGitHubConfirmsIt() {
        var access = new SourceOperations.Access(1, 7, "review", "1", 1, "PERSONAL");
        var item = new ItemRef(1, 2, ScmItemEvents.PULL_REQUEST, 3L, 4L, 5L, "GITHUB");
        var read = pull("b".repeat(40), null, List.of(), List.of(), ChangeDiscussion.Gaps.NONE);
        var check = new GitHubActivity.ClosingCheck(mock(), "https://example.org/o/r/pull/1", Instant.EPOCH);
        var current = new GitHubActivity.Snapshot(
                read.origin(),
                read.version(),
                read.detail(),
                read.grant(),
                read.connectionEpoch(),
                Set.of(),
                List.of(),
                Set.of(),
                null,
                check);
        var pinned = new ItemSnapshot(item, read.version(), null, Map.of(), List.of(), mock());
        when(activity.read(item, read.version(), 7, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .thenReturn(Optional.of(current));

        var unconfirmed = section(reader.read(access, pinned), "issues");
        assertThat(unconfirmed.status()).isEqualTo("partial");
        assertThat(unconfirmed.omissions()).isEqualTo(NO_ISSUES.gaps());
        assertThat(SourceAdmissions.ofChange(IntegrationKind.GITHUB, List.of(unconfirmed)))
                .contains(List.of(unconfirmed));

        when(inventory.confirms(current.origin(), (GitHubActivity.Pull) current.detail(), check))
                .thenReturn(true);
        assertThat(reader.read(access, pinned))
                .filteredOn(section -> section.scope().equals("issues"))
                .singleElement()
                .satisfies(section -> {
                    assertThat(section.status()).isEqualTo("complete");
                    assertThat(SourceAdmissions.ofChange(IntegrationKind.GITHUB, List.of(section)))
                            .contains(List.of(section));
                    // A workflow reads the empty list. Without an entry it could not tell none from unknown.
                    assertThat(section.entries())
                            .singleElement()
                            .satisfies(entry -> assertThat(mapper.readTree(entry.text())
                                            .path("items")
                                            .isEmpty())
                                    .isTrue());
                });
    }

    @Test
    void namesTheNewestCommentsThatDoNotFit() {
        var at = Instant.parse("2026-01-02T03:04:05Z");
        var comments = IntStream.range(0, 300)
                .mapToObj(i -> new ChangeDiscussion.Comment(
                        i, "alice", null, at.plusSeconds(i), null, "a".repeat(60_000), ALICE))
                .toList();
        var section = section(
                reader.sections(pull("b".repeat(40), null, List.of(), comments, ChangeDiscussion.Gaps.NONE)),
                "discussion");
        assertThat(section.status()).isEqualTo("partial");
        int missing = comments.size() - section.entries().size();
        assertThat(missing).isPositive();
        assertThat(section.omissions())
                .containsExactly("The " + missing + " newest comments, beyond the size that one review reads");
    }

    @Test
    void saysThatAChangeMergedWhenTheEventOfTheMergeOnlySaysClosed() {
        var at = Instant.parse("2026-01-02T03:04:05Z");
        var merged = recordOf(at, true);
        assertThat(merged.path("state").asString()).isEqualTo("MERGED");
        assertThat(merged.path("mergedAt").asString()).isEqualTo(at.toString());
        var closed = recordOf(null, null);
        assertThat(closed.path("state").asString()).isEqualTo("CLOSED");
        assertThat(closed.has("mergedAt")).isFalse();
        assertThat(merged.path("mergedByAuthor").booleanValue()).isTrue();
        assertThat(recordOf(at, false).path("mergedByAuthor").booleanValue(true))
                .isFalse();
        assertThat(recordOf(at, null).path("mergedByAuthor").asString()).isEqualTo("unknown");
        assertThat(closed.has("mergedByAuthor")).isFalse();
    }

    private JsonNode recordOf(@Nullable Instant mergedAt, @Nullable Boolean mergedByAuthor) {
        var open = pull("b".repeat(40), null, List.of(), List.of(), ChangeDiscussion.Gaps.NONE);
        var pull = (GitHubActivity.Pull) open.detail();
        var ticket =
                new GitHubActivity.Ticket(4L, 1, "Title", null, GitHubWork.State.CLOSED, null, null, List.of(), null);
        var closed = new GitHubActivity.Pull(
                ticket,
                pull.base(),
                pull.head(),
                null,
                null,
                false,
                mergedAt,
                mergedByAuthor,
                null,
                null,
                null,
                pull.said(),
                pull.issues());
        var current = new GitHubActivity.Snapshot(
                open.origin(),
                open.version(),
                closed,
                open.grant(),
                open.connectionEpoch(),
                Set.of(),
                List.of(),
                Set.of(),
                null,
                null);
        return mapper.readTree(
                section(reader.sections(current), "record").entries().getFirst().text());
    }

    private static ChangeSections.Place place(GitHubActivity.Snapshot current) {
        return new ChangeSections.Place(
                current.connectionEpoch(), current.grant().dependency(), current.version());
    }

    private static SourceOperations.Section section(List<SourceOperations.Section> sections, String scope) {
        return sections.stream()
                .filter(section -> section.scope().equals(scope))
                .findFirst()
                .orElseThrow();
    }

    private static GitHubActivity.Snapshot pull(
            String head,
            @Nullable HeadCheckRuns checks,
            List<ChangeDiscussion.Inline> inline,
            List<ChangeDiscussion.Comment> comments,
            ChangeDiscussion.Gaps gaps) {
        var ticket =
                new GitHubActivity.Ticket(4L, 1, "Title", null, GitHubWork.State.OPEN, null, null, List.of(), null);
        return new GitHubActivity.Snapshot(
                new GitHubActivity.Origin(1, 5, 3, "example/repo", "main"),
                new ItemVersion("revision", null),
                new GitHubActivity.Pull(
                        ticket,
                        "a".repeat(40),
                        head,
                        null,
                        null,
                        false,
                        null,
                        null,
                        null,
                        null,
                        checks,
                        new ChangeDiscussion.Said(List.of(), inline, comments, gaps, List.of()),
                        NO_ISSUES),
                new RepositoryReadAccess.Grant(Instant.MAX, "grant"),
                "epoch",
                Set.of(),
                List.of(),
                Set.of(),
                null,
                null);
    }

    @Test
    void splitsTheCapturedPatchAtFileBoundariesAndKeepsTheMergeBaseAndOriginalBytes() {
        var access = new SourceOperations.Access(1, 7, "review", "1", 1, "PERSONAL");
        var item = new ItemRef(1, 2, ScmItemEvents.PULL_REQUEST, 3L, 4L, 5L, "GITHUB");
        String base = "a".repeat(40);
        String head = "b".repeat(40);
        String target = "c".repeat(40);
        var version = ScmVersion.pullRequest(target, head, "Title", null);
        var pinned = new ItemSnapshot(item, version, null, Map.of(), List.of(), mock());
        var ticket =
                new GitHubActivity.Ticket(4L, 1, "Title", null, GitHubWork.State.OPEN, null, null, List.of(), null);
        var pull = new GitHubActivity.Pull(
                ticket,
                target,
                head,
                null,
                null,
                false,
                null,
                null,
                null,
                null,
                null,
                ChangeDiscussion.Said.NOTHING,
                NO_ISSUES);
        var current = new GitHubActivity.Snapshot(
                new GitHubActivity.Origin(1, 5, 3, "example/repo", "main"),
                version,
                pull,
                new RepositoryReadAccess.Grant(Instant.MAX, "grant"),
                "epoch",
                Set.of(),
                List.of(ALICE),
                Set.of(),
                List.of(CAROL),
                null);
        when(activity.read(item, version, 7, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .thenReturn(Optional.of(current));
        String first = "diff --git a/src/A b/src/A\n--- a/src/A\n+++ b/src/A\n@@ -1 +1 @@\n-old\n+  new\n";
        String last = "diff --git a/B b/B\ndeleted file mode 100644\n--- a/B\n+++ /dev/null\n@@ -1 +0,0 @@\n-gone\n";
        byte[] file = "  new\n".getBytes(StandardCharsets.UTF_8);
        var change = mapper.writeValueAsBytes(Map.of(
                "base_sha", base, "head_sha", head, "changed_paths", List.of("src/A", "B"), "diff", first + last));
        var capture = new CaptureContribution(
                Map.of(PullRequestContentSource.CHANGE_FILE, change, "staged", file),
                Map.of(DIFF, SourceCompleteness.COMPLETE),
                Map.of(DIFF, target + ":" + head),
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                null,
                Map.of(),
                List.of(),
                List.of(),
                List.of(new CitableText(
                        DIFF.value(), "src/A", CitationSide.NEW, head, "staged", ScmVersion.contentHash(file))));
        when(items.captureChange(pinned, ItemSource.recordRequest(DIFF, null))).thenReturn(capture);
        var sections = reader.read(access, pinned);
        var record = sections.getFirst();
        assertThat(record.scope()).isEqualTo("record");
        assertThat(record.status()).isEqualTo("complete");
        assertThat(record.entries()).hasSize(1);
        assertThat(record.entries().getFirst().text()).contains("Title", target, head, "example/repo");
        assertThat(sections)
                .noneMatch(section ->
                        section.scope().equals("issues") && section.status().equals("complete"));
        var patches = sections.stream()
                .filter(s -> s.scope().equals("change"))
                .findFirst()
                .orElseThrow();
        assertThat(patches.status()).isEqualTo("complete");
        assertThat(patches.entries()).extracting(SourceOperations.Entry::text).containsExactly(first, last);
        assertThat(patches.entries())
                .extracting(SourceOperations.Entry::revision)
                .containsExactly(head, base);
        assertThat(patches.entries())
                .extracting(SourceOperations.Entry::side)
                .containsExactly(CitationSide.NEW, CitationSide.OLD);
        assertThat(patches.entries()).extracting(SourceOperations.Entry::base).containsOnly(base);
        assertThat(record.entries().getFirst().writers()).containsExactly(ALICE);
        assertThat(patches.entries())
                .extracting(SourceOperations.Entry::writers)
                .containsOnly(List.of(CAROL));
        assertThat(sections.getLast().entries().getFirst().writers()).containsExactly(CAROL);
        var repository = sections.getLast();
        assertThat(repository.scope()).isEqualTo("repository");
        assertThat(repository.status()).isEqualTo("partial");
        assertThat(repository.entries().getFirst().text()).isEqualTo("  new\n");
        assertThat(repository.entries().getFirst().source())
                .isNotEqualTo(patches.entries().getFirst().source());
        var other = ScmVersion.pullRequest(target, "d".repeat(40), "Title", null);
        var moved = new GitHubActivity.Snapshot(
                current.origin(),
                other,
                pull,
                current.grant(),
                "epoch",
                Set.of(),
                List.of(),
                Set.of(),
                List.of(),
                null);
        assertThat(ChangeFiles.sections(place(moved), capture, mapper, List.of()))
                .extracting(SourceOperations.Section::status)
                .containsExactly("unavailable");
        var incomplete = new CaptureContribution(
                capture.files(),
                Map.of(DIFF, SourceCompleteness.PARTIAL),
                capture.immutableIdentities(),
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                Map.of(),
                null,
                Map.of(DIFF, List.of("CHANGED_FILE_NOT_CAPTURED")),
                List.of(),
                List.of(),
                capture.citableTexts());
        var partial = ChangeFiles.sections(place(current), incomplete, mapper, List.of())
                .getFirst();
        assertThat(partial.status()).isEqualTo("partial");
        assertThat(partial.omissions()).containsExactly("CHANGED_FILE_NOT_CAPTURED");
        file[0] = 0;
        assertThat(section(reader.read(access, pinned), "change").status()).isEqualTo("unavailable");
        file[0] = ' ';
        when(activity.readsRepository()).thenReturn(true);
        when(items.reviewedFiles(pinned)).thenReturn(mock());
        var whole = section(reader.read(access, pinned), "repository");
        assertThat(whole.status()).isEqualTo("complete");
        assertThat(whole.tree()).isEqualTo(new SourceOperations.Tree(RepositoryTreeContentSource.KIND, head));
        assertThat(whole.entries()).extracting(SourceOperations.Entry::path).containsExactly("src/A");
        when(items.reviewedFiles(pinned))
                .thenThrow(new ItemCaptureException(ItemCaptureCode.VERSION_UNAVAILABLE, "The mirror is gone"));
        var gone = section(reader.read(access, pinned), "repository");
        assertThat(gone.status()).isEqualTo("unavailable");
        assertThat(gone.omissions()).containsExactly("The repository at commit " + head);
    }

    @Test
    void confirmsOnlyTheSameWholeListOfTheSameVersion() {
        var ticket =
                new GitHubActivity.Ticket(4L, 1, "Title", null, GitHubWork.State.OPEN, null, null, List.of(), null);
        var pull = new GitHubActivity.Pull(
                ticket,
                "base",
                "head",
                null,
                null,
                false,
                null,
                null,
                null,
                null,
                null,
                ChangeDiscussion.Said.NOTHING,
                NO_ISSUES);
        var check = new GitHubActivity.ClosingCheck(mock(), "https://example.org/o/r/pull/1", Instant.EPOCH);
        String json = """
                {"number":1,"url":"https://example.org/o/r/pull/1","updatedAt":"1970-01-01T00:00:00Z",
                 "baseRefOid":"base","headRefOid":"head","closingIssuesReferences":{"totalCount":0,
                 "nodes":[],"pageInfo":{"hasNextPage":false}}}
                """;
        assertThat(GitHubClosingInventory.matches(mapper.readTree(json), "o/r", pull, Set.of(), check))
                .isTrue();
        String two = json.replace(":0,", ":2,").replace("[]", """
                        [{"number":12,"repository":{"nameWithOwner":"O/r"}},
                         {"number":13,"repository":{"nameWithOwner":"o/r"}}]""");
        assertThat(GitHubClosingInventory.matches(mapper.readTree(two), "o/r", pull, Set.of(12, 13), check))
                .isTrue();
        // The record lacks an issue, has one too many, or has another one.
        for (var closing : List.of(Set.<Integer>of(), Set.of(12), Set.of(12, 13, 14), Set.of(12, 14)))
            assertThat(GitHubClosingInventory.matches(mapper.readTree(two), "o/r", pull, closing, check))
                    .isFalse();
        for (String invalid : List.of(
                two.replace("O/r", "o/other"),
                two.replace("nameWithOwner", "absent"),
                two.replace("false", "true"),
                two.replace("\"number\":13", "\"number\":12")))
            assertThat(GitHubClosingInventory.matches(mapper.readTree(invalid), "o/r", pull, Set.of(12, 13), check))
                    .isFalse();
        for (String invalid : List.of(
                json.replace("headRefOid", "unknown"),
                json.replace("baseRefOid", "unknown"),
                json.replace("pull/1", "pull/2"),
                json.replace("1970", "1971"),
                json.replace("1970", "invalid"),
                json.replace("number", "missing"),
                json.replace("totalCount", "missing"),
                json.replace(":0,", ":1,"),
                json.replace("[]", "[{}]"),
                json.replace("nodes", "absent"),
                json.replace("false", "true"),
                json.replace("pageInfo", "missing"))) {
            assertThat(GitHubClosingInventory.matches(mapper.readTree(invalid), "o/r", pull, Set.of(), check))
                    .isFalse();
        }
    }
}
