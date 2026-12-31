package de.tum.cit.aet.hephaestus.work.integrations.gitlab;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.people.People;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentityResolver;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.Removals;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionFencingToken;
import de.tum.cit.aet.hephaestus.connections.integrations.AuthMode;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.evidence.ClasspathSourceCatalogRegistry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceAdmissions;
import de.tum.cit.aet.hephaestus.work.evidence.SourceDependencies;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations.Access;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations.Entry;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations.Section;
import de.tum.cit.aet.hephaestus.work.evidence.SourceOperations.Tree;
import de.tum.cit.aet.hephaestus.work.evidence.SourceUsePurpose;
import de.tum.cit.aet.hephaestus.work.evidence.capture.CaptureContribution;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequest;
import de.tum.cit.aet.hephaestus.work.integrations.gitlab.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.work.integrations.scm.ChangeDiscussion;
import de.tum.cit.aet.hephaestus.work.integrations.scm.ChangeSections;
import de.tum.cit.aet.hephaestus.work.integrations.scm.CommentErasure;
import de.tum.cit.aet.hephaestus.work.integrations.scm.IssueDetails;
import de.tum.cit.aet.hephaestus.work.integrations.scm.LinkedIssues;
import de.tum.cit.aet.hephaestus.work.scm.domain.capture.RepositoryTreeContentSource;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.Issue;
import de.tum.cit.aet.hephaestus.work.scm.domain.issue.IssueRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmItemSourceAccess;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmSavedFiles;
import de.tum.cit.aet.hephaestus.work.scm.domain.item.ScmVersion;
import de.tum.cit.aet.hephaestus.work.scm.domain.pullrequest.HeadPipelineDetails;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredChange;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredIssue;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredRevision;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWork;
import de.tum.cit.aet.hephaestus.work.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.ItemLabel;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.work.spi.RepositoryReadAccess.Feature;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

class GitLabSourceReaderTest extends BaseUnitTest {
    private static final Instant NOW = Instant.parse("2026-03-01T10:00:00Z");
    private static final ItemRef ITEM = new ItemRef(1, 2, ScmItemEvents.PULL_REQUEST, 3L, 4L, 5L, "GITLAB");
    private static final Access ACCESS = new Access(1, 6, "mentor", "conversation", 1, "PERSONAL");
    private static final String HOST = "https://gitlab.example.test";
    private final GitLabWorkRepository work = mock(GitLabWorkRepository.class);
    private final ActiveConnections connections = mock(ActiveConnections.class);
    private final IdentityProviderLookup providers = mock(IdentityProviderLookup.class);
    private final RepositoryReadAccess readers = mock(RepositoryReadAccess.class);
    private final ScmItemSourceAccess permissions = mock(ScmItemSourceAccess.class);
    private final PersonIdentityResolver identities = mock(PersonIdentityResolver.class);
    private final People people = mock(People.class);
    private final Removals removals = mock(Removals.class);
    private final ScmItemService items = mock(ScmItemService.class);
    private final ScmItemAccess rows = mock(ScmItemAccess.class);
    private final MergeRequestRepository mergeRequests = mock(MergeRequestRepository.class);
    private final StoredWorkReader stored = mock(StoredWorkReader.class);
    private final ChangeDiscussion discussions = mock(ChangeDiscussion.class);
    private final IssueDetails issueDetails = mock(IssueDetails.class);
    private final LinkedIssues linked = mock(LinkedIssues.class);
    private final ClasspathSourceCatalogRegistry catalog = mock(ClasspathSourceCatalogRegistry.class);
    private final IssueRepository issues = mock(IssueRepository.class);
    private final GitLabClosingInventory inventory = mock(GitLabClosingInventory.class);
    private final JsonMapper mapper = new JsonMapper();
    private final GitLabActivity activity = new GitLabActivity(
            work,
            connections,
            providers,
            readers,
            permissions,
            identities,
            people,
            removals,
            items,
            rows,
            Clock.fixed(NOW, ZoneOffset.UTC),
            new GitLabChanges(pulls, issues, discussions, issueDetails, linked, items, permissions, catalog, mapper));
    private final ScmSavedFiles savedFiles = mock();
    private final GitLabSourceReader reader =
            new GitLabSourceReader(activity, items, savedFiles, new ChangeSections(items, mapper), inventory, mapper);

