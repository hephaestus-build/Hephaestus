package de.tum.cit.aet.hephaestus.context.integrations.github.entities.items;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AccessRule;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionVersion;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemReads;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ReadingContract;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.UserInfoDTO;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemText;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemReferences;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DiscussionEntries;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReaders.ReaderListing;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOccurrenceDTO;
import de.tum.cit.aet.hephaestus.context.entities.relations.ItemRelations;
import de.tum.cit.aet.hephaestus.context.evidence.capture.CapturedReferences;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.graphql.model.GHRepositoryPermission;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.ConnectedRepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.Repository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.RepositoryRepository;
import de.tum.cit.aet.hephaestus.context.integrations.github.entities.items.repository.collaborator.GitHubReaderRemovals;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.ScmWorkDetail;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.dto.TeamRefDTO;
import de.tum.cit.aet.hephaestus.context.sync.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.ProofReason;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.ServiceWorkspace;
import de.tum.cit.aet.hephaestus.testconfig.ServiceWorkspace.SelectedByTest;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.testconfig.SqlStatementCounter;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.ToolRows;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Whom Hephaestus lets read the work of a GitHub repository, from the lists that GitHub gave each workspace. */
class GitHubReadAccessIntegrationTest extends AbstractWorkspaceIntegrationTest implements ServiceWorkspace {
    @Override
    public long serviceWorkspaceId() {
        return Objects.requireNonNull(workspace.getId());
    }

    private static final Instant MERGED = Instant.parse("2026-03-04T12:00:00Z");
    /** The last commit of a change that {@link StoredWorkFixtures} stores. */
    private static final String HEAD = "b".repeat(40);

    @Autowired
    private RepositoryReadAccess access;

    @Autowired
    private ItemReaders readers;

    @Autowired
    private ItemText text;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private ItemRelations relations;

    @Autowired
    private SyncTargetProvider syncTargets;

    @Autowired
    private GitHubReaderRemovals removals;

    @Autowired
    private RepositoryRepository repositories;

    @Autowired
    private ConnectedRepositoryRepository monitors;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private ScmWorkDetail details;

    @Autowired
    private ScmItemReferences references;

    @Autowired
    private SqlReadMeasurement reads;

    private final AtomicLong nativeIds = new AtomicLong(310_000);

    private IdentityProvider provider = new IdentityProvider();
    private Workspace workspace = new Workspace();
    private ProviderUser reader = new ProviderUser();

    private enum UnrecognizedRole {
        UNKNOWN
    }

    @Test
    void repositoryFactsNeedRecentVisibleWorkAndDistinctLinkedPeople(
            @Autowired IdentityRepository identities,
            @Autowired SqlStatementCounter statements,
            @Autowired GitHubSelection selection) {
        var repository = repository(Repository.Visibility.PRIVATE);
        monitor(workspace, repository);
        listed(workspace, repository, reader);
        var pull = merged(repository, user("merger"));
        long space = id(workspace);
        long source = WorkspaceTestFixtures.sourceId(space);
        var root = StoredWorkFixtures.selectPlace(space, source, id(repository));
        var now = Instant.now().minus(Duration.ofHours(1));
        StoredWorkFixtures.change(fixtureRows, pull, Map.of("created_at", Timestamp.from(now)));
        var second = user("second");
        var other = StoredWorkFixtures.work(fixtureRows, pull.place(), true, 43, "Second", null, id(second), now);
        var issue = StoredWorkFixtures.work(fixtureRows, pull.place(), false, 17, "Issue", null, null, now);
        for (var work : List.of(pull, other, issue)) {
            StoredWorkFixtures.change(fixtureRows, work, Map.of("node_id", "node-" + work.id()));
            work.select(space, source);
        }
        var view = readers.bind(space, source, accountId(reader), ItemReaders.Purpose.VIEW);
        var place = ItemParts.Address.item(root.kind().value(), Long.toString(root.itemId()));
        assertThat(((ItemParts.Content) view.open(place)).value().fields())
                .containsEntry("recentIssue", "true")
                .doesNotContainKeys("severalChangeAuthors", "recentMerges", "recentSquashMerges");
        TestUserFactory.ensureAccountForUser(fixtureSql, accountRepository, identities, second);
        var withFiles = statements.measure(() -> view.open(place));
        assertThat(((ItemParts.Content) withFiles.value()).value().fields())
                .containsEntry("severalChangeAuthors", "true");
        assertThat(withFiles.sql()).anyMatch(sql -> sql.contains("merge_commit_sha"));

        assertThat(systemFacts(selection, root, Set.of(Feature.ISSUES)))
                .containsExactlyInAnyOrderEntriesOf(Map.of("recentIssue", "true"));
        var withoutFiles = statements.measure(() -> systemFacts(selection, root, Set.of(Feature.CHANGES)));
        assertThat(withoutFiles.value()).containsExactlyInAnyOrderEntriesOf(Map.of("severalChangeAuthors", "true"));
        assertThat(withoutFiles.sql()).noneMatch(sql -> sql.contains("merge_commit_sha"));
        assertThat(systemFacts(selection, root, Set.of(Feature.FILES))).isEmpty();
        assertThat(systemFacts(selection, root, Set.of())).isEmpty();

        for (var work : List.of(other, issue))
            StoredWorkFixtures.change(
                    fixtureRows, work, Map.of("created_at", Timestamp.from(now.minus(Duration.ofDays(91)))));
        assertThat(((ItemParts.Content) view.open(place)).value().fields())
                .doesNotContainKeys("severalChangeAuthors", "recentIssue");
        listed(workspace, repository);
        assertThat(view.open(place)).isEqualTo(ItemParts.Gap.REFUSED);
    }

