package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.project;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.ProviderReference;
import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ReadingContract;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.UserInfoDTO;
import de.tum.cit.aet.hephaestus.context.entities.items.ItemText;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemReferences;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.CheckState;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.HeadPipelineDetails;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.DiscussionEntries;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReadAccess.Feature;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReaders.ReaderListing;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.SourceOccurrenceDTO;
import de.tum.cit.aet.hephaestus.context.entities.relations.ItemRelations;
import de.tum.cit.aet.hephaestus.context.evidence.WorkReads;
import de.tum.cit.aet.hephaestus.context.evidence.capture.CapturedReferences;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.group.MemberOrigin;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest.MergeRequestRepository;
import de.tum.cit.aet.hephaestus.context.queries.activity.overview.ScmWorkDetail;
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
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

/** Whom Hephaestus lets read the work of a GitLab project, from the lists that GitLab gave each workspace. */
class ProjectReadAccessIntegrationTest extends AbstractWorkspaceIntegrationTest implements ServiceWorkspace {
    @Override
    public long serviceWorkspaceId() {
        return Objects.requireNonNull(workspace.getId());
    }

    private static final AtomicLong NATIVE_IDS = new AtomicLong(610_000);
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
    private ItemRelations relations;

    @Autowired
    private WorkReads evidence;

    @Autowired
    private SyncTargetProvider syncTargets;

    @Autowired
    private ProjectRepository projects;

    @Autowired
    private ProjectMemberRepository members;

    @Autowired
    private ProjectObservationStore observations;

    @Autowired
    private ConnectedProjects connectedProjects;

    @Autowired
    private ConnectedProjectRepository connected;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    @Autowired
    private ScmWorkDetail details;

    @Autowired
    private ScmItemReferences references;

    @Autowired
    private MergeRequestRepository mergeRequests;

    @Autowired
    private SqlReadMeasurement reads;

    private IdentityProvider gitLab = new IdentityProvider();
    private Workspace workspace = new Workspace();
    private ProviderUser reader = new ProviderUser();

    @BeforeEach
    void connectGitLab(@Autowired IdentityRepository identities) {
        gitLab = ensureGitLabProvider();
        reader = user("project-reader");
        TestUserFactory.ensureAccountForUser(fixtureSql, accountRepository, identities, reader);
        workspace = createWorkspace("project-readers", "Readers", "readers", AccountType.ORG, reader);
        connectActivitySource(workspace, gitLab);
    }

    @Test
    void theSameReviewerAndApprovalOpenByOneOpaqueKeyWithinEachMergeRequest() {
        var reviewer = user("reviewer");
        var project = readable();
        var pull = merged(project, user("merger"));
        long space = Objects.requireNonNull(workspace.getId());
        long source = WorkspaceTestFixtures.sourceId(space);
        var root = StoredWorkFixtures.selectPlace(space, source, Objects.requireNonNull(project.getId()));
        var change = StoredWorkFixtures.selectWork(space, root.itemId(), pull.id());
        var view = readers.bind(space, source, accountId(reader), ItemReaders.Purpose.VIEW);
        var reviews = ItemParts.Address.item(change.kind().value(), Long.toString(change.itemId()))
                .parts(PartType.REVIEW);
        var page = new ItemParts.Page(0, 10);
        fixtureRows.update(
                "INSERT INTO gitlab.reviewer (merge_request_id,user_id,state,state_changed_at) VALUES (?,?,?,?)",
                pull.id(),
                id(reviewer),
                "REQUESTED_CHANGES",
                Timestamp.from(MERGED.minusSeconds(1)));
        var previous = view.search(new ItemParts.Search(reviews, "REQUESTED_CHANGES", page))
                .items()
                .getFirst();
        String account = Long.toString(reviewer.getNativeId());
        assertThat(previous.partKey().orElseThrow()).isNotEqualTo(account);
        assertThat(view.search(new ItemParts.Search(reviews, account, page)).items())
                .isEmpty();
        var approval = fixtureRows.queryForObject(
                "INSERT INTO gitlab.approval(merge_request_id,user_id,approved_at) VALUES(?,?,?) RETURNING id",
                Long.class,
                pull.id(),
                id(reviewer),
                Timestamp.from(MERGED));
        var all = view.search(new ItemParts.Search(reviews, "APPROVED", page)).items();
        assertThat(all).hasSize(1);
        var member = all.getFirst();
        assertThat(member.partKey()).isEqualTo(previous.partKey());
        assertThat(view.open(previous)).isEqualTo(ItemParts.Gap.UNAVAILABLE);
        var references = new CapturedReferences();
        var opened = (ItemParts.Content) references.during(() -> view.open(member));
        assertThat(references.entries())
                .containsExactly(new DiscussionEntries.Entry(
                        DiscussionEntries.Kind.REVIEW_DECISION, Objects.requireNonNull(approval)));
        assertThat(opened.value().parts()).singleElement().satisfies(review -> {
            assertThat(review.partType()).isEqualTo(PartType.REVIEW);
            assertThat(review.fields())
                    .containsEntry("state", "APPROVED")
                    .doesNotContainKey("author")
                    .doesNotContainValue(account);
            assertThat(review.content()).doesNotContain(account);
            assertThat(review.by()).isNotNull();
        });
        // GitLab gives no earlier decisions. Before one whole read, the current ones can be missing too.
        var unread = (ItemParts.Content) view.open(reviews);
        assertThat(unread.gap()).contains(ItemParts.Gap.INCOMPLETE);
        assertThat(unread.missing().orElseThrow()).startsWith("current decisions, and decisions from before");
        fixtureRows.update("UPDATE gitlab.merge_request SET reviews_read_whole=true WHERE id=?", pull.id());
        var read = (ItemParts.Content) view.open(reviews);
        assertThat(read.gap()).contains(ItemParts.Gap.INCOMPLETE);
        assertThat(read.missing().orElseThrow()).startsWith("decisions from before the current ones");
        var parentPage = ItemParts.Address.item(member.kind(), member.item());
        var pageLink = view.link(parentPage).orElseThrow();
        assertThat(view.resolve(pageLink).orElseThrow().item()).isEqualTo(member.item());
        assertThat(pageLink.getPath()).endsWith("/-/merge_requests/42");
        listed(workspace, project);
        assertThat(view.open(member)).isEqualTo(ItemParts.Gap.REFUSED);
    }

