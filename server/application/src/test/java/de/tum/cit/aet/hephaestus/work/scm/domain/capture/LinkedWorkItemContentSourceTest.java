package de.tum.cit.aet.hephaestus.work.scm.domain.capture;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Level;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.logging.LogCapture;
import de.tum.cit.aet.hephaestus.reviews.handler.EvidenceSnapshotFixtures;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.CapturedSource;
import de.tum.cit.aet.hephaestus.work.evidence.SourceAbsenceReason;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCapture;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureFacts;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCaptureState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceCompleteness;
import de.tum.cit.aet.hephaestus.work.evidence.SourceContentState;
import de.tum.cit.aet.hephaestus.work.evidence.SourceFingerprint;
import de.tum.cit.aet.hephaestus.work.evidence.SourceKind;
import de.tum.cit.aet.hephaestus.work.evidence.UnreadIssue;
import de.tum.cit.aet.hephaestus.work.evidence.capture.LeftOutWords;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmCaptureConsent;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.work.scm.domain.label.Label;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.repository.Repository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.GitRepositoryManager.CommitSignature;
import de.tum.cit.aet.hephaestus.work.scm.domain.workdir.RepositoryKey;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitor;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryMonitors;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;
import tools.jackson.core.exc.StreamWriteException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

class LinkedWorkItemContentSourceTest extends BaseUnitTest {

    private static final long REPO_ID = 123L;
    private static final long PR_ID = 456L;
    private static final RepositoryKey KEY = new RepositoryKey(99L, REPO_ID);
    private static final String HEAD = "b".repeat(40);
    private static final String BASE = "a".repeat(40);
    private static final SourceKind KIND = new SourceKind("scm.linked-work-items");

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Mock
    private PullRequestRepository pullRequestRepository;

    @Mock
    private IssueRepository issueRepository;

    @Mock
    private GitRepositoryManager gitRepositoryManager;

    @Mock
    private ReviewRepositoryPreparer repositoryPreparer;

    private final ScmCaptureConsent consent = mock(ScmCaptureConsent.class);

    @Mock
    private RepositoryMonitors monitors;

    private LinkedWorkItemContentSource provider;

    @BeforeEach
    void setUp() {
        provider = new LinkedWorkItemContentSource(
                objectMapper,
                pullRequestRepository,
                issueRepository,
                gitRepositoryManager,
                repositoryPreparer,
                consent,
                monitors);
        lenient()
                .when(repositoryPreparer.prepare(any()))
                .thenReturn(new ReviewRepositoryPreparer.PreparedReview(KEY, HEAD, BASE));
        lenient().when(repositoryPreparer.authorize(any())).thenReturn(KEY);
        // Git disabled by default; the commit-message scan must no-op. Individual tests enable it.
        lenient().when(gitRepositoryManager.isEnabled()).thenReturn(false);
    }

    private ObjectNode sampleMetadata() {
        ObjectNode metadata = objectMapper.createObjectNode();
        metadata.put("repository_id", REPO_ID);
        metadata.put("pull_request_id", PR_ID);
        metadata.put("source_branch", "feature/auth-fix");
        metadata.put("target_branch", "main");
        metadata.put("base_ref_oid", BASE);
        metadata.put("commit_sha", HEAD);
        return metadata;
    }

    private ScmCaptureContext request(ObjectNode metadata) {
        return ScmCaptureFixtures.context(metadata, KEY.workspaceId(), false);
    }

    @Test
    void shouldKeepTheWorkspaceDecisionOutOfTheFileAndFingerprint() {
        pullRequestWithBody("See Team/Api#42. Fixes https://scm.example/team/api/issues/42. "
                + "See https://scm.example/OWNER/repo/issues/12. <!-- hidden/docs#5 --> "
                + "Ignore https://elsewhere.example/owner/repo/issues/13.");
        commitMessages("Closes group/docs#4");
        when(monitors.ofSource(KEY.workspaceId(), ScmCaptureFixtures.CONNECTION_ID))
                .thenReturn(List.of())
                .thenReturn(List.of(new RepositoryMonitor(
                        1L,
                        KEY.workspaceId(),
                        ScmCaptureFixtures.CONNECTION_ID,
                        1L,
                        "TEAM/API",
                        List.of(),
                        null,
                        null,
                        null,
                        false,
                        false)));
        try (var logs = new LogCapture(LinkedWorkItemContentSource.class, Level.DEBUG)) {
            var first = provider.capture(request(sampleMetadata()), Set.of(KIND));
            var second = provider.capture(request(sampleMetadata()), Set.of(KIND));
            assertThat(logs.messagesAtLeast(Level.DEBUG))
                    .isNotEmpty()
                    .allSatisfy(line ->
                            assertThat(line).doesNotContain("team/api", "group/docs", "NOT_OPENED", "NO_ACCESS"));
            var file = LinkedWorkItemContentSource.OUTPUT_FILE;
            var json = objectMapper.readTree(first.files().get(file));
            assertThat(json.path("unresolvedReferences").toString()).isEqualTo("[12]");
            assertThat(json.path("otherRepositories")).isEqualTo(objectMapper.readTree("""
                [{"reference":"team/api#42","closing":true},{"reference":"group/docs#4","closing":true}]
                """));
            assertThat(second.files().get(file)).isEqualTo(first.files().get(file));
            assertThat(SourceFingerprint.of(objectMapper, KIND, first))
                    .isEqualTo(SourceFingerprint.of(objectMapper, KIND, second));
            var state = second.stateFor(KIND, Instant.EPOCH);
            assertThat(objectMapper.writeValueAsString(state)).doesNotContain("NOT_OPENED", "NO_ACCESS", "team/api");
            assertThat(state)
                    .isInstanceOfSatisfying(
                            SourceCaptureState.Available.class,
                            available -> assertThat(available.facts().unreadIssues())
                                    .containsExactly(
                                            new UnreadIssue("team/api#42", UnreadIssue.Reason.NOT_OPENED),
                                            new UnreadIssue("group/docs#4", UnreadIssue.Reason.NO_ACCESS)));
        }
    }