    private static Map<String, String> systemFacts(GitHubSelection selection, ItemRef root, Set<Feature> allowed) {
        var request = new AccessRule.Request("REVIEW", Set.of());
        ItemReads.Grants grants = mock();
        when(grants.check(request))
                .thenReturn(new AccessRule.Reader(
                        root.workspaceId(),
                        Objects.requireNonNull(root.connectionId()),
                        0,
                        "https://work.example",
                        new ConnectionVersion(1, 1),
                        Set.of()));
        ItemReads.Source<Map<String, String>, Void, GitHubScope> facts = mock();
        String id = Long.toString(root.itemId());
        when(facts.get(any(), eq(id)))
                .thenAnswer(
                        call -> Optional.of(selection.repositoryFacts(call.getArgument(0), root.itemId(), allowed)));
        return new ItemReads<>(grants, selection, facts).get(request, id).orElseThrow();
    }

    /** The facts count only what each reader of the reviewed change can open. */
    @Test
    void aReviewReadsTheFactsOfTheRepositoryOfItsChangeAndOfNoOther(@Autowired IdentityRepository identities) {
        var repository = repository(Repository.Visibility.PRIVATE);
        monitor(workspace, repository);
        listed(workspace, repository, reader);
        var pull = merged(repository, user("merger"));
        long space = id(workspace);
        long source = WorkspaceTestFixtures.sourceId(space);
        var root = StoredWorkFixtures.selectPlace(space, source, id(repository));
        var now = Instant.now().minus(Duration.ofHours(1));
        StoredWorkFixtures.change(fixtureRows, pull, Map.of("created_at", Timestamp.from(now)));
        var second = user("second");
        TestUserFactory.ensureAccountForUser(fixtureSql, accountRepository, identities, second);
        var other = StoredWorkFixtures.work(fixtureRows, pull.place(), true, 43, "Second", null, id(second), now);
        var issue = StoredWorkFixtures.work(fixtureRows, pull.place(), false, 17, "Issue", null, null, now);
        for (var work : List.of(pull, other, issue))
            StoredWorkFixtures.change(fixtureRows, work, Map.of("node_id", "node-" + work.id()));
        other.select(space, source);
        issue.select(space, source);
        var change = StoredWorkFixtures.selectWork(space, root.itemId(), pull.id());
        fixtureRows.update("UPDATE workspace SET practices_enabled=true WHERE id=?", space);
        var review = readers.review(space, source, change.kind().value(), Long.toString(change.itemId()), HEAD)
                .reader();
        var home = new ItemParts.Follow(
                ItemParts.Address.item(change.kind().value(), Long.toString(change.itemId())),
                "contained_in",
                false,
                new ItemParts.Page(0, 10));
        var place = ItemParts.Address.item(root.kind().value(), Long.toString(root.itemId()));
        assertThat(relations.follow(review, home).items())
                .extracting(item -> item.address())
                .containsExactly(place);
        assertThat(((ItemParts.Content) review.open(place)).value().fields())
                .containsEntry("severalChangeAuthors", "true")
                .containsEntry("recentIssue", "true");

        var elsewhere = repository(Repository.Visibility.PRIVATE);
        monitor(workspace, elsewhere);
        var otherRoot = StoredWorkFixtures.selectPlace(space, source, id(elsewhere));
        assertThat(review.open(ItemParts.Address.item(otherRoot.kind().value(), Long.toString(otherRoot.itemId()))))
                .isEqualTo(ItemParts.Gap.REFUSED);
    }