    @Test
    void repositoryFactsNeedRecentVisibleWorkAndDistinctLinkedPeople(
            @Autowired IdentityRepository identities, @Autowired SqlStatementCounter statements) {
        var project = readable();
        var pull = merged(project, user("merger"));
        long space = Objects.requireNonNull(workspace.getId());
        long source = WorkspaceTestFixtures.sourceId(space);
        var root = StoredWorkFixtures.selectPlace(space, source, Objects.requireNonNull(project.getId()));
        var now = Instant.now().minus(Duration.ofHours(1));
        StoredWorkFixtures.change(fixtureRows, pull, Map.of("created_at", Timestamp.from(now)));
        var second = user("second");
        var other = StoredWorkFixtures.work(fixtureRows, pull.place(), true, 43, "Second", null, id(second), now);
        var issue = StoredWorkFixtures.work(fixtureRows, pull.place(), false, 17, "Issue", null, null, now);
        for (var work : List.of(pull, other, issue)) work.select(space, source);
        StoredWorkFixtures.change(fixtureRows, issue, Map.of("confidential", true));
        var view = readers.bind(space, source, accountId(reader), ItemReaders.Purpose.VIEW);
        var place = ItemParts.Address.item(root.kind().value(), Long.toString(root.itemId()));
        assertThat(((ItemParts.Content) view.open(place)).value().fields()).doesNotContainKey("recentIssue");
        StoredWorkFixtures.change(fixtureRows, issue, Map.of("confidential", false));
        assertThat(((ItemParts.Content) view.open(place)).value().fields())
                .doesNotContainKeys("recentIssue", "severalChangeAuthors", "recentMerges", "recentSquashMerges");
        TestUserFactory.ensureAccountForUser(fixtureSql, accountRepository, identities, second);
        var withFiles = statements.measure(() -> view.open(place));
        assertThat(((ItemParts.Content) withFiles.value()).value().fields())
                .containsEntry("severalChangeAuthors", "true");
        assertThat(withFiles.sql()).anyMatch(sql -> sql.contains("merge_commit_sha"));

        fixtureRows.update("UPDATE gitlab.project SET repository_access=? WHERE id=?", "DISABLED", project.getId());
        var withoutFiles = statements.measure(() -> view.open(place));
        assertThat(((ItemParts.Content) withoutFiles.value()).value().fields())
                .containsEntry("severalChangeAuthors", "true");
        assertThat(withoutFiles.sql()).noneMatch(sql -> sql.contains("merge_commit_sha"));

        for (var work : List.of(other, issue))
            StoredWorkFixtures.change(
                    fixtureRows, work, Map.of("created_at", Timestamp.from(now.minus(Duration.ofDays(91)))));
        assertThat(((ItemParts.Content) view.open(place)).value().fields())
                .doesNotContainKeys("severalChangeAuthors", "recentIssue");
        listed(workspace, project);
        assertThat(view.open(place)).isEqualTo(ItemParts.Gap.REFUSED);
    }