    @Test
    void shouldIgnoreFragmentsAndCodeWithoutHidingLocalNumbers() {
        pullRequestWithBody("""
            <!-- hint --> Closes org/lib#7
            C#12 PR#3 api#1 docs/setup.md#1-install [page](docs/setup.md#1)
            `team/api#2` and `Closes #4`
            ```
            Fixes group/docs#3
            ```
            Escape `<!--`. Closes #5. Closes team/docs#7
            <!-- Closes org/docs#9
            """);
        var metadata = sampleMetadata();
        metadata.put("repository_full_name", "group/sub/web");
        var capture = provider.capture(
                ScmCaptureFixtures.context(metadata, KEY.workspaceId(), false, IntegrationKind.GITLAB), Set.of(KIND));
        var json = objectMapper.readTree(capture.files().get(LinkedWorkItemContentSource.OUTPUT_FILE));
        assertThat(json.path("unresolvedReferences").toString()).isEqualTo("[4,5]");
        assertThat(json.path("otherRepositories")).isEqualTo(objectMapper.readTree("""
            [{"reference":"org/lib#7","closing":true},{"reference":"team/docs#7","closing":true},{"reference":"org/docs#9","closing":true}]
            """));
    }

    @Test
    void shouldKeepEachOccurrenceAndMatchOnlyThePinnedRepository() throws Exception {
        var pr = new PullRequest();
        pr.setTitle("Fix #7");
        String body =
                "<!-- #7 --> See #7 and #7. See group/sub/api#7 and [this](https://scm.example/owner/repo/-/issues/7). "
                        + "Compare https://other.example/owner/repo/issues/7 and #99.";
        pr.setBody(body);
        when(pullRequestRepository.findById(PR_ID)).thenReturn(Optional.of(pr));
        when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, 7)).thenReturn(Optional.of(issue(7, "Title", "")));
        commitMessages("Fixes #7");
        var metadata = sampleMetadata().put("source_branch", "feature/7-fix");

        var root = payload(metadata);
        var refs = root.path("references");
        assertThat(refs).hasSize(8);
        assertThat(root.at("/workItems/0/local").asBoolean()).isTrue();
        assertThat(refs.valueStream().map(ref -> ref.path("field").asString()))
                .doesNotContain("message")
                .contains("title", "body", "source_branch");
        assertThat(refs.valueStream()
                        .filter(ref -> ref.path("field").asString().equals("body"))
                        .map(ref -> body.substring(
                                ref.path("start").asInt(), ref.path("end").asInt())))
                .containsExactlyInAnyOrder(
                        "#7",
                        "#7",
                        "group/sub/api#7",
                        "https://scm.example/owner/repo/-/issues/7",
                        "https://other.example/owner/repo/issues/7",
                        "#99");
        assertThat(refs.valueStream().filter(ref -> !ref.path("local").asBoolean()))
                .hasSize(2);
        assertThat(root.path("unresolvedReferences").toString()).isEqualTo("[99]");
    }

    @Test
    void shouldLocateMarkdownDestinationsAcrossLinesAndInDefinitions() throws Exception {
        String body = "See [issue][ticket] and [another](\nhttps://scm.example/owner/repo/issues/9?x=1&amp;y=2)."
                + "\n\n[ticket]: https://scm.example/owner/repo/issues/7"
                + "\n[unused]: https://scm.example/owner/repo/issues/10";
        pullRequestWithBody(body);
        var root = payload(sampleMetadata());
        assertThat(numbers(root.path("unresolvedReferences"))).containsExactlyInAnyOrder(7, 9);
        assertThat(root.path("references")
                        .valueStream()
                        .map(ref -> body.substring(
                                ref.path("start").asInt(), ref.path("end").asInt())))
                .containsExactlyInAnyOrder(
                        "https://scm.example/owner/repo/issues/7", "https://scm.example/owner/repo/issues/9");
    }

    @Test
    void shouldSkipReferencesWhenTheChangeAuthorsWordsAreLeftOut() {
        var author = new User();
        author.setId(41L);
        var change = new PullRequest();
        change.setAuthor(author);
        change.setTitle("Fix #12");
        change.setBody("Also team/docs#5");
        when(pullRequestRepository.findById(PR_ID)).thenReturn(Optional.of(change));

        var capture = provider.capture(ScmCaptureFixtures.leavingOut(request(sampleMetadata()), 41L), Set.of(KIND));
        var root = objectMapper.readTree(capture.files().get(LinkedWorkItemContentSource.OUTPUT_FILE));
        assertThat(root.propertyNames()).doesNotContain("references", "otherRepositories");
        assertThat(root.path("unresolvedReferences")).isEmpty();
    }

    @Test
    void shouldResolveGitLabPathsAndBoundTheList() {
        var metadata = sampleMetadata();
        metadata.put("repository_full_name", "group/sub/web");
        var body = new StringBuilder("Fixes api#1, group/sub/api#1, !23, https://scm.example/group/sub/web/-/issues/7, "
                + "https://scm.example/group/sub/tools/-/work_items/9");
        for (int n = 1; n <= 19; n++) body.append(" group/docs#").append(n);
        pullRequestWithBody(body.toString());
        var context = ScmCaptureFixtures.context(metadata, KEY.workspaceId(), false, IntegrationKind.GITLAB);
        var capture = provider.capture(context, Set.of(KIND));
        var json = objectMapper.readTree(capture.files().get(LinkedWorkItemContentSource.OUTPUT_FILE));
        assertThat(json.path("unresolvedReferences").toString()).isEqualTo("[7]");
        assertThat(json.path("otherRepositories").size()).isEqualTo(20);
        assertThat(json.path("otherRepositories").path(0).path("reference").asString())
                .isEqualTo("group/sub/api#1");
        assertThat(json.path("otherRepositories").path(1).path("reference").asString())
                .isEqualTo("group/sub/tools#9");
        assertThat(json.path("otherRepositoriesOmitted").asInt()).isOne();
    }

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
        return issue;
    }

    @Test
    void shouldLeaveOutOnlyTheTextOfALinkedIssueWhoseAuthorRefuses() throws Exception {
        var author = new User();
        var contributor = new ScmCaptureConsent.Contributor(
                new PersonIdentity(1L, "22", null), new PersonCopyIdentity("GITHUB", "https://github.com", "22", null));
        Issue refused = issue(18, "Acceptance criteria", "Confirm the repair.");
        refused.setAuthor(author);
        Issue kept = issue(19, "Release check", "Verify the release.");
        when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, 18)).thenReturn(Optional.of(refused));
        when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, 19)).thenReturn(Optional.of(kept));
        when(consent.contributorsFor(List.of(author))).thenReturn(user -> contributor);
        when(consent.admits(contributor)).thenReturn(false);
        pullRequestWithBody("See #18 and #19.");

        var captured = provider.capture(request(sampleMetadata()), Set.of(KIND));

        var root = objectMapper.readTree(captured.files().get(LinkedWorkItemContentSource.OUTPUT_FILE));
        JsonNode items = root.path("workItems");
        assertThat(root.at("/workItems/0/local").asBoolean()).isTrue();
        assertThat(items.get(0).path("title").asString()).isEqualTo(LeftOutWords.MARKER);
        assertThat(items.get(0).path("body").asString()).isEqualTo(LeftOutWords.MARKER);
        assertThat(items.get(0).propertyNames()).doesNotContain("url", "createdAt", "closedAt");
        assertThat(items.get(1).path("title").asString()).isEqualTo("Release check");
        assertThat(captured.files().values())
                .allSatisfy(file -> assertThat(new String(file, StandardCharsets.UTF_8))
                        .doesNotContain("Acceptance criteria", "Confirm the repair."));
        assertThat(captured.captureLimitations())
                .containsEntry(KIND, List.of(LinkedWorkItemContentSource.NOT_PROVEN_COMPLETE, LeftOutWords.LIMITATION));
        assertThat(captured.stateFor(KIND, Instant.now()))
                .isInstanceOfSatisfying(
                        SourceCaptureState.Available.class,
                        state -> assertThat(state.readsAsComplete()).isFalse());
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
        assertThat(LinkedWorkItemContentSource.currentClosingMaterialVersion(pr, List.of(linked)))
                .isPresent();
        linked.setDeletedAt(Instant.now());
        assertThat(LinkedWorkItemContentSource.currentClosingMaterialVersion(pr, List.of(linked)))
                .isEmpty();
    }

    @Test
    void comparesOnlyTheCapturedProviderClosingIssueFilesAndTreatsMissingEvidenceAsUnknown() {
        Issue first = issue(18, "Acceptance criteria", "- [x] Confirm repair");
        Issue second = issue(19, "Release check", "- [x] Verify release");
        var captured = closingManifest(List.of(first, second));

        assertThat(LinkedWorkItemContentSource.capturedClosingMaterialMatches(
                        captured, REPO_ID, List.of(second, first)))
                .contains(true);
        second.setBody("- [ ] Verify release");
        assertThat(LinkedWorkItemContentSource.capturedClosingMaterialMatches(
                        captured, REPO_ID, List.of(first, second)))
                .contains(false);
        second.setBody("- [x] Verify release");
        assertThat(LinkedWorkItemContentSource.capturedClosingMaterialMatches(
                        closingManifest(List.of(first)), REPO_ID, List.of(first, second)))
                .isEmpty();
        first.setDeletedAt(Instant.now());
        assertThat(LinkedWorkItemContentSource.capturedClosingMaterialMatches(
                        captured, REPO_ID, List.of(first, second)))
                .isEmpty();
    }

    private static List<SourceCapture> closingManifest(List<Issue> issues) {
        var capturedAt = Instant.parse("2026-09-01T00:00:00Z");
        List<SourceCapture> sources = new ArrayList<>();
        sources.add(new SourceCapture(
                KIND,
                new SourceCaptureState.Available(
                        SourceContentState.NON_EMPTY,
                        SourceCompleteness.PARTIAL,
                        new SourceCaptureFacts(capturedAt, null, null, null)),
                EvidenceSnapshotFixtures.citation(KIND),
                issues.stream()
                        .map(issue -> new CapturedSource(
                                LinkedWorkItemContentSource.ITEMS_PREFIX + issue.getNumber() + ".md",
                                "text/markdown",
                                ScmVersion.contentHash(LinkedWorkItemContentSource.asText(issue)),
                                LinkedWorkItemContentSource.asText(issue).length))
                        .toList()));
        return List.copyOf(sources);
    }

    private void pullRequestWithBody(String body) {
        var pr = new PullRequest();
        pr.setBody(body);
        pr.setHeadRefName("feature/auth-fix");
        when(pullRequestRepository.findById(PR_ID)).thenReturn(Optional.of(pr));
    }

    private void commitMessages(String... messages) {
        when(gitRepositoryManager.isEnabled()).thenReturn(true);
        doAnswer(invocation -> {
                    Consumer<CommitSignature> consumer = invocation.getArgument(3);
                    for (String message : messages) consumer.accept(new CommitSignature(HEAD, "", "", message));
                    return null;
                })
                .when(gitRepositoryManager)
                .forEachCommitSignature(eq(KEY), eq(BASE), eq(HEAD), any());
    }

    private JsonNode payload(ObjectNode metadata) throws Exception {
        var captured = provider.capture(request(metadata), Set.of(KIND));
        assertThat(captured.files()).containsKey(LinkedWorkItemContentSource.OUTPUT_FILE);
        return objectMapper.readTree(captured.files().get(LinkedWorkItemContentSource.OUTPUT_FILE));
    }

    private record Rollup(long total, long completed) implements IssueRepository.ChildRollup {
        @Override
        public long getTotal() {
            return total;
        }

        @Override
        public long getCompleted() {
            return completed;
        }
    }

    private static List<Integer> numbers(JsonNode array) {
        return array.valueStream().map(JsonNode::asInt).toList();
    }

    private static List<Integer> itemNumbers(JsonNode root) {
        return root.get("workItems")
                .valueStream()
                .map(item -> item.get("number").asInt())
                .toList();
    }

    @Nested
    class Payload {

        @Test
        void shouldWriteWhatTheRepositoryKnowsAboutEachReferencedIssue() throws Exception {
            pullRequestWithBody("This MR is part of the auth epic.\n\nCloses #42");
            Label backend = new Label();
            backend.setName("backend");
            Issue linked = issue(42, "Add token refresh", "Acceptance criteria: the session must refresh silently.");
            linked.setLabels(Set.of(backend));
            linked.setSubIssuesTotal(3);
            linked.setSubIssuesCompleted(1);
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, 42)).thenReturn(Optional.of(linked));

            JsonNode root = payload(sampleMetadata());

            assertThat(root.propertyNames())
                    .containsExactlyInAnyOrder("workItems", "unresolvedReferences", "truncated", "references");
            JsonNode items = root.get("workItems");
            assertThat(items).hasSize(1);
            JsonNode item = items.get(0);
            assertThat(item.propertyNames())
                    .containsExactlyInAnyOrder(
                            "number",
                            "local",
                            "how",
                            "title",
                            "state",
                            "url",
                            "body",
                            "labels",
                            "subIssuesTotal",
                            "subIssuesCompleted",
                            "subIssuesSource",
                            "path");
            assertThat(item.get("number").asInt()).isEqualTo(42);
            assertThat(item.get("how").asString()).isEqualTo("mentions");
            assertThat(item.get("title").asString()).isEqualTo("Add token refresh");
            assertThat(item.get("state").asString()).isEqualTo("OPEN");
            assertThat(item.get("url").asString()).isEqualTo("https://example.com/issues/42");
            assertThat(item.get("body").asString())
                    .isEqualTo("Acceptance criteria: the session must refresh silently.");
            assertThat(item.get("labels").get(0).asString()).isEqualTo("backend");
            assertThat(item.get("subIssuesTotal").asInt()).isEqualTo(3);
            assertThat(item.get("subIssuesCompleted").asInt()).isEqualTo(1);
            assertThat(item.get("subIssuesSource").asString()).isEqualTo("provider");
            assertThat(root.get("unresolvedReferences")).isEmpty();
            assertThat(root.get("truncated").asBoolean()).isFalse();
        }

        @Test
        void shouldCountTheChildrenWhenTheProviderSyncedNoRollup() throws Exception {
            // GitLab links a child to its parent and never totals them; the record counts them
            // itself.
            pullRequestWithBody("Closes #42");
            Issue epic = issue(42, "Auth epic", "");
            epic.setId(4200L);
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, 42)).thenReturn(Optional.of(epic));
            when(issueRepository.countChildrenByParentIssueId(4200L, Issue.State.CLOSED))
                    .thenReturn(new Rollup(3, 1));

            JsonNode item = payload(sampleMetadata()).get("workItems").get(0);

            assertThat(item.get("subIssuesTotal").asInt()).isEqualTo(3);
            assertThat(item.get("subIssuesCompleted").asInt()).isEqualTo(1);
            assertThat(item.get("subIssuesSource").asString()).isEqualTo("children");
        }

        @Test
        void shouldWriteNoRollupWhenThereIsNeitherAProviderCountNorAChild() throws Exception {
            pullRequestWithBody("Closes #42");
            Issue plain = issue(42, "Standalone", "");
            plain.setId(4201L);
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, 42)).thenReturn(Optional.of(plain));
            when(issueRepository.countChildrenByParentIssueId(4201L, Issue.State.CLOSED))
                    .thenReturn(new Rollup(0, 0));

            JsonNode item = payload(sampleMetadata()).get("workItems").get(0);

            assertThat(item.has("subIssuesTotal")).isFalse();
            assertThat(item.has("subIssuesCompleted")).isFalse();
            assertThat(item.has("subIssuesSource")).isFalse();
        }

        @Test
        void shouldKeepAnOpenIssueOpenWhenAnOpenMergeRequestIsItsClosingCandidate() {
            var mr = new PullRequest();
            mr.setId(PR_ID);
            mr.setState(Issue.State.OPEN);
            mr.setMerged(false);
            mr.setTitle("#1: Add a short demo learner introduction");
            mr.setBody("Closes #1");
            when(pullRequestRepository.findById(PR_ID)).thenReturn(Optional.of(mr));
            when(pullRequestRepository.findClosingIssuesById(PR_ID))
                    .thenReturn(List.of(issue(1, "Add a short demo learner introduction", "")));

            var captured = provider.capture(request(sampleMetadata()), Set.of(KIND));

            JsonNode item = objectMapper
                    .readTree(captured.files().get(LinkedWorkItemContentSource.OUTPUT_FILE))
                    .get("workItems")
                    .get(0);
            assertThat(item.get("how").asString()).isEqualTo("closesOnMerge");
            assertThat(item.get("state").asString()).isEqualTo("OPEN");
            assertThat(item.has("closedAt")).isFalse();
            assertThat(new String(
                            captured.files().get(LinkedWorkItemContentSource.ITEMS_PREFIX + "1.md"),
                            StandardCharsets.UTF_8))
                    .contains("state OPEN")
                    .doesNotContain("closed");
        }

        @Test
        void shouldSayClosesOnMergeForAMentionTheProviderAlsoLinksAsClosing() throws Exception {
            var pr = new PullRequest();
            pr.setId(PR_ID);
            pr.setBody("Closes #42, see also #7");
            when(pullRequestRepository.findById(PR_ID)).thenReturn(Optional.of(pr));
            when(pullRequestRepository.findClosingIssuesById(PR_ID)).thenReturn(List.of(issue(42, "Closed one", "")));
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, 7))
                    .thenReturn(Optional.of(issue(7, "Mentioned one", "")));

            JsonNode root = payload(sampleMetadata());

            assertThat(root.get("workItems")
                            .valueStream()
                            .map(item -> item.get("how").asString()))
                    .containsExactly("closesOnMerge", "mentions");
        }

        @Test
        void shouldCaptureBothIssuesWhenAClosingIssueSharesTheNumberOfALocalMention() throws Exception {
            var pr = new PullRequest();
            pr.setId(PR_ID);
            pr.setBody("See #42");
            when(pullRequestRepository.findById(PR_ID)).thenReturn(Optional.of(pr));
            var other = issue(42, "Foreign closing issue", "Foreign text");
            other.requireRepository().setId(456L);
            when(pullRequestRepository.findClosingIssuesById(PR_ID)).thenReturn(List.of(other));
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, 42))
                    .thenReturn(Optional.of(issue(42, "Local mention", "Local text")));

            var captured = provider.capture(request(sampleMetadata()), Set.of(KIND));
            var root = objectMapper.readTree(captured.files().get(LinkedWorkItemContentSource.OUTPUT_FILE));
            var items = root.path("workItems");
            assertThat(items.path(0).path("local").asBoolean(true)).isFalse();
            assertThat(items.path(1).path("local").asBoolean()).isTrue();
            assertThat(items.valueStream().map(item -> item.path("how").asString()))
                    .containsExactly("closesOnMerge", "mentions");
            assertThat(new String(
                            captured.files().get(items.path(0).path("path").asString()), StandardCharsets.UTF_8))
                    .contains("Foreign text");
            assertThat(new String(
                            captured.files().get(items.path(1).path("path").asString()), StandardCharsets.UTF_8))
                    .contains("Local text");
        }

        @Test
        void shouldWriteEachResolvedIssueAsTextForQuoting() {
            pullRequestWithBody("Closes #42 and mentions #999");
            Issue linked = issue(42, "Add token refresh", "## Acceptance criteria\n- [ ] refreshes silently\n");
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, 42)).thenReturn(Optional.of(linked));
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, 999)).thenReturn(Optional.empty());

            linked.setCreatedAt(Instant.parse("2026-04-01T09:00:00Z"));
            linked.setClosedAt(Instant.parse("2026-04-03T12:00:00Z"));
            linked.setState(Issue.State.CLOSED);

            var captured = provider.capture(request(sampleMetadata()), Set.of(KIND));

            assertThat(captured.files())
                    .containsKeys(
                            LinkedWorkItemContentSource.OUTPUT_FILE,
                            LinkedWorkItemContentSource.ITEMS_PREFIX + "42.md");
            assertThat(new String(
                            captured.files().get(LinkedWorkItemContentSource.ITEMS_PREFIX + "42.md"),
                            StandardCharsets.UTF_8))
                    .isEqualTo("# Add token refresh\n\n"
                            + "Opened 2026-04-01T09:00:00Z, closed 2026-04-03T12:00:00Z, state"
                            + " CLOSED.\n"
                            + "The body below is the issue's text as mirrored when this was"
                            + " captured; these dates are the issue's, not when any line of it"
                            + " was written.\n\n"
                            + "## Acceptance criteria\n"
                            + "- [ ] refreshes silently\n");
        }

        @Test
        void shouldWriteTheWholeIssueBodyRatherThanAnExcerpt() throws Exception {
            pullRequestWithBody("Fixes #5");
            String longBody = "x".repeat(2000);
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, 5))
                    .thenReturn(Optional.of(issue(5, "Big", longBody)));

            JsonNode root = payload(sampleMetadata());

            assertThat(root.get("workItems").get(0).get("body").asString()).isEqualTo(longBody);
        }

        @Test
        void shouldListUnresolvedNumbersRatherThanClaimingTheyAreIssues() throws Exception {
            pullRequestWithBody("Closes #999 and relates to #42");
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, 999)).thenReturn(Optional.empty());
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, 42))
                    .thenReturn(Optional.of(issue(42, "Known", "")));

            JsonNode root = payload(sampleMetadata());

            assertThat(itemNumbers(root)).containsExactly(42);
            assertThat(numbers(root.get("unresolvedReferences"))).containsExactly(999);
        }
    }

    @Nested
    class NumberExtraction {

        @Test
        void shouldReadEveryHashNumberFromTheBodyWhateverWordsSurroundIt() throws Exception {
            pullRequestWithBody("""
                - [ ] Related issue is linked (e.g., `Closes #12`)
                Implemented the requested fix: `Closes #42`.
                Related to #7 — see context.\
                """);
            when(issueRepository.findByRepositoryIdAndNumber(eq(REPO_ID), anyInt()))
                    .thenAnswer(inv -> {
                        int number = inv.getArgument(1);
                        return Optional.of(issue(number, "Issue", ""));
                    });

            JsonNode root = payload(sampleMetadata());

            assertThat(itemNumbers(root)).containsExactly(12, 42, 7);
        }

        @Test
        void shouldIgnoreAReferenceInsideAnHtmlComment() throws Exception {
            // Template examples inside HTML comments are not author references.
            pullRequestWithBody("<!-- MR title format: #<IssueNumber>: <Short description> — Example: #12: Add"
                    + " login -->\n"
                    + "Closes #7");
            when(issueRepository.findByRepositoryIdAndNumber(eq(REPO_ID), anyInt()))
                    .thenAnswer(inv -> {
                        int number = inv.getArgument(1);
                        return Optional.of(issue(number, "Issue", ""));
                    });

            JsonNode root = payload(sampleMetadata());

            assertThat(itemNumbers(root)).containsExactly(7);
        }

        @Test
        void shouldKeepASentencePeriodAndRejectAVersionAColourAndAUnit() throws Exception {
            pullRequestWithBody(
                    "This work relates to #42. It bumps version #1.2, uses colour #1a2b and a #42px" + " margin.");
            when(issueRepository.findByRepositoryIdAndNumber(eq(REPO_ID), anyInt()))
                    .thenAnswer(inv -> {
                        int number = inv.getArgument(1);
                        return Optional.of(issue(number, "Issue", ""));
                    });

            JsonNode root = payload(sampleMetadata());

            assertThat(root.get("workItems")).hasSize(1);
            assertThat(root.get("workItems").get(0).get("number").asInt()).isEqualTo(42);
        }

        @Test
        void shouldNotResolveANumberThatBelongsToAnotherRepositoryAVersionOrATrackerKey() throws Exception {
            pullRequestWithBody("Follows other/repo#12 and group/project#13, tested against v1.2#3; see GH-14. "
                    + "Also issue#15 is unrelated. Closes #42");
            when(issueRepository.findByRepositoryIdAndNumber(eq(REPO_ID), anyInt()))
                    .thenAnswer(inv -> {
                        int number = inv.getArgument(1);
                        return Optional.of(issue(number, "Issue", ""));
                    });

            JsonNode root = payload(sampleMetadata());

            assertThat(itemNumbers(root)).containsExactly(42);
        }

        @Test
        void shouldReadTheTitleAsWellAsTheBody() throws Exception {
            var pr = new PullRequest();
            pr.setTitle("#18: Improve logging");
            pr.setBody("Implementation only.");
            when(pullRequestRepository.findById(PR_ID)).thenReturn(Optional.of(pr));
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, 18))
                    .thenReturn(Optional.of(issue(18, "Improve logging", "criteria")));

            JsonNode root = payload(sampleMetadata());

            assertThat(itemNumbers(root)).containsExactly(18);
        }

        @Test
        void shouldReadTheIssueNumberOpeningABranchSegment() throws Exception {
            pullRequestWithBody("No references in body.");
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, 18))
                    .thenReturn(Optional.of(issue(18, "Improve logging", "criteria")));
            ObjectNode metadata = sampleMetadata();
            metadata.put("source_branch", "feat/18-improve-logging");

            JsonNode root = payload(metadata);

            assertThat(root.get("workItems").get(0).get("number").asInt()).isEqualTo(18);
        }

        @Test
        void shouldReadCommitMessagesWhenGitIsEnabled() throws Exception {
            pullRequestWithBody("Implementation only.");
            commitMessages("fix: resolve crash, fixes #77");
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, 77))
                    .thenReturn(Optional.of(issue(77, "Crash on launch", "criteria")));

            JsonNode root = payload(sampleMetadata());

            assertThat(root.get("workItems").get(0).get("number").asInt()).isEqualTo(77);
        }

        @Test
        void shouldReadAReferenceInACommitBodyNotOnlyItsSubject() throws Exception {
            pullRequestWithBody("Implementation only.");
            commitMessages("fix: resolve crash\n\nThe launcher read a stale config.\n\nFixes #77\n");
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, 77))
                    .thenReturn(Optional.of(issue(77, "Crash on launch", "criteria")));

            JsonNode root = payload(sampleMetadata());

            assertThat(itemNumbers(root)).containsExactly(77);
        }

        @Test
        void shouldResolveAReferenceAfterFiveHundredCommitMessages() throws Exception {
            pullRequestWithBody("No issue references.");
            String[] messages = new String[502];
            Arrays.fill(messages, "ordinary change");
            messages[501] = "Fixes #77";
            commitMessages(messages);
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, 77))
                    .thenReturn(Optional.of(issue(77, "Crash", "criteria")));

            JsonNode root = payload(sampleMetadata());

            assertThat(root.get("workItems").get(0).get("number").asInt()).isEqualTo(77);
        }
    }

    @Nested
    class Bounds {

        @Test
        void shouldKeepEveryLinkedIssueBelowTheMemoryBound() throws Exception {
            StringBuilder body = new StringBuilder();
            for (int i = 1; i <= 20; i++) body.append("Closes #").append(i).append(' ');
            pullRequestWithBody(body.toString());
            when(issueRepository.findByRepositoryIdAndNumber(eq(REPO_ID), anyInt()))
                    .thenAnswer(inv -> {
                        int number = inv.getArgument(1);
                        return Optional.of(issue(number, "Issue", ""));
                    });

            JsonNode root = payload(sampleMetadata());

            assertThat(root.get("workItems")).hasSize(20);
            assertThat(root.get("truncated").asBoolean()).isFalse();
        }
    }

    @Nested
    class CaptureState {

        @Test
        void shouldReportPartialAndEmptyWhenNothingResolves() {
            pullRequestWithBody("A clean description with no issue references.");

            var captured = provider.capture(request(sampleMetadata()), Set.of(KIND));

            assertThat(captured.files()).containsKey(LinkedWorkItemContentSource.OUTPUT_FILE);
            assertThat(captured.contentStates()).containsEntry(KIND, SourceContentState.EMPTY);
            assertThat(captured.completeness()).containsEntry(KIND, SourceCompleteness.PARTIAL);
        }

        @Test
        void shouldReportEmptyWhenTheOnlyReferenceIsUnresolved() throws Exception {
            pullRequestWithBody("Closes #999");
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, 999)).thenReturn(Optional.empty());

            var captured = provider.capture(request(sampleMetadata()), Set.of(KIND));

            assertThat(captured.completeness()).containsEntry(KIND, SourceCompleteness.PARTIAL);
            assertThat(captured.contentStates()).containsEntry(KIND, SourceContentState.EMPTY);
            JsonNode root = objectMapper.readTree(captured.files().get(LinkedWorkItemContentSource.OUTPUT_FILE));
            assertThat(root.path("workItems")).isEmpty();
            assertThat(numbers(root.path("unresolvedReferences"))).containsExactly(999);
        }

        @Test
        void anExhaustiveScanFindingNothingIsStillNotComplete() {
            pullRequestWithBody("No issue references.");
            commitMessages("ordinary change");

            var captured = provider.capture(request(sampleMetadata()), Set.of(KIND));

            var oldFile = objectMapper
                    .writerWithDefaultPrettyPrinter()
                    .writeValueAsBytes(objectMapper.readTree(
                            "{\"workItems\":[],\"unresolvedReferences\":[],\"truncated\":false}"));
            assertThat(captured.files().get(LinkedWorkItemContentSource.OUTPUT_FILE))
                    .isEqualTo(oldFile);
            var oldState = new SourceCaptureState.Available(
                    SourceContentState.EMPTY,
                    SourceCompleteness.PARTIAL,
                    new SourceCaptureFacts(Instant.EPOCH, null, null, null));
            assertThat(SourceFingerprint.of(objectMapper, KIND, captured))
                    .isEqualTo(SourceFingerprint.of(
                            objectMapper, KIND, oldState, Map.of(LinkedWorkItemContentSource.OUTPUT_FILE, oldFile)));
            // A link the author never wrote in the title, description, branch name or a commit
            // message is
            // invisible to this scan, so even an exhaustive one stays PARTIAL rather than COMPLETE.
            assertThat(captured.completeness()).containsEntry(KIND, SourceCompleteness.PARTIAL);
            assertThat(captured.contentStates()).containsEntry(KIND, SourceContentState.EMPTY);
        }

        @Test
        void shouldReportNonEmptyWhenAnItemResolves() {
            pullRequestWithBody("Closes #42");
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, 42))
                    .thenReturn(Optional.of(issue(42, "Known", "")));

            var captured = provider.capture(request(sampleMetadata()), Set.of(KIND));

            assertThat(captured.contentStates()).containsEntry(KIND, SourceContentState.NON_EMPTY);
        }
    }

    @Nested
    class Failures {

        @Test
        void shouldRejectPinnedWorkWithoutARepository() {
            var metadata = sampleMetadata();
            metadata.put("repository_id", 0);
            assertThatExceptionOfType(IllegalArgumentException.class).isThrownBy(() -> request(metadata));
        }

        @Test
        void shouldPropagateProgrammingFailuresWithoutRecordingCaptureRefusals() {
            pullRequestWithBody("Closes #42");
            var failure = new NullPointerException("Invalid issue mapping");
            when(issueRepository.findByRepositoryIdAndNumber(REPO_ID, 42)).thenThrow(failure);

            Map<String, byte[]> files = new LinkedHashMap<>();
            assertThatExceptionOfType(NullPointerException.class)
                    .isThrownBy(() -> files.putAll(provider.capture(request(sampleMetadata()), provider.sourceKinds())
                            .files()))
                    .isSameAs(failure);
            assertThat(files).isEmpty();
        }

        @Test
        void shouldRecordNoLinkedWorkWhenTheMirrorLacksTheReviewedRange() {
            when(gitRepositoryManager.isEnabled()).thenReturn(true);
            var context = request(sampleMetadata());
            when(repositoryPreparer.prepare(context))
                    .thenThrow(new ItemCaptureException(ItemCaptureCode.VERSION_UNAVAILABLE, "range"));

            var captured = provider.capture(context, Set.of(KIND));

            // An answer from the title alone would fingerprint differently from one that read the commits.
            assertThat(captured.files()).isEmpty();
            assertThat(captured.stateOverrides().get(KIND))
                    .isEqualTo(new SourceCaptureState.Unavailable(SourceAbsenceReason.REVIEW_VERSION_UNAVAILABLE));
            assertThat(SourceFingerprint.of(objectMapper, KIND, captured)).isNull();
        }

        @Test
        void shouldReportCommitScanFailureInsteadOfEmptyEvidence() {
            when(gitRepositoryManager.isEnabled()).thenReturn(true);
            doThrow(new GitRepositoryManager.GitOperationException(
                            "JGit failed", new IOException("Unreadable repository")))
                    .when(gitRepositoryManager)
                    .forEachCommitSignature(eq(KEY), eq(BASE), eq(HEAD), any());

            // A failed read of the mirror can pass on another attempt.
            assertThatThrownBy(() -> provider.capture(request(sampleMetadata()), provider.sourceKinds()))
                    .isInstanceOfSatisfying(
                            ItemCaptureException.class,
                            failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.CAPTURE_FAILED));
        }

        /** Stored work that Hephaestus cannot write as a record reads the same on every attempt: no retry passes. */
        @Test
        void shouldRefuseLinkedWorkThatCannotBeWrittenAsAnInvalidStoredRecord() {
            var failing = spy(objectMapper);
            doThrow(StreamWriteException.class).when(failing).createArrayNode();
            var source = new LinkedWorkItemContentSource(
                    failing,
                    pullRequestRepository,
                    issueRepository,
                    gitRepositoryManager,
                    repositoryPreparer,
                    mock(ScmCaptureConsent.class),
                    monitors);

            assertThatThrownBy(() -> source.capture(request(sampleMetadata()), source.sourceKinds()))
                    .isInstanceOfSatisfying(
                            ItemCaptureException.class,
                            failure -> assertThat(failure.code()).isEqualTo(ItemCaptureCode.STORED_RECORD_INVALID));
        }
    }
}