    @Test
    void theFourReadsLoseAccessTogetherWhenTheRepositoryListingChanges() {
        var repository = repository(Repository.Visibility.PRIVATE);
        monitor(workspace, repository);
        var pull = merged(repository, user("merger"));
        var issue = StoredWorkFixtures.work(fixtureRows, pull.place(), false, 17, "The route", "The page is missing");
        StoredWorkFixtures.change(fixtureRows, pull, Map.of("node_id", "PR_node"));
        StoredWorkFixtures.change(fixtureRows, issue, Map.of("node_id", "I_node"));
        long space = id(workspace);
        long source = WorkspaceTestFixtures.sourceId(space);
        var root = StoredWorkFixtures.selectPlace(space, source, id(repository));
        var change = StoredWorkFixtures.selectWork(space, root.itemId(), pull.id());
        var linked = StoredWorkFixtures.selectWork(space, root.itemId(), issue.id());
        listed(workspace, repository, reader);
        var view = readers.bind(space, source, accountId(reader), ItemReaders.Purpose.VIEW);
        var page = new ItemParts.Page(0, 10);
        long decision = review(pull, "CHANGES_REQUESTED");
        fixtureRows.update("UPDATE github.review SET submitted_at=? WHERE id=?", Timestamp.from(MERGED), decision);
        var decisions = ItemParts.Address.item(change.kind().value(), Long.toString(change.itemId()))
                .parts(PartType.REVIEW);
        var inPull = new ItemParts.Search(decisions, "CHANGES_REQUESTED", page);
        var members = view.search(inPull).items();
        assertThat(members).hasSize(1);
        var member = members.getFirst().whole();
        String account = Long.toString(reader.getNativeId());
        assertThat(member.partKey().orElseThrow()).isNotEqualTo(account);
        assertThat(view.search(new ItemParts.Search(decisions, account, page)).items())
                .isEmpty();
        var references = new CapturedReferences();
        var cited = (ItemParts.Content) references.during(() -> view.open(member));
        assertThat(references.entries())
                .containsExactly(new DiscussionEntries.Entry(
                        DiscussionEntries.Kind.REVIEW_DECISION,
                        Long.parseLong(member.partKey().orElseThrow())));
        assertThat(cited.value().parts()).singleElement().satisfies(decided -> {
            assertThat(decided.partType()).isEqualTo(PartType.REVIEW);
            assertThat(decided.fields())
                    .containsEntry("state", "CHANGES_REQUESTED")
                    .doesNotContainKey("author")
                    .doesNotContainValue(account);
            assertThat(decided.by()).isNotNull();
        });
        // The list is complete only after all reviews were read once, and while it shows each of them.
        var before = (ItemParts.Content) view.open(decisions);
        assertThat(before.gap()).contains(ItemParts.Gap.INCOMPLETE);
        assertThat(before.missing()).contains("reviews from before Hephaestus read this pull request whole");
        fixtureRows.update(
                "UPDATE github.pull_request SET reviews_read_whole_at=? WHERE id=?", Timestamp.from(MERGED), pull.id());
        var whole = (ItemParts.Content) view.open(decisions);
        assertThat(whole.gap()).isEmpty();
        assertThat(whole.value().parts()).hasSize(1);
        assertThat(view.search(inPull).gap()).isEmpty();
        fixtureRows.update("UPDATE github.review SET author_id=NULL WHERE id=?", decision);
        var hidden = (ItemParts.Content) view.open(decisions);
        assertThat(hidden.value().parts()).isEmpty();
        assertThat(hidden.missing()).contains("reviews whose writer is erased or not known");
        fixtureRows.update("UPDATE github.review SET author_id=? WHERE id=?", id(reader), decision);
        var parentPage = ItemParts.Address.item(member.kind(), member.item());
        var pageLink = view.link(parentPage).orElseThrow();
        assertThat(view.resolve(pageLink).orElseThrow().item()).isEqualTo(member.item());
        assertThat(pageLink.getPath()).contains("/pull/");
        var find = new ItemParts.Find(change.kind().value(), "restore", page);
        var body = new ItemParts.Find(change.kind().value(), "URL", page);
        assertThat(view.find(body).items()).isEmpty();
        var places = Map.of("text", "Restore the route\n\nRead the route from the URL.");
        transactions.executeWithoutResult(
                status -> text.stored(change, PartType.TEXT, MERGED.toString(), List.of(), places));
        fixtureRows.update("UPDATE github.pull_request SET draft=NULL WHERE id=?", pull.id());
        var missingDraft = view.find(find).items().getFirst();
        assertThat(((ItemParts.Content) view.open(missingDraft)).value().fields())
                .doesNotContainKey("draft");
        fixtureRows.update("UPDATE github.pull_request SET draft=false WHERE id=?", pull.id());
        assertThat(view.open(missingDraft)).isEqualTo(ItemParts.Gap.UNAVAILABLE);
        var candidates = view.find(find);
        assertThat(candidates.items()).hasSize(1);
        var description = candidates.items().getFirst();
        assertThat(view.find(body).items()).containsExactly(description);
        StoredWorkFixtures.change(fixtureRows, pull, Map.of("body", "A different route."));
        assertThat(view.find(body).items()).isEmpty();
        StoredWorkFixtures.change(fixtureRows, pull, Map.of("body", "Read the route from the URL."));
        transactions.executeWithoutResult(
                status -> text.stored(change, PartType.TEXT, MERGED.toString(), List.of(), places));
        assertThat(view.find(body).items()).containsExactly(description);
        assertThat(description.item()).isEqualTo(Long.toString(change.itemId()));
        var checks =
                ItemParts.Address.item(description.kind(), description.item()).parts(PartType.CI_JOB);
        var previousHead = (ItemParts.Content) view.open(checks);
        assertThat(previousHead.gap()).contains(ItemParts.Gap.INCOMPLETE);
        assertThat(previousHead.value().fields()).doesNotContainKey("state");
        StoredWorkFixtures.change(fixtureRows, pull, Map.of("checks_sha", HEAD, "checks_state", "FAILURE"));
        assertThat(view.open(checks.at(previousHead.value().version()))).isEqualTo(ItemParts.Gap.UNAVAILABLE);
        // The state of all jobs together is a field of the answer for the jobs. It is not a job.
        var failed = (ItemParts.Content) view.open(checks);
        assertThat(failed.value().fields()).containsEntry("state", "FAILURE");
        assertThat(failed.gap()).contains(ItemParts.Gap.INCOMPLETE);
        var failure = view.search(new ItemParts.Search(checks, "FAILURE", page));
        assertThat(failure.items()).isEmpty();
        assertThat(failure.gap()).contains(ItemParts.Gap.INCOMPLETE);
        assertThat(view.open(description)).isInstanceOf(ItemParts.Content.class);
        assertThat(((ItemParts.Content) view.open(description)).value().fields())
                .containsEntry("draft", "false");
        // Each part type of the change answers as the one reading contract says.
        ReadingContract.item(view, description);
        var search = new ItemParts.Search(description.parts(PartType.TEXT), "URL", page);
        assertThat(view.search(search).items()).singleElement().satisfies(hit -> {
            assertThat(hit.item()).isEqualTo(description.item());
            assertThat(hit.part()).contains(ItemContent.PartRef.of(PartType.TEXT, "text"));
            assertThat(hit.location()).isPresent();
        });
        var target = ItemParts.Address.item(linked.kind().value(), Long.toString(linked.itemId()));
        relations.replace(space, source, description, "closes", List.of(new ItemRelations.Target(target, "body")));
        var follow = new ItemParts.Follow(description, "closes", false, page);
        assertThat(relations.follow(view, follow).items())
                .extracting(item -> item.address().item())
                .containsExactly(Long.toString(linked.itemId()));
        fixtureRows.update("UPDATE workspace SET practices_enabled=true WHERE id=?", space);
        var review = readers.review(
                space,
                source,
                description.kind(),
                description.item(),
                description.version().orElseThrow());
        assertThat(review.reader().open(target)).isInstanceOf(ItemParts.Content.class);
        assertThat(relations.follow(review.reader(), follow).items())
                .extracting(item -> item.address().item())
                .containsExactly(target.item());

        var other = repository(Repository.Visibility.PRIVATE);
        monitor(workspace, other);
        listed(workspace, other, reader);
        var privateChange = merged(other, user("other-merger"));
        StoredWorkFixtures.change(fixtureRows, privateChange, Map.of("node_id", "PR_other"));
        var otherRoot = StoredWorkFixtures.selectPlace(space, source, id(other));
        var privateItem = StoredWorkFixtures.selectWork(space, otherRoot.itemId(), privateChange.id());
        var privateText = ItemParts.Address.item(privateItem.kind().value(), Long.toString(privateItem.itemId()))
                .part(PartType.TEXT, "text");
        assertThat(view.open(privateText)).isInstanceOf(ItemParts.Content.class);
        assertThat(review.reader().open(privateText)).isEqualTo(ItemParts.Gap.REFUSED);
        listed(workspace, other);

        listed(workspace, repository);
        assertThat(view.find(find).items()).isEmpty();
        assertThat(view.find(body).items()).isEmpty();
        assertThat(view.open(description)).isEqualTo(ItemParts.Gap.REFUSED);
        assertThat(view.open(checks)).isEqualTo(ItemParts.Gap.REFUSED);
        assertThat(view.search(search).gap()).contains(ItemParts.Gap.REFUSED);
        assertThat(relations.follow(view, follow).gap()).contains(ItemParts.Gap.REFUSED);
        StoredWorkFixtures.change(fixtureRows, pull, Map.of("authored_text_erased", true));
        assertThat(fixtureRows.queryForObject(
                        "SELECT words IS NULL AND link_keys IS NULL FROM item_connection"
                                + " WHERE workspace_id=? AND connection_id=? AND item_id=?",
                        Boolean.class,
                        space,
                        source,
                        change.itemId()))
                .isTrue();
    }