    /** The facts count only what each reader of the reviewed change can open. */
    @Test
    void aReviewReadsTheFactsOfTheProjectOfItsChangeAndOfNoOther(@Autowired IdentityRepository identities) {
        var project = readable();
        var pull = merged(project, user("merger"));
        long space = Objects.requireNonNull(workspace.getId());
        long source = WorkspaceTestFixtures.sourceId(space);
        var root = StoredWorkFixtures.selectPlace(space, source, Objects.requireNonNull(project.getId()));
        var now = Instant.now().minus(Duration.ofHours(1));
        StoredWorkFixtures.change(fixtureRows, pull, Map.of("created_at", Timestamp.from(now)));
        var second = user("second");
        TestUserFactory.ensureAccountForUser(fixtureSql, accountRepository, identities, second);
        var other = StoredWorkFixtures.work(fixtureRows, pull.place(), true, 43, "Second", null, id(second), now);
        var issue = StoredWorkFixtures.work(fixtureRows, pull.place(), false, 17, "Issue", null, null, now);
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
                .doesNotContainKey("recentIssue");

        // A project that shows its merge requests to members only says nothing about them to each reader.
        for (var setting : List.of("merge_requests_access", "repository_access")) {
            fixtureRows.update("UPDATE gitlab.project SET " + setting + "='PRIVATE' WHERE id=?", project.getId());
            assertThat(((ItemParts.Content) review.open(place)).value().fields())
                    .containsOnlyKeys("name");
            fixtureRows.update("UPDATE gitlab.project SET " + setting + "='ENABLED' WHERE id=?", project.getId());
        }

        var elsewhere = readable();
        var otherRoot = StoredWorkFixtures.selectPlace(space, source, Objects.requireNonNull(elsewhere.getId()));
        assertThat(review.open(ItemParts.Address.item(otherRoot.kind().value(), Long.toString(otherRoot.itemId()))))
                .isEqualTo(ItemParts.Gap.REFUSED);
    }

