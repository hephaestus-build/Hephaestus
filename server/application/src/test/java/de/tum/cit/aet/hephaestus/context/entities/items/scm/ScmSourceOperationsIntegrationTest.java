package de.tum.cit.aet.hephaestus.context.entities.items.scm;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm.CommentErasure;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemRows;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemService;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.HeadCheckRuns;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.user.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReaders.ReaderListing;
import de.tum.cit.aet.hephaestus.context.evidence.SourceErased;
import de.tum.cit.aet.hephaestus.context.evidence.SourceOperations;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequest;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequest.PullRequestRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.PullRequestReview;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreview.PullRequestReviewRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewcomment.PullRequestReviewComment;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewcomment.PullRequestReviewCommentRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewthread.PullRequestReviewThread;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.pullrequestreviewthread.PullRequestReviewThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.SharedEventRecorder;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Place;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

class ScmSourceOperationsIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private PullRequestRepository pulls;

    @Autowired
    private MergeRequestRepository mergeRequests;

    @Autowired
    private SyncTargetProvider sync;

    @Autowired
    private RepositoryReadAccess readers;

    @Autowired
    private ScmItemService items;

    @Autowired
    private ScmItemRows itemSources;

    @Autowired
    private SourceOperations operations;

    @Autowired
    private PullRequestReviewThreadRepository threads;

    @Autowired
    private PullRequestReviewRepository reviews;

    @Autowired
    private PullRequestReviewCommentRepository comments;

    @Autowired
    private CommentErasure erasure;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private SharedEventRecorder published;

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldCapturePrivateWorkOnlyForACurrentReader(IdentityProviderType type) {
        boolean gitlab = type == IdentityProviderType.GITLAB;
        var provider = gitlab ? ensureGitLabProvider() : ensureGitHubProvider();
        var author = person(provider, 872001, "author");
        var other = person(provider, 872002, "member");
        var workspace = createWorkspace("atlas", "Atlas", "atlas", AccountType.ORG, author);
        workspace.getFeatures().setPracticesEnabled(true);
        workspaces.saveAndFlush(workspace);
        ensureMembership(workspace, other, Membership.WorkspaceRole.MEMBER);
        connectActivitySource(workspace, provider);
        long space = workspace.getId();
        long connection = WorkspaceTestFixtures.sourceId(space);
        var place = StoredWorkFixtures.place(jdbc, provider, "atlas/maps", 872003L, "PRIVATE");
        if (gitlab) WorkspaceTestFixtures.enabledGitLabFeatures(jdbc, place.id());
        long connected = StoredWorkFixtures.connect(jdbc, space, connection, place);
        list(space, connected, place, Set.of(author.getNativeId()));
        long repo = place.id();
        var root = StoredWorkFixtures.selectPlace(space, connection, repo);
        String description = "Save the route in the URL and restore it when the map opens.";
        var change =
                StoredWorkFixtures.work(jdbc, place, true, 42, "Keep the selected route after a reload", description);
        StoredWorkFixtures.change(jdbc, change, Map.of("author_id", author.getId()));
        if (!gitlab) {
            var pull = checked(change.id(), "Route tests", "success", Instant.parse("2026-06-08T11:04:00Z"));
            inline(pull, author);
        }
        var item = StoredWorkFixtures.selectWork(space, root.itemId(), change.id());
        String work = Long.toString(item.itemId());
        var allowed = new SourceOperations.Access(space, accountId(author), "review", "fixture", 1, "PERSONAL");
        var denied = new SourceOperations.Access(space, accountId(other), "review", "fixture", 1, "PERSONAL");
        assertThat(in(space, () -> readers.proof(space, connection, repo, allowed.accountId())))
                .isPresent();
        assertThat(in(space, () -> readers.proof(space, connection, repo, denied.accountId())))
                .isEmpty();
        String revision = in(item.workspaceId(), () -> items.currentVersion(item))
                .orElseThrow()
                .value();
        var snapshot = in(allowed.workspaceId(), () -> operations.capture(allowed, work, revision))
                .orElseThrow();
        assertThat(snapshot.sections())
                .flatExtracting(SourceOperations.Section::entries)
                .extracting(SourceOperations.Entry::text)
                .contains(description);
        var admin = new SourceOperations.Access(space, allowed.accountId(), "case", "case", 1, "OPERATIONAL");
        var saved = in(admin.workspaceId(), () -> operations.captureCase(admin, work, revision))
                .orElseThrow();
        var paths = snapshot.sections().stream()
                .flatMap(section -> section.entries().stream())
                .map(SourceOperations.Entry::path)
                .toList();
        if (gitlab) assertThat(paths).contains("item/description.md");
        else assertThat(paths).contains("item/record.json", "item/checks.json", "item/comments/872006.json");
        assertThat(in(
                        allowed.workspaceId(),
                        () -> operations.permits(allowed, work, revision, snapshot.dependencies())))
                .isTrue();
        var refused = in(denied.workspaceId(), () -> operations.capture(denied, work, revision));
        assertThat(refused).isEmpty();
        assertThat(in(denied.workspaceId(), () -> operations.permits(denied, work, revision, snapshot.dependencies())))
                .isFalse();

        // A review takes minutes. People go on talking, a check finishes and the list of readers is confirmed again.
        var finished = Instant.parse("2026-06-08T11:20:00Z");
        if (gitlab) {
            var later = mergeRequests.findById(change.id()).orElseThrow();
            later.observeHeadPipeline(Objects.requireNonNull(later.getHeadSha()), "FAILED", finished);
            mergeRequests.saveAndFlush(later);
        } else checked(change.id(), "Map tests", "failure", finished);
        StoredWorkFixtures.change(jdbc, change, Map.of("updated_at", Timestamp.from(finished)));
        StoredWorkFixtures.message(jdbc, change, author.getId(), "The reload test covers this.", finished);
        list(space, connected, place, Set.of(author.getNativeId()));
        assertThat(in(
                        allowed.workspaceId(),
                        () -> operations.permits(allowed, work, revision, snapshot.dependencies())))
                .isTrue();
        assertThat(in(denied.workspaceId(), () -> operations.permits(denied, work, revision, snapshot.dependencies())))
                .isFalse();
        assertThat(in(allowed.workspaceId(), () -> operations.capture(allowed, work, revision))
                        .orElseThrow()
                        .sections())
                .flatExtracting(SourceOperations.Section::entries)
                .extracting(SourceOperations.Entry::text)
                .anyMatch(text -> text.contains("The reload test covers this."));

        list(space, connected, place, Set.of());
        assertThat(in(
                        allowed.workspaceId(),
                        () -> operations.permits(allowed, work, revision, snapshot.dependencies())))
                .isFalse();
        assertThat(in(allowed.workspaceId(), () -> operations.capture(allowed, work, revision)))
                .isEmpty();
        assertThat(in(
                        admin.workspaceId(),
                        () -> operations.permitsCase(admin, work, saved.accounts(), saved.dependencies())))
                .isFalse();

        // A saved case keeps its version while the work goes on. Access that ended ends the use of the case.
        list(space, connected, place, Set.of(author.getNativeId()));
        StoredWorkFixtures.change(
                jdbc, change, Map.of(gitlab ? "description" : "body", "The description says more now."));
        assertThat(in(item.workspaceId(), () -> items.currentVersion(item))
                        .orElseThrow()
                        .value())
                .isNotEqualTo(revision);
        assertThat(in(
                        allowed.workspaceId(),
                        () -> operations.permits(allowed, work, revision, snapshot.dependencies())))
                .isFalse();
        assertThat(in(
                        admin.workspaceId(),
                        () -> operations.permitsCase(admin, work, saved.accounts(), saved.dependencies())))
                .isTrue();
        var deniedCase = new SourceOperations.Access(space, denied.accountId(), "case", "case", 1, "OPERATIONAL");
        assertThat(in(space, () -> operations.permitsCase(deniedCase, work, saved.accounts(), saved.dependencies())))
                .isFalse();
        list(space, connected, place, Set.of());
        assertThat(in(
                        admin.workspaceId(),
                        () -> operations.permitsCase(admin, work, saved.accounts(), saved.dependencies())))
                .isFalse();
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldGiveAReviewOfAnIssueItsCommentsAlsoWhenItHasNone(IdentityProviderType type) {
        var fixture = discussed(type, false);
        var access = fixture.access();
        String work = Long.toString(fixture.item().itemId());

        var silent = capture(fixture);
        assertThat(discussion(silent).status()).isEqualTo("complete");
        assertThat(discussion(silent).entries()).isEmpty();

        long reply = reply(fixture, "The export holds every route now.");
        // The tool counts one comment more than we hold.
        countComments(fixture, 2);
        assertThat(discussion(capture(fixture)).status()).isEqualTo("partial");
        assertThat(discussion(capture(fixture)).entries()).hasSize(1);
        countComments(fixture, 1);
        String revision = in(fixture.item().workspaceId(), () -> items.currentVersion(fixture.item()))
                .orElseThrow()
                .value();
        var answered = capture(fixture);
        assertThat(discussion(answered).status()).isEqualTo("complete");
        assertThat(discussion(answered).entries())
                .singleElement()
                .satisfies(entry -> assertThat(entry.text()).contains("The export holds every route now."));
        assertThat(answered.dependencies())
                .contains(CommentErasure.generalKey(
                        access.workspaceId(), fixture.item().itemId(), reply));
        assertThat(in(
                        access.workspaceId(),
                        () -> itemSources.commented(
                                access.workspaceId(), fixture.work().id())))
                .singleElement()
                .satisfies(copy ->
                        assertThat(copy.getId()).isEqualTo(fixture.item().itemId()));
        assertThat(answered.accounts()).contains(accountId(fixture.other()));
        assertThat(in(access.workspaceId(), () -> operations.permits(access, work, revision, answered.dependencies())))
                .isTrue();

        // Another workspace of the same person does not see the issue.
        var neighbour = createWorkspace("borealis", "Borealis", "borealis", AccountType.ORG, fixture.author());
        neighbour.getFeatures().setPracticesEnabled(true);
        workspaces.saveAndFlush(neighbour);
        var elsewhere =
                new SourceOperations.Access(neighbour.getId(), access.accountId(), "review", "fixture", 1, "PERSONAL");
        assertThat(in(elsewhere.workspaceId(), () -> operations.capture(elsewhere, work, revision)))
                .isEmpty();
        assertThat(in(
                        elsewhere.workspaceId(),
                        () -> operations.permits(elsewhere, work, revision, answered.dependencies())))
                .isFalse();

        // A person who declined takes the words away. The review must not take the rest for the whole discussion.
        fixtureRows.update(
                "UPDATE account SET ai_choice='NO_AI', ai_choice_at=now() WHERE id=?", accountId(fixture.other()));
        var partial = capture(fixture);
        assertThat(discussion(partial).status()).isEqualTo("partial");
        assertThat(discussion(partial).entries()).isEmpty();

        if (type == IdentityProviderType.GITLAB) {
            String current = in(fixture.item().workspaceId(), () -> items.currentVersion(fixture.item()))
                    .orElseThrow()
                    .value();
            StoredWorkFixtures.change(jdbc, fixture.work(), Map.of("confidential", true));
            assertThat(in(access.workspaceId(), () -> operations.capture(access, work, current)))
                    .isEmpty();
        }
    }

    @ParameterizedTest
    @CsvSource({"GITHUB, false", "GITHUB, true", "GITLAB, false", "GITLAB, true"})
    void shouldEndTheCopiesOfADeletedComment(IdentityProviderType type, boolean change) {
        var fixture = discussed(type, change);
        long comment = reply(fixture, "This comment goes away.");
        countComments(fixture, 1);
        var copy = capture(fixture);
        assertThat(discussion(copy).entries())
                .singleElement()
                .satisfies(entry -> assertThat(entry.text()).contains("This comment goes away."));

        transactions.executeWithoutResult(_ -> erasure.erase(
                fixture.access().workspaceId(), StoredWorkFixtures.mirrorId(fixture.item()), comment, false));

        assertThat(published.of(
                        SourceErased.class,
                        SourceErased::workspaceId,
                        fixture.access().workspaceId()))
                .singleElement()
                .satisfies(erased -> assertThat(copy.dependencies()).contains(erased.dependency()));
    }

    private record Discussed(
            StoredWorkFixtures.Work work,
            ItemRef item,
            ProviderUser author,
            ProviderUser other,
            SourceOperations.Access access) {}

    /** Work that only its author may read here, with a discussion that the tool returned whole and that is empty. */
    private Discussed discussed(IdentityProviderType type, boolean change) {
        boolean gitlab = type == IdentityProviderType.GITLAB;
        var provider = gitlab ? ensureGitLabProvider() : ensureGitHubProvider();
        var author = person(provider, 872001, "author");
        var other = person(provider, 872002, "member");
        var workspace = createWorkspace("atlas", "Atlas", "atlas", AccountType.ORG, author);
        workspace.getFeatures().setPracticesEnabled(true);
        workspaces.saveAndFlush(workspace);
        connectActivitySource(workspace, provider);
        long space = workspace.getId();
        long connection = WorkspaceTestFixtures.sourceId(space);
        var place = StoredWorkFixtures.place(jdbc, provider, "atlas/maps", 872003L, "PRIVATE");
        if (gitlab) WorkspaceTestFixtures.enabledGitLabFeatures(jdbc, place.id());
        long connected = StoredWorkFixtures.connect(jdbc, space, connection, place);
        list(space, connected, place, Set.of(author.getNativeId()));
        var root = StoredWorkFixtures.selectPlace(space, connection, place.id());
        var work = StoredWorkFixtures.work(
                jdbc,
                place,
                change,
                43,
                "Export every route",
                "The export must hold every saved route.",
                author.getId(),
                Instant.parse("2026-06-08T11:00:00Z"));
        if (gitlab) StoredWorkFixtures.change(jdbc, work, Map.of("discussions_unstored_notes", "NONE"));
        if (change)
            StoredWorkFixtures.change(
                    jdbc, work, Map.of(gitlab ? "discussions_read_whole" : "discussion_read_whole", true));
        var item = StoredWorkFixtures.selectWork(space, root.itemId(), work.id());
        var access = new SourceOperations.Access(space, accountId(author), "review", "fixture", 1, "PERSONAL");
        var fixture = new Discussed(work, item, author, other, access);
        countComments(fixture, 0);
        return fixture;
    }

    private long reply(Discussed fixture, String body) {
        return StoredWorkFixtures.message(
                jdbc, fixture.work(), fixture.other().getId(), body, Instant.parse("2026-06-08T11:20:00Z"));
    }

    private void countComments(Discussed fixture, int count) {
        String column = fixture.work().place().gitHub() ? "comments_count" : "user_notes_count";
        StoredWorkFixtures.change(jdbc, fixture.work(), Map.of(column, count));
    }

    private SourceOperations.Snapshot capture(Discussed fixture) {
        String revision = in(fixture.item().workspaceId(), () -> items.currentVersion(fixture.item()))
                .orElseThrow()
                .value();
        return operations
                .capture(fixture.access(), Long.toString(fixture.item().itemId()), revision)
                .orElseThrow();
    }

    private static SourceOperations.Section discussion(SourceOperations.Snapshot snapshot) {
        return snapshot.sections().stream()
                .filter(section -> section.scope().equals("discussion"))
                .findFirst()
                .orElseThrow();
    }

    private ProviderUser person(IdentityProvider provider, long id, String login) {
        var user = userRepository.saveAndFlush(TestUserFactory.createUser(id, login, provider));
        TestUserFactory.ensureAccountForUser(fixtureSql, accountRepository, identities, user);
        fixtureRows.update("UPDATE account SET ai_choice='CLOUD', ai_choice_at=now() WHERE id=?", accountId(user));
        return user;
    }

    private void list(long workspace, long connected, Place place, Set<Long> readers) {
        sync.recordRepositoryReaders(
                sync.beginReadersProof(workspace, connected, place.nativeId(), place.serverId()),
                new ReaderListing.Listed(readers));
    }

    private PullRequest checked(long id, String name, String conclusion, Instant finished) {
        var run = new HeadCheckRuns.Run(
                name,
                null,
                conclusion,
                true,
                null,
                finished.minusSeconds(90),
                finished,
                new HeadCheckRuns.Occurrence(HeadCheckRuns.Kind.CHECK_RUN, name, null, "completed", conclusion));
        return Objects.requireNonNull(transactions.execute(status -> {
            var pull = pulls.findById(id).orElseThrow();
            pull.observeHeadCheckRuns(new HeadCheckRuns(
                    Objects.requireNonNull(pull.getHeadRefOid()), List.of(run), true, finished, null));
            return pulls.saveAndFlush(pull);
        }));
    }

    private void inline(PullRequest pull, ProviderUser author) {
        var thread = new PullRequestReviewThread();
        thread.setNativeId(872005L);
        thread.setServerId(pull.getServerId());
        thread.setNodeId("route-thread");
        thread.setPullRequest(pull);
        var comment = new PullRequestReviewComment();
        comment.setNativeId(872006L);
        comment.setServerId(pull.getServerId());
        comment.setPullRequest(pull);
        comment.setThread(threads.saveAndFlush(thread));
        comment.setAuthor(author);
        comment.setPath("src/routes.ts");
        comment.setLine(18);
        comment.setSide(PullRequestReviewComment.Side.RIGHT);
        comment.setCommitId(pull.getHeadRefOid());
        comment.setBody("An unknown route opens the default map.");
        comment.setCreatedAt(Instant.parse("2026-06-08T11:05:00Z"));
        comment.setHtmlUrl(pull.getHtmlUrl() + "#discussion_r872006");
        var submitted = new PullRequestReview();
        submitted.setServerId(pull.getServerId());
        submitted.setNativeId(872007L);
        submitted.setPullRequest(pull);
        submitted.setAuthor(author);
        submitted.setState(PullRequestReview.State.COMMENTED);
        submitted.setSubmittedAt(comment.getCreatedAt());
        comment.setReview(reviews.saveAndFlush(submitted));
        comments.saveAndFlush(comment);
    }

    private static <T> T in(long workspace, Supplier<T> read) {
        return OrganizationJobs.workspace(workspace).call(read::get);
    }
}