    @Test
    void aReviewIsAPartOfItsPullRequestAndOnlyItsSubmittedWordsAreReadable() {
        var repository = repository(Repository.Visibility.PRIVATE);
        monitor(workspace, repository);
        var pull = merged(repository, user("merger"));
        StoredWorkFixtures.change(fixtureRows, pull, Map.of("node_id", "PR_node"));
        long space = id(workspace);
        long source = WorkspaceTestFixtures.sourceId(space);
        var root = StoredWorkFixtures.selectPlace(space, source, id(repository));
        var change = StoredWorkFixtures.selectWork(space, root.itemId(), pull.id());
        long decision = review(pull, "PENDING");
        fixtureRows.update("UPDATE github.review SET body=?,commit_id=? WHERE id=?", "Add coverage", HEAD, decision);
        listed(workspace, repository, reader);
        var view = readers.bind(space, source, accountId(reader), ItemReaders.Purpose.VIEW);
        var page = new ItemParts.Page(0, 10);
        var decisions = ItemParts.Address.item(change.kind().value(), Long.toString(change.itemId()))
                .parts(PartType.REVIEW);
        var inPull = new ItemParts.Search(decisions, "coverage", page);
        fixtureRows.update("UPDATE github.review SET state=? WHERE id=?", "CHANGES_REQUESTED", decision);
        assertThat(view.search(inPull).items()).isEmpty();
        fixtureRows.update("UPDATE github.review SET submitted_at=? WHERE id=?", Timestamp.from(MERGED), decision);
        var members = view.search(inPull).items();
        assertThat(members).hasSize(1);
        var member = members.getFirst().whole();
        String account = Long.toString(reader.getNativeId());
        assertThat(member.partKey().orElseThrow()).isNotEqualTo(account);
        assertThat(view.search(new ItemParts.Search(decisions, account, page)).items())
                .isEmpty();
        var references = new CapturedReferences();
        var cited = (ItemParts.Content) references.during(() -> view.open(member));
        assertThat(references.entries())
                .containsExactly(new DiscussionEntries.Entry(
                        DiscussionEntries.Kind.REVIEW_DECISION,
                        Long.parseLong(member.partKey().orElseThrow())));
        assertThat(cited.value().parts()).singleElement().satisfies(decided -> {
            assertThat(decided.partType()).isEqualTo(PartType.REVIEW);
            assertThat(decided.fields())
                    .containsEntry("state", "CHANGES_REQUESTED")
                    .doesNotContainKey("author")
                    .doesNotContainValue(account);
            assertThat(decided.by()).isNotNull();
        });
        var parentPage = ItemParts.Address.item(member.kind(), member.item());
        var pageLink = view.link(parentPage).orElseThrow();
        assertThat(view.resolve(pageLink).orElseThrow().item()).isEqualTo(member.item());
        assertThat(pageLink.getPath()).contains("/pull/");
        var link = view.link(member).orElseThrow();
        assertThat(link.getFragment())
                .isEqualTo("pullrequestreview-" + member.partKey().orElseThrow());
        assertThat(view.match(link)).hasValueSatisfying(part -> {
            assertThat(part.item()).isEqualTo(Long.toString(change.itemId()));
            assertThat(part.partType()).contains(PartType.REVIEW);
            assertThat(part.partKey()).isEqualTo(member.partKey());
        });
        assertThat(cited.value().parts()).singleElement().satisfies(decided -> {
            assertThat(decided.content()).isEqualTo("Add coverage");
            assertThat(decided.fields()).containsEntry("commit", HEAD).containsEntry("byAuthor", "true");
        });
        fixtureRows.update("UPDATE github.review SET is_dismissed=? WHERE id=?", true, decision);
        assertThat(view.open(member))
                .as("the decision changed since it was read")
                .isEqualTo(ItemParts.Gap.UNAVAILABLE);
        var dismissed = view.open(member.now());
        assertThat(((ItemParts.Content) dismissed).value().parts())
                .singleElement()
                .satisfies(part -> assertThat(part.fields()).containsEntry("dismissed", "true"));
        listed(workspace, repository);
        assertThat(view.open(member)).isEqualTo(ItemParts.Gap.REFUSED);
        assertThat(view.match(link)).isEmpty();
        listed(workspace, repository, reader);
        fixtureRows.update("UPDATE github.review SET authored_text_erased=?,body=? WHERE id=?", true, null, decision);
        assertThat(view.open(member)).isEqualTo(ItemParts.Gap.UNAVAILABLE);
        assertThat(view.search(inPull).items()).isEmpty();
    }