    @Test
    void theFourReadsLoseAccessTogetherWhenTheProjectListingChanges() {
        var project = readable();
        var pull = merged(project, user("merger"));
        var issue = StoredWorkFixtures.work(fixtureRows, pull.place(), false, 17, "The route", "The page is missing");
        long space = Objects.requireNonNull(workspace.getId());
        long source = WorkspaceTestFixtures.sourceId(space);
        var root = StoredWorkFixtures.selectPlace(space, source, Objects.requireNonNull(project.getId()));
        var change = StoredWorkFixtures.selectWork(space, root.itemId(), pull.id());
        var linked = StoredWorkFixtures.selectWork(space, root.itemId(), issue.id());
        var view = readers.bind(space, source, accountId(reader), ItemReaders.Purpose.VIEW);
        var page = new ItemParts.Page(0, 10);
        var find = new ItemParts.Find(change.kind().value(), "restore", page);
        var body = new ItemParts.Find(change.kind().value(), "URL", page);
        assertThat(view.find(body).items()).isEmpty();
        var places = Map.of("text", "Restore the route\n\nRead the route from the URL.");
        transactions.executeWithoutResult(
                status -> text.stored(change, PartType.TEXT, MERGED.toString(), List.of(), places));
        fixtureRows.update("UPDATE gitlab.merge_request SET draft=NULL WHERE id=?", pull.id());
        var missingDraft = view.find(find).items().getFirst();
        assertThat(((ItemParts.Content) view.open(missingDraft)).value().fields())
                .doesNotContainKey("draft");
        fixtureRows.update("UPDATE gitlab.merge_request SET draft=false WHERE id=?", pull.id());
        assertThat(view.open(missingDraft)).isEqualTo(ItemParts.Gap.UNAVAILABLE);
        var candidates = view.find(find);
        assertThat(candidates.items()).hasSize(1);
        var description = candidates.items().getFirst();
        assertThat(view.find(body).items()).containsExactly(description);
        StoredWorkFixtures.change(fixtureRows, pull, Map.of("description", "A different route."));
        assertThat(view.find(body).items()).isEmpty();
        StoredWorkFixtures.change(fixtureRows, pull, Map.of("description", "Read the route from the URL."));
        transactions.executeWithoutResult(
                status -> text.stored(change, PartType.TEXT, MERGED.toString(), List.of(), places));
        assertThat(view.find(body).items()).containsExactly(description);
        assertThat(description.item()).isEqualTo(Long.toString(change.itemId()));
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

        var other = readable();
        var privateChange = merged(other, user("other-merger"));
        var otherRoot = StoredWorkFixtures.selectPlace(space, source, Objects.requireNonNull(other.getId()));
        var privateItem = StoredWorkFixtures.selectWork(space, otherRoot.itemId(), privateChange.id());
        var privateText = ItemParts.Address.item(privateItem.kind().value(), Long.toString(privateItem.itemId()))
                .part(PartType.TEXT, "text");
        assertThat(view.open(privateText)).isInstanceOf(ItemParts.Content.class);
        assertThat(review.reader().open(privateText)).isEqualTo(ItemParts.Gap.REFUSED);
        listed(workspace, other);

        project.setIssuesAccess(ProjectFeatureAccess.DISABLED);
        projects.saveAndFlush(project);
        featuresWereRead(project);
        assertThat(review.reader().open(target)).isEqualTo(ItemParts.Gap.REFUSED);
        project.setIssuesAccess(ProjectFeatureAccess.ENABLED);
        projects.saveAndFlush(project);
        featuresWereRead(project);
        assertThat(review.reader().open(target)).isInstanceOf(ItemParts.Content.class);
        StoredWorkFixtures.change(fixtureRows, issue, Map.of("confidential", true));
        assertThat(review.reader().open(target)).isEqualTo(ItemParts.Gap.REFUSED);
        assertThat(relations.follow(view, follow).items()).isEmpty();
        assertThat(view.find(new ItemParts.Find(linked.kind().value(), "route", page))
                        .items())
                .isEmpty();
        listed(workspace, project);
        assertThat(view.find(find).items()).isEmpty();
        assertThat(view.find(body).items()).isEmpty();
        assertThat(view.open(description)).isEqualTo(ItemParts.Gap.REFUSED);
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

    /** A change closes an issue, and the issue blocks another one. Each step asks for its own start again. */
    @Test
    void aReaderFollowsNoRelationOutOfAnItemThatTheyCannotOpen() {
        var project = readable();
        var pull = merged(project, user("merger"));
        long space = Objects.requireNonNull(workspace.getId());
        long source = WorkspaceTestFixtures.sourceId(space);
        var root = StoredWorkFixtures.selectPlace(space, source, Objects.requireNonNull(project.getId()));
        var change = StoredWorkFixtures.selectWork(space, root.itemId(), pull.id());
        var middle = StoredWorkFixtures.work(fixtureRows, pull.place(), false, 17, "Middle", "Words");
        var last = StoredWorkFixtures.work(fixtureRows, pull.place(), false, 18, "Last", "Words");
        var view = readers.bind(space, source, accountId(reader), ItemReaders.Purpose.VIEW);
        var start = ItemParts.Address.item(change.kind().value(), Long.toString(change.itemId()));
        var between = address(StoredWorkFixtures.selectWork(space, root.itemId(), middle.id()));
        var end = address(StoredWorkFixtures.selectWork(space, root.itemId(), last.id()));
        relations.replace(space, source, start.at(HEAD), "closes", List.of(new ItemRelations.Target(between, "body")));
        relations.replace(space, source, between.at("1"), "blocks", List.of(new ItemRelations.Target(end, "blocks")));
        var page = new ItemParts.Page(0, 10);
        var first = new ItemParts.Follow(start, "closes", false, page);
        var second = new ItemParts.Follow(between, "blocks", false, page);
        assertThat(relations.follow(view, first).items())
                .extracting(item -> item.address())
                .containsExactly(between);
        assertThat(relations.follow(view, second).items())
                .extracting(item -> item.address())
                .containsExactly(end);

        linked(space, start, between, "names-the-issue");
        linked(space, start, null, "names-nothing");
        var read = new WorkReads.Read(view, UUID.randomUUID(), WorkReads.Owner.TRACE);
        var happened = new WorkReads.History(start, Optional.empty(), Optional.empty(), page);
        assertThat(versions(evidence.history(read, happened)))
                .containsExactlyInAnyOrder("names-the-issue", "names-nothing");

        StoredWorkFixtures.change(fixtureRows, middle, Map.of("confidential", true));
        assertThat(versions(evidence.history(read, happened))).containsExactly("names-nothing");
        assertThat(relations.follow(view, first).items()).isEmpty();
        assertThat(relations.follow(view, second)).isEqualTo(ItemParts.Matches.gap(ItemParts.Gap.REFUSED));
        assertThat(relations
                        .follow(view, new ItemParts.Follow(end, "blocks", true, page))
                        .items())
                .isEmpty();
        assertThat(view.open(end)).isInstanceOf(ItemParts.Content.class);
    }

    private void linked(long space, ItemParts.Address item, ItemParts.@Nullable Address named, String version) {
        var id = UUID.randomUUID();
        fixtureRows.update("""
                INSERT INTO item_event(id, workspace_id, item_id, name, item_version, occurred_at, found_by)
                VALUES (?, ?, ?, 'edited', ?, now(), 'WEBHOOK')
                """, id, space, Long.parseLong(item.item()), version);
        if (named != null) fixtureRows.update("""
                    INSERT INTO item_event_change(workspace_id, event_id, n, field, side, item_id)
                    VALUES (?, ?, 1, 'closes', 'NEW', ?)
                    """, space, id, Long.parseLong(named.item()));
    }

    private static List<String> versions(WorkReads.Past past) {
        return ((WorkReads.Events) past)
                .events().stream().map(event -> event.version().orElse("")).toList();
    }

    private static ItemParts.Address address(ItemRef item) {
        return ItemParts.Address.item(item.kind().value(), Long.toString(item.itemId()));
    }

    /** GitLab names a member of an invited group too, whom no stored member row names. */
    @Test
    void shouldFollowTheLastCompleteListOfReadersWhenTheProjectIsPrivate() {
        var project = project(ProjectVisibility.PRIVATE);
        connect(workspace, project);
        assertThat(confirmed()).as("no list yet").isEmpty();

        listed(workspace, project, reader);
        assertThat(confirmed()).as("a list that names the reader").containsExactly(project.getId());

        listed(workspace, project);
        assertThat(confirmed()).as("the next list, without the reader").isEmpty();
    }

    @Test
    void shouldNotTakeAStoredMemberForAReaderWhenTheProjectIsPrivate() {
        var project = project(ProjectVisibility.PRIVATE);
        connect(workspace, project);
        completeMembers(project, reader);

        listed(workspace, project);

        assertThat(confirmed()).isEmpty();
    }

    @Test
    void shouldForgetTheReaderOfOneProjectWhenGitLabRemovedTheMember() {
        var left = project(ProjectVisibility.PRIVATE);
        var kept = project(ProjectVisibility.PRIVATE);
        for (var project : List.of(left, kept)) {
            connect(workspace, project);
            completeMembers(project, reader);
            listed(workspace, project, reader);
        }
        assertThat(confirmed()).containsExactlyInAnyOrder(left.getId(), kept.getId());

        transactions.executeWithoutResult(status -> members.deleteMember(left.getId(), id(reader)));

        assertThat(confirmed()).containsExactly(kept.getId());
    }

    @Test
    void shouldConfirmNobodyWhenTheListIsOldOrStoppedOrWasRefused() {
        var old = project(ProjectVisibility.PRIVATE);
        var stopped = project(ProjectVisibility.PRIVATE);
        var refused = project(ProjectVisibility.PRIVATE);
        for (var project : List.of(old, stopped, refused)) {
            connect(workspace, project);
            listed(workspace, project, reader);
        }
        assertThat(confirmed()).containsExactlyInAnyOrder(old.getId(), stopped.getId(), refused.getId());

        fixtureRows.update(
                "UPDATE gitlab.connected_project SET readers_synced_at = now() - interval '49 hours' WHERE workspace_id = ? AND id = ?",
                workspace.getId(),
                connected(workspace, old).getId());
        record(workspace, stopped, new ReaderListing.Stopped(ProofReason.LISTING_INCOMPLETE));
        record(workspace, refused, new ReaderListing.NotListable());

        assertThat(confirmed()).isEmpty();
    }

    @Nested
    class SeparateWorkspaces implements SelectedByTest {
        /** Each workspace reads with its own token, so the list of another workspace proves nothing here. */
        @Test
        void shouldNotUseTheListOfAnotherWorkspace() {
            var project = project(ProjectVisibility.PRIVATE);
            connect(workspace, project);
            var other = createWorkspace("other-project-readers", "Other", "other", AccountType.ORG, reader);
            OrganizationJobs.workspace(Objects.requireNonNull(other.getId())).run(() -> {
                connectActivitySource(other, gitLab);
                connect(other, project);
                listed(other, project, reader);
            });

            var here = OrganizationJobs.workspace(serviceWorkspaceId()).call(() -> confirmed());
            assertThat(here).as("the workspace without a list").isEmpty();
            var there = OrganizationJobs.workspace(Objects.requireNonNull(other.getId()))
                    .call(() -> access.confirmedFor(other.getId(), accountId(reader)));
            assertThat(there).containsExactly(project.getId());
        }
    }

    @Test
    void shouldConfirmForSeveralPeopleOnlyWhenTheListNamesThemAll() {
        var second = user("second-project-reader");
        ensureMembership(workspace, second, Membership.WorkspaceRole.MEMBER);
        var both = project(ProjectVisibility.PRIVATE);
        var one = project(ProjectVisibility.PRIVATE);
        connect(workspace, both);
        connect(workspace, one);
        listed(workspace, both, reader, second);
        listed(workspace, one, reader);
        var accounts = List.of(accountId(reader), accountId(second));

        assertThat(access.confirmedForAll(workspace.getId(), List.of(both.getId(), one.getId()), () -> accounts))
                .containsExactly(both.getId());
    }

    /** No list names every reader of an internal project, but each member whose role reads code is one of them. */
    @Test
    void shouldTakeTheMembersForReadersWhenTheProjectIsInternal() {
        var named = project(ProjectVisibility.INTERNAL);
        var unnamed = project(ProjectVisibility.INTERNAL);
        for (var project : List.of(named, unnamed)) {
            connect(workspace, project);
            record(workspace, project, new ReaderListing.NotListable());
        }
        completeMembers(named, reader);
        completeMembers(unnamed);
        assertThat(confirmed()).containsExactly(named.getId());

        fixtureRows.update(
                "UPDATE gitlab.connected_project SET proof_access_generation = proof_access_generation + 1 WHERE workspace_id = ? AND id = ?",
                workspace.getId(),
                connected(workspace, named).getId());

        assertThat(confirmed())
                .as("a list of members does not make up for a proof of an earlier connection")
                .isEmpty();
    }

    @Test
    void shouldApplyTheLevelOfEachFeatureWhenTheProjectIsPublic() {
        var membersOnly = project(ProjectVisibility.PUBLIC);
        membersOnly.setIssuesAccess(ProjectFeatureAccess.DISABLED);
        membersOnly.setMergeRequestsAccess(ProjectFeatureAccess.PRIVATE);
        projects.saveAndFlush(membersOnly);
        featuresWereRead(membersOnly);
        var unknownFiles = project(ProjectVisibility.PUBLIC);
        unknownFiles.setIssuesAccess(ProjectFeatureAccess.DISABLED);
        unknownFiles.setRepositoryAccess(null);
        projects.saveAndFlush(unknownFiles);
        featuresWereRead(unknownFiles);
        for (var project : List.of(membersOnly, unknownFiles)) {
            connect(workspace, project);
            completeMembers(project);
            confirmedPublic(project);
        }
        assertThat(features(membersOnly)).containsExactly(Feature.FILES);
        assertThat(features(unknownFiles)).containsExactly(Feature.CHANGES);

        completeMembers(membersOnly, reader);

        assertThat(features(membersOnly)).containsExactlyInAnyOrder(Feature.CHANGES, Feature.FILES);
    }

    /** The page of a merge request reads GitLab's own tables, and nobody reads it after GitLab's list names them no more. */
    @Test
    void shouldShowTheStoredHistoryOfAMergeRequestAndStopOnRevocation() {
        var project = readable();
        var merger = user("project-merger");
        var work = merged(project, merger);
        var opened = open(work);
        fixtureRows.update(
                "INSERT INTO gitlab.merge_request_assignee(merge_request_id,user_id) VALUES (?,?)",
                work.id(),
                id(merger));

        var one = reads.measure(() -> read(opened, HEAD));
        assertThat(one.value().assignees()).extracting(UserInfoDTO::id).containsExactly(id(merger));
        assertThat(one.value().closedBy()).isNull();
        var merge = Objects.requireNonNull(one.value().merge());
        assertThat(merge.mergedAt()).isEqualTo(MERGED);
        assertThat(Objects.requireNonNull(merge.mergedBy()).id()).isEqualTo(id(merger));
        assertThat(merge.mergeCommitSha()).isEqualTo("c".repeat(40));
        assertThat(one.value().history())
                .extracting(SourceOccurrenceDTO::kind)
                .containsExactly("PULL_REQUEST_MERGED", "PULL_REQUEST_OPENED");
        assertThat(one.value().earlier()).isFalse();

        for (int n = 1; n <= 100; n++)
            StoredWorkFixtures.message(fixtureRows, work, id(merger), "Note " + n, MERGED.minus(Duration.ofMinutes(n)));
        var many = reads.measure(() -> read(opened, HEAD));
        assertThat(many.cost().statements()).isEqualTo(one.cost().statements());
        assertThat(many.value().history()).hasSize(100);
        assertThat(many.value().history().get(1))
                .extracting(SourceOccurrenceDTO::kind, SourceOccurrenceDTO::text)
                .containsExactly("COMMENTED", "Note 1");
        assertThat(many.value().earlier()).isTrue();

        assertThatThrownBy(() -> read(opened, "d".repeat(40)))
                .as("a page of an earlier commit")
                .isInstanceOf(EntityNotFoundException.class);
        listed(workspace, project);
        assertThatThrownBy(() -> read(opened, HEAD)).isInstanceOf(EntityNotFoundException.class);
    }

    /** GitLab has no unsubmitted reviews: each stored note of a discussion is one that its readers see. */
    @Test
    void shouldShowEveryNoteOfADiscussionOnTheChanges() {
        var work = merged(readable(), user("project-merger"));
        var opened = open(work);
        discussion(work);

        var shown = read(opened, HEAD);

        assertThat(shown.history()).extracting(SourceOccurrenceDTO::kind).doesNotContain("REVIEW_COMMENTED");
        assertThat(shown.history())
                .filteredOn(event -> event.kind().equals("CODE_COMMENTED"))
                .extracting(SourceOccurrenceDTO::text)
                .containsExactly("Turn 3", "Turn 2", "Turn 1");
        assertThat(shown.discussions().partial()).isFalse();
        assertThat(shown.discussions().threads()).singleElement().satisfies(thread -> {
            // The Mentor finds a discussion by the id of GitLab, so the page names it by the same one.
            assertThat(thread.id()).isEqualTo("6a9c1750b37d");
            assertThat(thread.resolved()).isTrue();
            assertThat(thread.outdated()).isFalse();
            var position = Objects.requireNonNull(thread.anchor());
            assertThat(position.sha()).isEqualTo(HEAD);
            assertThat(position.path()).isEqualTo("Route.java");
            assertThat(position.side().name()).isEqualTo("LEFT");
            assertThat(position.line()).isEqualTo(7);
            assertThat(thread.comments())
                    .extracting(reply -> reply.body())
                    .containsExactly("Turn 1", "Turn 2", "Turn 3");
        });
    }

    @Test
    void shouldShowTheTestReportOnlyWhenItsPipelineIsOfTheLastCommit() {
        var work = merged(readable(), user("project-merger"));
        var opened = open(work);
        pipeline(work, "e".repeat(40));
        var earlier = read(opened, HEAD);
        assertThat(earlier.work().checks()).isNull();
        assertThat(earlier.testReport()).isNull();
        assertThat(earlier.pipelineUrl()).isNull();

        pipeline(work, HEAD);

        var current = read(opened, HEAD);
        assertThat(current.work().checks()).isEqualTo(CheckState.FAILURE);
        assertThat(current.pipelineUrl()).endsWith("/-/pipelines/31");
        var report = Objects.requireNonNull(current.testReport());
        assertThat(report.sha()).isEqualTo(HEAD);
        assertThat(report.total()).isEqualTo(5);
        assertThat(report.suites()).singleElement().satisfies(suite -> {
            assertThat(suite.name()).isEqualTo("unit");
            assertThat(suite.passed()).isEqualTo(2);
            assertThat(suite.failed()).isOne();
            assertThat(suite.skipped()).isOne();
            assertThat(suite.errors()).isOne();
        });
    }

    /** GitLab lets a person read a merge request without the files of its project. */
    @Test
    void shouldShowNothingOfTheFilesWhenTheRepositoryOfTheProjectIsDisabled() {
        var project = readable();
        var work = merged(project, user("project-merger"));
        var opened = open(work);
        pipeline(work, HEAD);
        discussion(work);
        var whole = read(opened, HEAD);
        assertThat(whole.headSha()).isEqualTo(HEAD);
        assertThat(whole.commits()).isNotNull();
        assertThat(whole.checkRuns()).isNotNull();
        assertThat(whole.discussions().threads()).isNotEmpty();

        fixtureRows.update("UPDATE gitlab.project SET repository_access=? WHERE id=?", "DISABLED", project.getId());

        assertThatThrownBy(() -> read(opened, HEAD))
                .as("a page that still names the commit")
                .isInstanceOf(EntityNotFoundException.class);
        var withoutFiles = read(opened, null);
        assertThat(withoutFiles.work().checks()).isNull();
        assertThat(withoutFiles.checkRuns()).isNull();
        assertThat(withoutFiles.pipelineUrl()).isNull();
        assertThat(withoutFiles.testReport()).isNull();
        assertThat(withoutFiles.headSha()).isNull();
        assertThat(withoutFiles.commitUrl()).isNull();
        assertThat(withoutFiles.sourceBranch()).isNull();
        assertThat(withoutFiles.commits()).isNull();
        assertThat(withoutFiles.changes()).isNull();
        assertThat(withoutFiles.discussions().threads()).isEmpty();
        assertThat(withoutFiles.history()).isNotEmpty().allSatisfy(event -> {
            assertThat(event.path()).isNull();
            assertThat(event.line()).isNull();
        });
        var merge = Objects.requireNonNull(withoutFiles.merge());
        assertThat(merge.mergeCommitSha()).isNull();
        assertThat(merge.mergedAt()).isEqualTo(MERGED);
    }

    private record Opened(ItemRef item, ProviderReference.Visible reference, long account) {}

    /** The merge request as the reader opens it from a list. */
    private Opened open(StoredWorkFixtures.Work work) {
        long space = Objects.requireNonNull(workspace.getId());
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

    private ScmWorkDetail.Read read(Opened opened, @Nullable String revision) {
        return details.read(opened.item(), opened.account(), opened.reference(), revision)
                .orElseThrow();
    }

    /** A private project whose last list names the reader. */
    private Project readable() {
        var project = project(ProjectVisibility.PRIVATE);
        connect(workspace, project);
        listed(workspace, project, reader);
        return project;
    }

    /** A merge request of the reader that {@code merger} merged. */
    private StoredWorkFixtures.Work merged(Project project, ProviderUser merger) {
        var place = new StoredWorkFixtures.Place(
                false,
                Objects.requireNonNull(project.getId()),
                project.getServerId(),
                project.getNativeId(),
                project.getPathWithNamespace(),
                Objects.requireNonNull(project.getWebUrl()));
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
                        "merged",
                        "merged_at",
                        Timestamp.from(MERGED),
                        "merge_user_id",
                        id(merger),
                        "merge_commit_sha",
                        "c".repeat(40)));
        return work;
    }