    private void connect(String host) {
        connect(host, 5, 1);
    }

    private void connect(String host, long id, long credential) {
        connect(host, id, credential, 1);
    }

    private void connect(String host, long id, long credential, long version) {
        when(connections.findActive(1, 5))
                .thenReturn(Optional.of(new ActiveConnection(
                        new ConnectionFencingToken(id, IntegrationKind.GITLAB, 1, credential),
                        version,
                        AuthMode.ACCESS_TOKEN,
                        host,
                        "42",
                        42L,
                        "acme",
                        null,
                        Set.of(),
                        null)));
        when(work.origin(1, 2, 5, 3, ITEM.kind().value()))
                .thenReturn(Optional.of(new GitLabWorkRepository.Origin(7, 8, 42, 99, 18, 55, "acme/service")));
        when(providers.findById(8))
                .thenReturn(Optional.of(new IdentityProviderLookup.Provider(8, IdentityProviderType.GITLAB, HOST)));
    }

    private StoredChange hold(
            MergeRequest pull, StoredWork.@Nullable State state, @Nullable Instant mergedAt, @Nullable User mergedBy) {
        var change = new StoredChange(
                work(state, null),
                null,
                pull.getHeadSha(),
                null,
                null,
                pull.isDraft(),
                mergedAt != null,
                mergedAt,
                mergedBy,
                null,
                null,
                null,
                List.of());
        lenient().when(mergeRequests.findById(3L)).thenReturn(Optional.of(pull));
        when(stored.change(3L)).thenReturn(Optional.of(change));
        return change;
    }

    private static StoredWork work(StoredWork.@Nullable State state, @Nullable Instant closedAt) {
        return new StoredWork(
                3,
                99L,
                new StoredRepository(7, 8, 42, "acme/service", null, null),
                18,
                null,
                null,
                null,
                state,
                user(55),
                List.of(),
                List.of(),
                null,
                false,
                null,
                null,
                closedAt,
                null,
                null);
    }

    private void revision(String head, @Nullable String branch, @Nullable String description) {
        when(rows.work(ITEM.kind(), 3))
                .thenReturn(Optional.of(
                        new StoredRevision(3, true, 7L, false, "a".repeat(40), head, branch, "A title", description)));
    }

    @Test
    void sameProjectAndIidOnAnotherInstanceCannotUseThisReaderGrant() {
        connect(HOST, 6, 1);
        assertThat(reader.authorize(ACCESS, ITEM, "revision")).isEmpty();
        connect("https://peer.example.test");
        assertThat(reader.authorize(ACCESS, ITEM, "revision")).isEmpty();
        verifyNoInteractions(readers, people, items, rows);
    }