    @Test
    void shouldShowNoWorkThatGitHubDeleted() {
        var repository = repository(Repository.Visibility.PRIVATE);
        monitor(workspace, repository);
        var pull = merged(repository, user("merger"));
        var issue = StoredWorkFixtures.work(fixtureRows, pull.place(), false, 17, "The route", "The page is missing");
        long space = id(workspace);
        long source = WorkspaceTestFixtures.sourceId(space);
        var root = StoredWorkFixtures.selectPlace(space, source, id(repository));
        listed(workspace, repository, reader);
        var view = readers.bind(space, source, accountId(reader), ItemReaders.Purpose.VIEW);
        for (var row : List.of(issue, pull)) {
            StoredWorkFixtures.change(fixtureRows, row, Map.of("node_id", "node-" + row.id()));
            var item = StoredWorkFixtures.selectWork(space, root.itemId(), row.id());
            var find = new ItemParts.Find(item.kind().value(), "", new ItemParts.Page(0, 10));
            var found = view.find(find).items();
            assertThat(found).hasSize(1);
            assertThat(view.open(found.getFirst())).isInstanceOf(ItemParts.Content.class);
            StoredWorkFixtures.change(fixtureRows, row, Map.of("deleted_at", Timestamp.from(Instant.now())));
            assertThat(view.find(find).items()).isEmpty();
            assertThat(view.open(found.getFirst())).isEqualTo(ItemParts.Gap.REFUSED);
        }
    }

    @Test
    void shouldFollowTheLastCompleteListingOfAPrivateRepository() {
        Repository repository = repository(Repository.Visibility.PRIVATE);
        monitor(workspace, repository);
        assertThat(confirmed()).as("no listing yet").isEmpty();

        listed(workspace, repository, reader);
        assertThat(confirmed()).as("a listing that names the reader").containsExactly(repository.getId());

        listed(workspace, repository);
        assertThat(confirmed()).as("the next listing, without the reader").isEmpty();
    }

    /** A reader can have no stored role. */
    @Test
    void shouldConfirmAReaderWhomOnlyTheListingOfReadersNames() {
        Repository repository = repository(Repository.Visibility.PRIVATE);
        monitor(workspace, repository);

        collaborators(repository, Map.of());
        listed(workspace, repository, reader);

        assertThat(confirmed()).containsExactly(repository.getId());
    }

    /** A grant that the listing does not name yet, such as one that came through a webhook, waits for the next one. */
    @Test
    void shouldNotTakeAStoredCollaboratorForAReaderOfAPrivateRepository() {
        Repository repository = repository(Repository.Visibility.PRIVATE);
        monitor(workspace, repository);

        collaborators(repository, Map.of(id(reader), GHRepositoryPermission.WRITE));
        listed(workspace, repository);

        assertThat(confirmed()).isEmpty();
    }

    @Test
    void shouldForgetAReaderWhomTheProviderRemovedSinceTheListing() {
        Repository left = repository(Repository.Visibility.PRIVATE);
        Repository kept = repository(Repository.Visibility.PRIVATE);
        monitor(workspace, left);
        monitor(workspace, kept);
        listed(workspace, left, reader);
        listed(workspace, kept, reader);

        removals.removedFromRepository(
                Objects.requireNonNull(provider.getId()), reader.getNativeId(), left.getNativeId());

        assertThat(confirmed()).containsExactly(kept.getId());
    }

    @Test
    void shouldConfirmNobodyFromAnOldListingOrOneThatStoppedOrWasRefused() {
        Repository old = repository(Repository.Visibility.PRIVATE);
        Repository stopped = repository(Repository.Visibility.PRIVATE);
        Repository refused = repository(Repository.Visibility.PRIVATE);
        ConnectedRepository monitorOfOld = monitor(workspace, old);
        ConnectedRepository monitorOfStopped = monitor(workspace, stopped);
        ConnectedRepository monitorOfRefused = monitor(workspace, refused);
        listed(workspace, old, reader);
        listed(workspace, stopped, reader);
        listed(workspace, refused, reader);
        assertThat(confirmed()).containsExactlyInAnyOrder(old.getId(), stopped.getId(), refused.getId());

        fixtureRows.update(
                "UPDATE github.connected_repository SET readers_synced_at = now() - interval '49 hours' WHERE workspace_id = ? AND id = ?",
                workspace.getId(),
                monitorOfOld.getId());
        record(monitorOfStopped, new ReaderListing.Stopped(ProofReason.LISTING_INCOMPLETE));
        record(monitorOfRefused, new ReaderListing.NotListable());

        assertThat(confirmed()).isEmpty();
    }