    /** A failed pipeline of this commit, with a report of its tests. */
    private void pipeline(StoredWorkFixtures.Work work, String sha) {
        var counts = new HeadPipelineDetails.Counts(5, 2, 1, 1, 1);
        transactions.executeWithoutResult(status -> {
            var change = mergeRequests.findById(work.id()).orElseThrow();
            change.observeHeadPipeline(sha, "FAILED", MERGED);
            change.setHeadPipeline(new HeadPipelineDetails(
                    sha,
                    "/" + work.place().path() + "/-/pipelines/31",
                    List.of(),
                    true,
                    new HeadPipelineDetails.Report(
                            counts, false, List.of(new HeadPipelineDetails.Suite("unit", counts)))));
        });
    }

    /** A resolved discussion with three notes of the reader on a line that the merge request removes. */
    private void discussion(StoredWorkFixtures.Work work) {
        long discussion = Objects.requireNonNull(
                fixtureRows.queryForObject("""
                INSERT INTO gitlab.discussion(native_id,server_id,merge_request_id,resolved)
                VALUES ('6a9c1750b37d',?,?,true) RETURNING id
                """, Long.class, work.place().serverId(), work.id()));
        for (int turn = 1; turn <= 3; turn++) {
            var at = Timestamp.from(MERGED.plusSeconds(turn));
            fixtureRows.update(
                    """
                    INSERT INTO gitlab.note(server_id,native_id,merge_request_id,discussion_id,author_id,body,
                        old_path,new_path,old_line,commit_sha,created_at,updated_at)
                    VALUES (?,?,?,?,?,?,'Route.java','Route.java',7,?,?,?)
                    """,
                    work.place().serverId(),
                    NATIVE_IDS.incrementAndGet(),
                    work.id(),
                    discussion,
                    id(reader),
                    "Turn " + turn,
                    HEAD,
                    at,
                    at);
        }
    }