    @Test
    void rechecksRevisionAndWithdrawsTheRecordWhenItsAuthorIsErased() {
        connect(HOST);
        var version = ScmVersion.pullRequest("a".repeat(40), "b".repeat(40), "A title", "Description");
        when(readers.proof(1, 5, 7, 6, Set.of(Feature.CHANGES)))
                .thenReturn(Optional.of(new RepositoryReadAccess.Grant(NOW.plusSeconds(5), "grant")));
        when(permissions.permits(ITEM, SourceUsePurpose.CONVERSATIONAL_MENTORING))
                .thenReturn(true);
        when(identities.accountFor(new PersonIdentity(8, "55", null))).thenReturn(Optional.of(10L));
        var sam = new People.AccountView(10, Account.Status.ACTIVE, "Sam", AiChoice.CLOUD, NOW, true);
        when(people.find(10)).thenReturn(Optional.of(sam));
        when(people.findAll(Set.of(10L))).thenReturn(Map.of(10L, sam));
        hold(new MergeRequest(), StoredWork.State.OPEN, null, null);
        when(discussions.read(any(), any(), any(), any())).thenReturn(ChangeDiscussion.Said.NOTHING);
        when(items.currentVersion(ITEM)).thenReturn(Optional.of(version));
        assertThat(reader.authorize(ACCESS, ITEM, "old")).isEmpty();
        revision("b".repeat(40), "work/114-fix", "Description");
        var proof = reader.authorize(ACCESS, ITEM, version.value()).orElseThrow();
        assertThat(proof.accounts()).containsExactly(10L);
        assertThat(proof.expiresAt()).isEqualTo(NOW.plusSeconds(5));
        // In-house limits the model, and no choice limits nothing. Neither withholds the evidence.
        var inHouse = new People.AccountView(10, Account.Status.ACTIVE, "Sam", AiChoice.IN_HOUSE_ONLY, NOW, true);
        var undecided = new People.AccountView(10, Account.Status.ACTIVE, "Sam", null, null, true);
        for (var author : List.of(inHouse, undecided)) {
            when(people.find(10)).thenReturn(Optional.of(author));
            when(people.findAll(Set.of(10L))).thenReturn(Map.of(10L, author));
            assertThat(reader.authorize(ACCESS, ITEM, version.value())).isPresent();
        }
        when(people.find(10)).thenReturn(Optional.of(sam));
        when(people.findAll(Set.of(10L))).thenReturn(Map.of(10L, sam));
        var pinned = new ItemSnapshot(
                ITEM,
                version,
                null,
                Map.of(),
                List.of(),
                new ItemLabel(2, "!18", "A title", "merge request", 18, null, null, IntegrationKind.GITLAB));
        var record = reader.read(ACCESS, pinned).getFirst();
        assertThat(record.status()).isEqualTo("complete");
        assertThat(record.entries())
                .extracting(entry -> entry.path())
                .containsExactly("item/record.json", "item/description.md");
        assertThat(record.entries().getFirst().text())
                .contains(
                        "A title",
                        "Description",
                        "acme/service",
                        "\"headBranch\":\"work/114-fix\"",
                        "a".repeat(40),
                        "b".repeat(40));
        assertThat(record.entries().getLast().text()).isEqualTo("Description");
        revision("b".repeat(40), "work/rename", "Description");
        assertThat(reader.authorize(ACCESS, ITEM, version.value()).orElseThrow().dependencies())
                .isNotEqualTo(proof.dependencies());
        revision("c".repeat(40), "work/rename", "Description");
        assertThat(reader.read(ACCESS, pinned)).isEmpty();
        var calibration = new Access(1, 6, "calibration", "case", 1, "OPERATIONAL");
        when(permissions.permits(ITEM, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .thenReturn(true);
        var original = reader.authorize(calibration, ITEM, version.value()).orElseThrow();
        // A setting or a problem of the connection does not change who may read.
        connect(HOST, 5, 1, 2);
        assertThat(reader.authorize(calibration, ITEM, version.value())
                        .orElseThrow()
                        .dependencies())
                .isEqualTo(original.dependencies());
        assertThat(reader.authorize(new Access(1, 6, "run", "trial", 1, "OPERATIONAL"), ITEM, version.value()))
                .contains(original);
        var standing = reader.standing(calibration, ITEM).orElseThrow();
        var newer = ScmVersion.pullRequest("a".repeat(40), "c".repeat(40), "A title", "Description");
        when(items.currentVersion(ITEM)).thenReturn(Optional.of(newer));
        assertThat(reader.authorize(calibration, ITEM, version.value())).isEmpty();
        assertThat(reader.standing(calibration, ITEM)).contains(standing);
        var files = mock(SourceOperations.Files.class);
        when(savedFiles.at(ITEM, "b".repeat(40))).thenReturn(files);
        assertThat(reader.files(
                        calibration, ITEM, version.value(), new Tree(RepositoryTreeContentSource.KIND, "b".repeat(40))))
                .contains(files);
        assertThat(reader.files(
                        calibration, ITEM, version.value(), new Tree(RepositoryTreeContentSource.KIND, "c".repeat(40))))
                .isEmpty();
        when(items.currentVersion(ITEM)).thenReturn(Optional.of(version));
        connect(HOST, 5, 2);
        // GitLab renews the token of a connection every few hours.
        assertThat(reader.standing(calibration, ITEM)).contains(standing);
        assertThat(reader.authorize(calibration, ITEM, version.value())
                        .orElseThrow()
                        .dependencies())
                .isNotEqualTo(original.dependencies());
        when(removals.isRemoved(8, "55", null)).thenReturn(true);
        assertThat(reader.standing(calibration, ITEM)).isEmpty();
        assertThat(reader.read(ACCESS, pinned)).isEmpty();
        assertThat(reader.authorize(ACCESS, ITEM, version.value())).isEmpty();
    }

    @Test
    void readsTheDiscussionTheRepositoryAndThePipelineOfAMergeRequest() {
        connect(HOST);
        var head = "b".repeat(40);
        var version = ScmVersion.pullRequest("a".repeat(40), head, "A title", null);
        var review = new Access(1, 6, "review", "r", 1, "PERSONAL");
        var grant = Optional.of(new RepositoryReadAccess.Grant(NOW.plusSeconds(5), "grant"));
        when(readers.proof(1, 5, 7, 6, Set.of(Feature.CHANGES))).thenReturn(grant);
        when(readers.proof(1, 5, 7, 6, Set.of(Feature.CHANGES, Feature.FILES))).thenReturn(grant);
        when(permissions.permits(ITEM, SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW))
                .thenReturn(true);
        when(catalog.isSourceUsePermitted(any(), eq(SourceUsePurpose.AUTOMATED_PRACTICE_REVIEW)))
                .thenReturn(true);
        var sam = new People.AccountView(10, Account.Status.ACTIVE, "Sam", AiChoice.CLOUD, NOW, true);
        var kim = new People.AccountView(11, Account.Status.ACTIVE, "Kim", AiChoice.CLOUD, NOW, true);
        var writer = new PersonIdentity(8, "56", null);
        when(identities.accountFor(new PersonIdentity(8, "55", null))).thenReturn(Optional.of(10L));
        when(identities.accountFor(writer)).thenReturn(Optional.of(11L));
        var lee = new People.AccountView(12, Account.Status.ACTIVE, "Lee", AiChoice.CLOUD, NOW, true);
        var committer = new PersonIdentity(8, "57", null);
        when(identities.accountFor(committer)).thenReturn(Optional.of(12L));
        when(people.find(10)).thenReturn(Optional.of(sam));
        when(people.findAll(Set.of(10L, 11L, 12L))).thenReturn(Map.of(10L, sam, 11L, kim, 12L, lee));
        when(items.currentVersion(ITEM)).thenReturn(Optional.of(version));
        revision(head, null, null);
        var pull = new MergeRequest();
        pull.setHeadSha(head);
        pull.observeHeadPipeline(head, "running", NOW);
        pull.setHeadPipeline(new HeadPipelineDetails(
                head,
                "/acme/service/-/pipelines/1",
                List.of(
                        new HeadPipelineDetails.Job("unit", "test", "SUCCESS", NOW, NOW, "/acme/service/-/jobs/1"),
                        new HeadPipelineDetails.Job("e2e", "test", "RUNNING", NOW, null, null)),
                true,
                null));
        var author = user(55);
        var change = hold(pull, StoredWork.State.MERGED, NOW, author);
        var comment = new ChangeDiscussion.Comment(9, "kim", false, NOW, null, "Please add a test.", writer);
        var gap = "Internal notes that Hephaestus may not read";
        when(discussions.read(any(), any(), any(), any()))
                .thenReturn(new ChangeDiscussion.Said(
                        List.of(),
                        List.of(),
                        List.of(comment),
                        new ChangeDiscussion.Gaps(List.of(), List.of(gap)),
                        List.of()));
        var pinned = new ItemSnapshot(
                ITEM,
                version,
                null,
                Map.of(),
                List.of(),
                new ItemLabel(2, "!18", "A title", "merge request", 18, null, null, IntegrationKind.GITLAB));
        when(items.pin(ITEM, new ItemVersion(version.value(), null))).thenReturn(pinned);
        when(items.changeAuthors(pinned)).thenReturn(Optional.of(Set.of(committer)));
        when(items.captureChange(any(), any())).thenReturn(CaptureContribution.empty());
        when(items.reviewedFiles(pinned)).thenReturn(mock());
        when(items.readCommits(eq(pinned), any())).thenAnswer(call -> {
            call.<Consumer<ObjectNode>>getArgument(1)
                    .accept(mapper.createObjectNode().put("sha", head).put("message", "Read the file once"));
            return true;
        });
        when(readers.proof(1, 5, 7, 6, Set.of(Feature.ISSUES))).thenReturn(grant);
        when(linked.read(eq(pinned), eq(change), any(), any(), eq(true), eq(true)))
                .thenReturn(new LinkedIssues.Linked(
                        List.of(),
                        List.of(),
                        List.of(404),
                        List.of(),
                        List.of(new LinkedIssues.Text(12, "# Read a file twice\n\nIt fails.", writer)),
                        List.of("1 issue that Hephaestus has not read"),
                        List.of(4L, 77L),
                        false));

        var proof = reader.authorize(review, ITEM, version.value()).orElseThrow();
        assertThat(proof.accounts()).containsExactlyInAnyOrder(10L, 11L, 12L);
        assertThat(proof.dependencies())
                .contains(
                        CommentErasure.generalKey(1, 2, 9),
                        SourceDependencies.item(1, 77),
                        SourceDependencies.writer(new PersonIdentity(8, "55", null)),
                        SourceDependencies.writer(writer),
                        SourceDependencies.writer(committer));
        var read = reader.read(review, pinned);
        Function<String, Section> sections = scope -> read.stream()
                .filter(section -> section.scope().equals(scope))
                .findFirst()
                .orElseThrow();
        assertThat(sections.apply("discussion").entries().getFirst().text()).contains("Please add a test.");
        assertThat(sections.apply("discussion").entries().getFirst().writers()).containsExactly(writer);
        assertThat(sections.apply("record").entries().getFirst().writers())
                .containsExactly(new PersonIdentity(8, "55", null));
        var merged =
                mapper.readTree(sections.apply("record").entries().getFirst().text());
        assertThat(merged.path("state").asString()).isEqualTo("MERGED");
        assertThat(merged.path("is_draft").booleanValue(true)).isFalse();
        assertThat(merged.path("mergedAt").asString()).isEqualTo(NOW.toString());
        assertThat(merged.path("mergedByAuthor").booleanValue()).isTrue();
        assertThat(sections.apply("discussion").omissions()).containsExactly(gap);
        assertThat(sections.apply("tests").omissions())
                .containsExactly("The result of the check \"e2e\", which has not finished");
        var commits = sections.apply("commits");
        assertThat(commits.status()).isEqualTo("complete");
        assertThat(commits.entries()).singleElement().satisfies(entry -> {
            assertThat(entry.path()).isEqualTo("item/commits/" + head + ".json");
            assertThat(mapper.readTree(entry.text()).path("references").isArray())
                    .isTrue();
            assertThat(entry.writers()).containsExactly(committer);
        });
        var issues = sections.apply("issues");
        assertThat(issues.omissions()).containsExactly("1 issue that Hephaestus has not read");
        assertThat(issues.entries()).extracting(Entry::path).containsExactly("item/issues.json", "item/issues/12.md");
        assertThat(issues.entries()).extracting(Entry::writers).containsOnly(List.of(writer));
        assertThat(mapper.readTree(issues.entries().getFirst().text())
                        .at("/unresolved/0")
                        .asInt())
                .isEqualTo(404);
        assertThat(issues.status()).isEqualTo("partial");
        assertThat(SourceAdmissions.ofChange(IntegrationKind.GITLAB, List.of(issues)))
                .contains(List.of(issues));
        when(inventory.confirms(eq(1L), any(), any())).thenReturn(true);
        assertThat(reader.read(review, pinned))
                .filteredOn(section -> section.scope().equals("issues"))
                .singleElement()
                .satisfies(section -> {
                    assertThat(section.status()).isEqualTo("complete");
                    assertThat(SourceAdmissions.ofChange(IntegrationKind.GITLAB, List.of(section)))
                            .contains(List.of(section));
                });
        var repository = sections.apply("repository");
        assertThat(repository.status()).isEqualTo("complete");
        assertThat(repository.tree()).isEqualTo(new Tree(RepositoryTreeContentSource.KIND, head));

        var whole = reader.standing(review, ITEM).orElseThrow();

        // This reader may see merge requests, but not the code.
        when(readers.proof(1, 5, 7, 6, Set.of(Feature.CHANGES, Feature.FILES))).thenReturn(Optional.empty());
        when(people.findAll(Set.of(10L, 11L))).thenReturn(Map.of(10L, sam, 11L, kim));
        var withoutCode = reader.read(review, pinned);
        assertThat(reader.standing(review, ITEM).orElseThrow().key()).isNotEqualTo(whole.key());
        assertThat(withoutCode).filteredOn(section -> section.tree() != null).isEmpty();
        assertThat(withoutCode)
                .filteredOn(section ->
                        Set.of("tests", "commits", "change", "repository").contains(section.scope()))
                .isNotEmpty()
                .allSatisfy(section -> assertThat(section.entries()).isEmpty());
        assertThat(withoutCode)
                .filteredOn(section -> section.scope().equals("discussion"))
                .singleElement()
                .satisfies(section -> assertThat(section.entries()).isNotEmpty());
        when(readers.proof(1, 5, 7, 6, Set.of(Feature.CHANGES, Feature.FILES))).thenReturn(grant);

        // A project can hide its issues and still show its merge requests.
        when(readers.proof(1, 5, 7, 6, Set.of(Feature.ISSUES))).thenReturn(Optional.empty());
        assertThat(reader.standing(review, ITEM).orElseThrow().key()).isNotEqualTo(whole.key());
        when(readers.proof(1, 5, 7, 6, Set.of(Feature.ISSUES))).thenReturn(grant);
        assertThat(reader.standing(review, ITEM)).contains(whole);

        // The person who wrote the comment is being erased.
        when(people.findAll(Set.of(10L, 11L, 12L))).thenReturn(Map.of(10L, sam, 12L, lee));
        assertThat(reader.authorize(review, ITEM, version.value())).isEmpty();
    }

    @Test
    void saysHowTheWorkEndedAndNotWhoTheMergerIs() {
        var changes =
                new GitLabChanges(mergeRequests, stored, discussions, linked, items, permissions, catalog, mapper);
        var pull = new MergeRequest();
        hold(pull, StoredWork.State.CLOSED, NOW, user(56));
        assertThat(changes.life(3))
                .hasValue(new GitLabChanges.Life(StoredWork.State.CLOSED, null, null, null, null, null));
        hold(pull, StoredWork.State.MERGED, NOW, user(56));
        assertThat(changes.life(3))
                .hasValue(new GitLabChanges.Life(StoredWork.State.MERGED, null, null, null, NOW, false));
        hold(pull, StoredWork.State.MERGED, NOW, null);
        assertThat(changes.life(3))
                .hasValue(new GitLabChanges.Life(StoredWork.State.MERGED, null, null, null, NOW, null));
        hold(pull, null, null, null);
        assertThat(changes.life(3)).isEmpty();
        when(stored.change(3L)).thenReturn(Optional.empty());
        when(stored.issue(3L))
                .thenReturn(Optional.of(
                        new StoredIssue(work(StoredWork.State.CLOSED, NOW), null, null, false, null, null)));
        assertThat(changes.life(3))
                .hasValue(new GitLabChanges.Life(StoredWork.State.CLOSED, null, null, NOW, null, null));
    }

    private static User user(long nativeId) {
        var user = new User();
        user.setNativeId(nativeId);
        user.setProviderId(8L);
        return user;
    }

    @Test
    void doesNotCallThePipelineOfAnEarlierCommitTheChecksOfTheHead() {
        var pull = new MergeRequest();
        pull.setHeadSha("b".repeat(40));
        pull.observeHeadPipeline("a".repeat(40), "success", NOW);
        pull.setHeadPipeline(new HeadPipelineDetails("a".repeat(40), "/p", List.of(), true, null));
        assertThat(GitLabChanges.checks(pull, HOST)).isNull();
        pull.observeHeadPipeline("b".repeat(40), null, NOW.plusSeconds(1));
        pull.setHeadPipeline(null);
        var none = GitLabChanges.checks(pull, HOST);
        assertThat(none).isNotNull();
        assertThat(none.complete()).isTrue();
    }
}