    @Nested
    class SeparateWorkspaces implements SelectedByTest {
        /** Each workspace reads with its own credential, so another workspace's listing proves nothing here. */
        @Test
        void shouldNotUseTheListingOfAnotherWorkspace() {
            Repository repository = repository(Repository.Visibility.PRIVATE);
            monitor(workspace, repository);
            Workspace other =
                    createWorkspace("other-readers", "Other readers", "other-readers", AccountType.ORG, reader);
            connectActivitySource(other, provider);
            monitor(other, repository);

            OrganizationJobs.workspace(Objects.requireNonNull(other.getId()))
                    .run(() -> listed(other, repository, reader));

            var here = OrganizationJobs.workspace(serviceWorkspaceId()).call(() -> confirmed());
            assertThat(here).as("the workspace without a listing").isEmpty();
            var there = OrganizationJobs.workspace(Objects.requireNonNull(other.getId()))
                    .call(() -> access.confirmedFor(id(other), accountId(reader)));
            assertThat(there).containsExactly(repository.getId());
        }
    }

    /** Shared activity shows a repository only when every member reads it. */
    @Test
    void shouldConfirmForSeveralAccountsOnlyWhereTheListingNamesThemAll() {
        ProviderUser second = user("second-reader");
        ensureMembership(workspace, second, Membership.WorkspaceRole.MEMBER);
        Repository both = repository(Repository.Visibility.PRIVATE);
        Repository one = repository(Repository.Visibility.PRIVATE);
        monitor(workspace, both);
        monitor(workspace, one);
        listed(workspace, both, reader, second);
        listed(workspace, one, reader);
        List<Long> accounts = List.of(accountId(reader), accountId(second));

        assertThat(access.confirmedForAll(id(workspace), List.of(id(both), id(one)), () -> accounts))
                .containsExactly(both.getId());
    }

    /** No listing names every reader of an internal repository, but each collaborator listed with a known role is one. */
    @Test
    void shouldKeepTheCollaboratorListForAnInternalRepository() {
        Repository named = repository(Repository.Visibility.INTERNAL);
        Repository other = repository(Repository.Visibility.INTERNAL);
        Repository unread = repository(Repository.Visibility.INTERNAL);
        record(monitor(workspace, named), new ReaderListing.NotListable());
        record(monitor(workspace, other), new ReaderListing.NotListable());
        record(monitor(workspace, unread), new ReaderListing.NotListable());
        collaborators(named, Map.of(id(reader), GHRepositoryPermission.WRITE));
        collaborators(other, Map.of());
        collaborators(unread, Map.of(id(reader), UnrecognizedRole.UNKNOWN));

        assertThat(confirmed()).containsExactly(named.getId());

        long source = WorkspaceTestFixtures.sourceId(id(workspace));
        assertThat(repositories.isConnected(id(workspace), source, id(named), true))
                .isTrue();
        fixtureRows.update(
                "UPDATE github.connected_repository SET proof_access_generation=proof_access_generation+1"
                        + " WHERE workspace_id=? AND native_id=?",
                id(workspace),
                named.getNativeId());
        assertThat(confirmed())
                .as("a recent collaborator list cannot restore a quarantined monitor")
                .isEmpty();
        assertThat(repositories.isConnected(id(workspace), source, id(named), true))
                .isFalse();
    }

    /** The page of a pull request reads GitHub's own tables, and nobody reads it after GitHub removed them. */
    @Test
    void shouldShowTheStoredHistoryOfAPullRequestAndStopOnRevocation() {
        var repo = repository(Repository.Visibility.PRIVATE);
        monitor(workspace, repo);
        listed(workspace, repo, reader);
        var merger = user("merger");
        var work = merged(repo, merger);
        var opened = open(work);
        fixtureRows.update(
                "INSERT INTO github.pull_request_assignee(pull_request_id,user_id) VALUES (?,?)",
                work.id(),
                id(merger));

        var one = reads.measure(() -> read(opened));
        assertThat(one.value().work().checks())
                .as("the stored checks are those of an earlier commit")
                .isNull();
        assertThat(one.value().assignees()).extracting(UserInfoDTO::id).containsExactly(merger.getId());
        assertThat(one.value().closedBy()).isNull();
        var merge = Objects.requireNonNull(one.value().merge());
        assertThat(merge.mergedAt()).isEqualTo(MERGED);
        assertThat(Objects.requireNonNull(merge.mergedBy()).id()).isEqualTo(merger.getId());
        assertThat(merge.mergeCommitSha()).isEqualTo("c".repeat(40));
        assertThat(one.value().history())
                .extracting(SourceOccurrenceDTO::kind)
                .containsExactly("PULL_REQUEST_MERGED", "PULL_REQUEST_OPENED");
        assertThat(one.value().earlier()).isFalse();

        for (int n = 1; n <= 100; n++)
            StoredWorkFixtures.message(fixtureRows, work, id(merger), "Note " + n, MERGED.minus(Duration.ofMinutes(n)));
        var many = reads.measure(() -> read(opened));
        assertThat(many.cost().statements()).isEqualTo(one.cost().statements());
        assertThat(many.value().history()).hasSize(100);
        assertThat(many.value().history().get(1))
                .extracting(SourceOccurrenceDTO::kind, SourceOccurrenceDTO::text)
                .containsExactly("COMMENTED", "Note 1");
        assertThat(many.value().earlier()).isTrue();

        assertThatThrownBy(() -> details.read(opened.item(), opened.account(), opened.reference(), "d".repeat(40)))
                .as("a page of an earlier commit")
                .isInstanceOf(EntityNotFoundException.class);
        removals.removedFromRepository(work.place().serverId(), reader.getNativeId(), repo.getNativeId());
        assertThatThrownBy(() -> read(opened)).isInstanceOf(EntityNotFoundException.class);
    }