    private Set<Long> confirmed() {
        return access.confirmedFor(workspace.getId(), accountId(reader));
    }

    private Set<Feature> features(Project project) {
        return Objects.requireNonNull(access.features(workspace.getId(), accountId(reader))
                .get(new RepositoryReadAccess.Source(
                        WorkspaceTestFixtures.sourceId(workspace.getId()), project.getId())));
    }

    private Project project(ProjectVisibility visibility) {
        var project = new Project();
        project.setNativeId(NATIVE_IDS.incrementAndGet());
        project.setServerId(Objects.requireNonNull(gitLab.getId()));
        project.setPathWithNamespace("readers/project-" + project.getNativeId());
        project.setName("project-" + project.getNativeId());
        project.setWebUrl("https://gitlab.com/" + project.getPathWithNamespace());
        project.setVisibility(visibility);
        project.setIssuesAccess(ProjectFeatureAccess.ENABLED);
        project.setMergeRequestsAccess(ProjectFeatureAccess.ENABLED);
        project.setRepositoryAccess(ProjectFeatureAccess.ENABLED);
        project = projects.saveAndFlush(project);
        featuresWereRead(project);
        return project;
    }

    /** Without the time of this read, nobody gets access. A save of the test's own copy takes the time away. */
    private void featuresWereRead(Project project) {
        fixtureRows.update(
                "UPDATE gitlab.project SET feature_access_read_at = ? WHERE id = ?",
                Timestamp.from(Instant.now()),
                project.getId());
    }