    @Test
    void shouldShowAThreadWithoutTheCommentsThatTheirAuthorDidNotSubmit() {
        var repo = repository(Repository.Visibility.PRIVATE);
        monitor(workspace, repo);
        listed(workspace, repo, reader);
        var work = merged(repo, user("merger"));
        var opened = open(work);
        long thread = Objects.requireNonNull(fixtureRows.queryForObject(
                """
                INSERT INTO github.review_thread(native_id,server_id,pull_request_id,node_id,state,outdated)
                VALUES (?,?,?,'PRRT_7','RESOLVED',false) RETURNING id
                """, Long.class, nativeIds.incrementAndGet(), work.place().serverId(), work.id()));
        long submitted = review(work, "COMMENTED");
        long root = codeComment(work, thread, submitted, 1);
        codeComment(work, thread, submitted, 2);
        codeComment(work, thread, review(work, "PENDING"), 3);
        codeComment(work, thread, null, 4);
        fixtureRows.update("UPDATE github.review_thread SET root_comment_id=? WHERE id=?", root, thread);

        var shown = read(opened);

        assertThat(shown.history())
                .filteredOn(event -> event.kind().equals("CODE_COMMENTED"))
                .extracting(SourceOccurrenceDTO::text)
                .containsExactly("Turn 2", "Turn 1");
        assertThat(shown.discussions().partial()).isFalse();
        assertThat(shown.discussions().threads()).singleElement().satisfies(discussion -> {
            // The Mentor finds a thread by the id of GitHub, so the page names it by the same one.
            assertThat(discussion.id()).isEqualTo("PRRT_7");
            assertThat(discussion.resolved()).isTrue();
            assertThat(discussion.outdated()).isFalse();
            var position = Objects.requireNonNull(discussion.anchor());
            assertThat(position.sha()).isEqualTo(HEAD);
            assertThat(position.path()).isEqualTo("Route.java");
            assertThat(position.side().name()).isEqualTo("LEFT");
            assertThat(position.line()).isEqualTo(7);
            assertThat(discussion.comments()).extracting(reply -> reply.body()).containsExactly("Turn 1", "Turn 2");
        });
    }

    @Test
    void shouldNameTheRequestedTeamsAndWhoClosedAPullRequestAsTheyAreNow() {
        var repo = repository(Repository.Visibility.PRIVATE);
        monitor(workspace, repo);
        listed(workspace, repo, reader);
        var merger = user("merger");
        var work = merged(repo, merger);
        var opened = open(work);
        long source = WorkspaceTestFixtures.sourceId(id(workspace));
        var rows = new ToolRows(fixtureRows);
        long organization =
                rows.gitHubOrganization(id(workspace), source, work.place().serverId(), "readers");
        long team = rows.gitHubTeam(organization, null, "App", "VISIBLE");
        rows.gitHubAsks(work.id(), team);
        fixtureRows.update("""
                INSERT INTO github.requested_reviewer(pull_request_id,user_id,requested_at,requested_by_id)
                VALUES (?,?,?,?)
                """, work.id(), id(merger), Timestamp.from(MERGED.minusSeconds(30)), id(reader));

        var asked = read(opened).work();
        assertThat(asked.requestedTeams()).extracting(TeamRefDTO::id).containsExactly(team);
        assertThat(asked.reviewers()).singleElement().satisfies(request -> {
            assertThat(request.user().id()).isEqualTo(merger.getId());
            assertThat(request.requestedAt()).isEqualTo(MERGED.minusSeconds(30));
            assertThat(Objects.requireNonNull(request.requestedBy()).id()).isEqualTo(id(reader));
        });
        rows.gitHubHides(id(workspace), team, true);
        assertThat(read(opened).work().requestedTeams()).isEmpty();

        // GitHub closes what it merges: that is one event, not two.
        StoredWorkFixtures.change(
                fixtureRows,
                work,
                Map.of("closed_at", Timestamp.from(MERGED.plusMillis(100)), "closed_by_id", id(merger)));
        assertThat(kinds(opened)).contains("PULL_REQUEST_MERGED").doesNotContain("PULL_REQUEST_CLOSED");
        fixtureRows.update(
                "UPDATE github.pull_request SET state=?, merged=?, merged_at=? WHERE id=?",
                "CLOSED",
                false,
                null,
                work.id());
        assertThat(kinds(opened)).contains("PULL_REQUEST_CLOSED").doesNotContain("PULL_REQUEST_MERGED");
        // Reopened work shows its present state, also while the row still names the earlier close.
        StoredWorkFixtures.change(fixtureRows, work, Map.of("state", "OPEN"));
        assertThat(kinds(opened)).doesNotContain("PULL_REQUEST_CLOSED", "PULL_REQUEST_MERGED");
    }

    private record Opened(ItemRef item, ProviderReference.Visible reference, long account) {}

    /** The pull request as the reader opens it from a list. */
    private Opened open(StoredWorkFixtures.Work work) {
        long space = id(workspace);
        var root = StoredWorkFixtures.selectPlace(
                space, WorkspaceTestFixtures.sourceId(space), work.place().id());
        var item = StoredWorkFixtures.selectWork(space, root.itemId(), work.id());
        // A measured read is read-only, so it cannot create the account.
        long account = accountId(reader);
        var preview = Objects.requireNonNull(
                references.preview(space, account, List.of(item)).get(item.itemId()));
        assertThat(preview.revision()).isEqualTo(HEAD);
        return new Opened(item, (ProviderReference.Visible) preview.reference(), account);
    }

    private ScmWorkDetail.Read read(Opened opened) {
        return details.read(opened.item(), opened.account(), opened.reference(), HEAD)
                .orElseThrow();
    }

    private List<String> kinds(Opened opened) {
        return read(opened).history().stream().map(SourceOccurrenceDTO::kind).toList();
    }

    /** A pull request of the reader that {@code merger} merged. Its checks are of a commit before the last one. */
    private StoredWorkFixtures.Work merged(Repository repository, ProviderUser merger) {
        var place = new StoredWorkFixtures.Place(
                true,
                id(repository),
                repository.getServerId(),
                repository.getNativeId(),
                repository.getNameWithOwner(),
                repository.getHtmlUrl());
        var work = StoredWorkFixtures.work(
                fixtureRows,
                place,
                true,
                42,
                "Restore the route",
                "Read the route from the URL.",
                id(reader),
                MERGED.minus(Duration.ofDays(1)));
        StoredWorkFixtures.change(
                fixtureRows,
                work,
                Map.of(
                        "state",
                        "MERGED",
                        "merged",
                        true,
                        "merged_at",
                        Timestamp.from(MERGED),
                        "merged_by_id",
                        id(merger),
                        "merge_commit_sha",
                        "c".repeat(40),
                        "checks_sha",
                        "e".repeat(40),
                        "checks_state",
                        "SUCCESS",
                        "checks_observed_at",
                        Timestamp.from(MERGED)));
        return work;
    }

    private long review(StoredWorkFixtures.Work work, String state) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                """
                INSERT INTO github.review(native_id,server_id,pull_request_id,author_id,state,is_dismissed,body)
                VALUES (?,?,?,?,?,false,'') RETURNING id
                """, Long.class, nativeIds.incrementAndGet(), work.place().serverId(), work.id(), id(reader), state));
    }

    private long codeComment(StoredWorkFixtures.Work work, long thread, @Nullable Long review, int turn) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                """
                INSERT INTO github.review_comment(native_id,server_id,pull_request_id,thread_id,review_id,author_id,
                    created_at,line,original_line,path,side,commit_id,body)
                VALUES (?,?,?,?,?,?,?,7,4,'Route.java','LEFT',?,?) RETURNING id
                """,
                Long.class,
                nativeIds.incrementAndGet(),
                work.place().serverId(),
                work.id(),
                thread,
                review,
                id(reader),
                Timestamp.from(MERGED.plusSeconds(turn)),
                HEAD,
                "Turn " + turn));
    }

    @BeforeEach
    void connectGitHub(@Autowired IdentityRepository identities) {
        provider = ensureGitHubProvider();
        reader = user("reader");
        TestUserFactory.ensureAccountForUser(fixtureSql, accountRepository, identities, reader);
        workspace = createWorkspace("readers", "Readers", "readers", AccountType.ORG, reader);
        connectActivitySource(workspace, provider);
    }

    private ProviderUser user(String login) {
        return userRepository.save(TestUserFactory.createUser(nativeIds.incrementAndGet(), login, provider));
    }

    private void collaborators(Repository repository, Map<Long, ? extends Enum<?>> roles) {
        roles.forEach((user, role) -> fixtureRows.update(
                "INSERT INTO github.repository_collaborator (repository_id, user_id, permission) VALUES (?, ?, ?)",
                repository.getId(),
                user,
                role.name()));
        fixtureRows.update(
                "UPDATE github.repository SET readers_listed_at=? WHERE id=?",
                Timestamp.from(Instant.now()),
                repository.getId());
    }

    private Set<Long> confirmed() {
        return access.confirmedFor(id(workspace), accountId(reader));
    }

    private Repository repository(Repository.Visibility visibility) {
        long nativeId = nativeIds.incrementAndGet();
        Repository repository = new Repository();
        repository.setNativeId(nativeId);
        repository.setServerId(Objects.requireNonNull(provider.getId()));
        repository.setName("repository-" + nativeId);
        repository.setNameWithOwner("readers/repository-" + nativeId);
        repository.setHtmlUrl(provider.getServerUrl() + "/readers/repository-" + nativeId);
        repository.setVisibility(visibility);
        repository.setPrivate(visibility != Repository.Visibility.PUBLIC);
        repository.setDefaultBranch("main");
        return repositories.saveAndFlush(repository);
    }

    private ConnectedRepository monitor(Workspace target, Repository repository) {
        return monitors.saveAndFlush(ConnectedRepositoryFixtures.connectedRepository(
                target, repository.getNameWithOwner(), repository.getNativeId()));
    }

    /** One sync of {@code target} listed exactly {@code readers}. */
    private void listed(Workspace target, Repository repository, ProviderUser... readers) {
        record(
                monitors.findOneByWorkspaceIdAndConnectionIdAndNativeId(
                                id(target), WorkspaceTestFixtures.sourceId(id(target)), repository.getNativeId())
                        .orElseThrow(),
                new ReaderListing.Listed(
                        Arrays.stream(readers).map(ProviderUser::getNativeId).collect(Collectors.toSet())));
    }

    private void record(ConnectedRepository monitor, ReaderListing listing) {
        syncTargets.recordRepositoryReaders(
                syncTargets.beginReadersProof(
                        monitor.getWorkspaceId(),
                        monitor.getId(),
                        monitor.getNativeId(),
                        Objects.requireNonNull(provider.getId())),
                listing);
    }

    private static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
    }

    private static long id(Repository repository) {
        return Objects.requireNonNull(repository.getId());
    }

    private static long id(ProviderUser user) {
        return Objects.requireNonNull(user.getId());
    }
}