    private void connect(Workspace target, Project project) {
        fixtureSql
                .transactionsOf(target.getId())
                .executeWithoutResult(status -> assertThat(connectedProjects.add(
                                target.getId(),
                                WorkspaceTestFixtures.sourceId(target.getId()),
                                project.getPathWithNamespace(),
                                project.getNativeId()))
                        .isPresent());
    }

    private ConnectedProject connected(Workspace target, Project project) {
        return connected
                .findByWorkspaceIdAndConnectionIdAndNativeId(
                        target.getId(), WorkspaceTestFixtures.sourceId(target.getId()), project.getNativeId())
                .orElseThrow();
    }

    private void confirmedPublic(Project project) {
        fixtureRows.update(
                "UPDATE gitlab.connected_project c SET repository_visibility_confirmed_at = statement_timestamp(),"
                        + " public_observation_at = statement_timestamp(), proof_connection_id = s.connection_id,"
                        + " proof_access_generation = s.repository_access_generation FROM active_connection s"
                        + " WHERE s.workspace_id = c.workspace_id AND s.connection_id = c.connection_id"
                        + " AND s.server_id = c.server_id AND c.workspace_id=? AND c.id = ?",
                workspace.getId(),
                connected(workspace, project).getId());
    }

    /** A complete list of the project's members, who all have the role Reporter. */
    private void completeMembers(Project project, ProviderUser... listed) {
        var from = observations.databaseTime();
        transactions.executeWithoutResult(status -> {
            long generation = projects.findById(project.getId()).orElseThrow().getReadersGeneration();
            assertThat(observations.readersListed(project.getId(), from, generation))
                    .isTrue();
            for (var person : listed)
                members.store(project.getId(), id(person), MemberOrigin.DIRECT.name(), "REPORTER", null, null);
        });
    }

    private void listed(Workspace target, Project project, ProviderUser... readers) {
        record(
                target,
                project,
                new ReaderListing.Listed(
                        Arrays.stream(readers).map(ProviderUser::getNativeId).collect(Collectors.toSet())));
    }

    private void record(Workspace target, Project project, ReaderListing listing) {
        syncTargets.recordRepositoryReaders(
                syncTargets.beginReadersProof(
                        target.getId(),
                        connected(target, project).getId(),
                        project.getNativeId(),
                        project.getServerId()),
                listing);
    }

    private ProviderUser user(String login) {
        return userRepository.save(TestUserFactory.createUser(NATIVE_IDS.incrementAndGet(), login, gitLab));
    }

    private static long id(ProviderUser user) {
        return Objects.requireNonNull(user.getId());
    }
}
