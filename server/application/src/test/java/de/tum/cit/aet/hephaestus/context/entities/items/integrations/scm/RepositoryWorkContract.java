package de.tum.cit.aet.hephaestus.context.entities.items.integrations.scm;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionClients;
import de.tum.cit.aet.hephaestus.context.connections.connection.ItemReaders.Purpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemContent;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Address;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ItemParts.Content;
import de.tum.cit.aet.hephaestus.context.connections.integrations.PartType;
import de.tum.cit.aet.hephaestus.context.connections.integrations.Requests;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.conformance.ToolWorkContract;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ScmItemEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.item.ToolWorkRows;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReaders.ReaderListing;
import de.tum.cit.aet.hephaestus.context.sync.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.StoredBranches;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Place;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.nio.file.Path;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.OptionalLong;
import java.util.Set;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** The work of a tool with repositories or projects: GitHub and GitLab. */
@TestPropertySource(properties = "hephaestus.git.enabled=true")
public abstract class RepositoryWorkContract extends ToolWorkContract {
    private static final String FILE = "retry.md";

    @Autowired
    private SyncTargetProvider syncTargets;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private List<ToolWorkRows> tools;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    private long source;
    private StoredWorkFixtures.@Nullable Work issue;
    private StoredWorkFixtures.@Nullable Work change;
    private @Nullable ProviderUser author;
    private @Nullable ProviderUser other;
    private Requests.@Nullable Transport transport;

    @TempDir
    private Path remote;

    @Autowired
    private StoredBranches branches;

    @MockitoBean
    private ConnectionClients clients;

    protected abstract IdentityProvider provider();

    protected abstract Set<Requests.Read<?, ?>> operations();

    /** The tool answers with one comment on the issue. Its comments are read from the tool, not from the copy. */
    protected abstract void comment(
            Requests.Transport tool, StoredWorkFixtures.Work issue, long author, String words, Instant at);

    /** The tool answers with one thread on the first line of this file, and with one job for the head commit. */
    protected abstract void discuss(
            Requests.Transport tool, StoredWorkFixtures.Work change, long author, String file, String head, Instant at);

    @Override
    protected Work prepare() {
        var provider = provider();
        var reader = person(provider, 420_001, "reader");
        var stranger = person(provider, 420_002, "stranger");
        author = reader;
        other = stranger;
        var slug = tool() + "-contract";
        var workspace = createWorkspace(slug, "Contract", slug, AccountType.ORG, reader);
        ensureMembership(workspace, stranger, Membership.WorkspaceRole.MEMBER);
        connectActivitySource(workspace, provider);
        long space = Objects.requireNonNull(workspace.getId());
        source = WorkspaceTestFixtures.sourceId(space);

        var place = StoredWorkFixtures.place(jdbc, provider, "acme/api", 420_003L, "PRIVATE");
        if (!place.gitHub()) fixtureRows.update("""
                    UPDATE gitlab.project SET issues_access = 'PRIVATE', merge_requests_access = 'PRIVATE',
                        repository_access = 'PRIVATE', feature_access_read_at = now() - interval '1 minute' WHERE id = ?
                    """, place.id());
        long connected = StoredWorkFixtures.connect(jdbc, space, source, place);
        syncTargets.recordRepositoryReaders(
                syncTargets.beginReadersProof(space, connected, place.nativeId(), place.serverId()),
                new ReaderListing.Listed(Set.of(reader.getNativeId())));
        long root = StoredWorkFixtures.selectPlace(space, source, place.id()).itemId();
        var asked = work(place, ScmItemEvents.PULL_REQUEST, reader, 1);
        var told = work(place, ScmItemEvents.ISSUE, reader, 2);
        change = asked;
        issue = told;
        return new Work(
                slug,
                accountId(reader),
                accountId(stranger),
                Map.of(
                        types().getFirst().key(),
                        item(space, root, asked),
                        types().getLast().key(),
                        item(space, root, told)));
    }

    @Override
    protected OptionalLong connectAgain(Workspace workspace) {
        connectActivitySource(workspace, provider());
        return OptionalLong.of(WorkspaceTestFixtures.sourceId(Objects.requireNonNull(workspace.getId())));
    }

    @Override
    protected Said said() {
        var work = prepare();
        var type = types().getLast().key();
        var commented = Objects.requireNonNull(issue);
        long workspace = workspaceId(work);
        if (commented.place().gitHub()) StoredWorkFixtures.change(jdbc, commented, Map.of("node_id", "issue-node"));
        String words = "Please keep the old retry here.";
        Requests.Transport tool = mock();
        when(tool.principal())
                .thenReturn(new Requests.Principal(
                        workspace, source, commented.place().serverId(), kind().path(), "", "1"));
        comment(tool, commented, 420_002, words, Instant.now().minus(1, ChronoUnit.DAYS));
        var receiver = new Requests.Receiver(workspace, source);
        var client = new Requests.ConnectionClient(receiver, tool, operations());
        when(clients.open(receiver)).thenReturn(client);
        transport = tool;
        var item = Objects.requireNonNull(work.items().get(type));
        // The type of the lists is not always the kind of the item: a GitLab issue is a work item.
        var kind = commented.place().gitHub() ? ItemKind.GITHUB_ISSUE : ItemKind.GITLAB_WORK_ITEM;
        return new Said(work, source, Address.item(kind, item).parts(PartType.COMMENT), words);
    }

    @Override
    protected Whole whole() {
        var said = said();
        long workspace = workspaceId(said.work());
        var asked = Objects.requireNonNull(change);
        var place = asked.place();
        boolean gitHub = place.gitHub();
        var person = Objects.requireNonNull(Objects.requireNonNull(other).getId());
        var end = Timestamp.from(Instant.now().minus(1, ChronoUnit.HOURS));
        String text = gitHub ? "body" : "description";
        var branch = branches.commit(
                remote,
                workspace,
                place.id(),
                Objects.requireNonNull(Objects.requireNonNull(author).getId()),
                FILE);
        String head = branch.head();
        StoredWorkFixtures.change(
                jdbc,
                asked,
                Map.of(
                        text,
                        "The export runs again.",
                        "base_sha",
                        branch.base(),
                        "head_sha",
                        head,
                        "commits",
                        1,
                        "changed_files",
                        1));
        StoredWorkFixtures.change(
                jdbc,
                Objects.requireNonNull(issue),
                Map.of(
                        text,
                        "The export stops.",
                        "state",
                        gitHub ? "CLOSED" : "closed",
                        "closed_at",
                        end,
                        "closed_by_id",
                        person));
        var merged = work(place, ScmItemEvents.PULL_REQUEST, Objects.requireNonNull(author), 3);
        StoredWorkFixtures.change(
                jdbc,
                merged,
                gitHub
                        ? Map.of("state", "MERGED", "merged", true, "merged_at", end, "merged_by_id", person)
                        : Map.of("state", "merged", "merged_at", end, "merge_user_id", person));
        var closed = work(place, ScmItemEvents.PULL_REQUEST, Objects.requireNonNull(author), 4);
        StoredWorkFixtures.change(
                jdbc, closed, Map.of("state", gitHub ? "CLOSED" : "closed", "closed_at", end, "closed_by_id", person));
        if (gitHub) reviewOnGitHub(asked, person, head);
        else reviewOnGitLab(asked, person);
        var tool = Objects.requireNonNull(transport);
        var at = Instant.now().minus(1, ChronoUnit.DAYS);
        discuss(tool, asked, 420_002, FILE, head, at);
        for (var ended : List.of(merged, closed)) {
            // The local copy has this branch, so a read of the changed files asks no host for a missing commit.
            StoredWorkFixtures.change(jdbc, ended, Map.of("base_sha", branch.base(), "head_sha", head));
            discuss(tool, ended, 420_002, FILE, head, at);
        }

        long root =
                StoredWorkFixtures.selectPlace(workspace, source, place.id()).itemId();
        String changeKind = gitHub ? ItemKind.GITHUB_PULL_REQUEST : ItemKind.GITLAB_MERGE_REQUEST;
        return new Whole(
                said.work(),
                source,
                List.of(
                        Address.item(
                                gitHub ? ItemKind.GITHUB_REPOSITORY : ItemKind.GITLAB_PROJECT, Long.toString(root)),
                        Address.item(changeKind, item(workspace, root, asked)),
                        Address.item(changeKind, item(workspace, root, merged)),
                        Address.item(changeKind, item(workspace, root, closed)),
                        Address.item(said.part().kind(), said.part().item())));
    }

    private void reviewOnGitHub(StoredWorkFixtures.Work asked, long person, String head) {
        jdbc.update("INSERT INTO github.pull_request_assignee VALUES (?, ?)", asked.id(), person);
        jdbc.update(
                "INSERT INTO github.issue_assignee VALUES (?, ?)",
                Objects.requireNonNull(issue).id(),
                person);
        jdbc.update(
                "INSERT INTO github.requested_reviewer(pull_request_id, user_id) VALUES (?, ?)", asked.id(), person);
        jdbc.update("""
                INSERT INTO github.review(native_id, server_id, pull_request_id, author_id, state, is_dismissed, body,
                    commit_id, submitted_at)
                VALUES (420004, ?, ?, ?, 'APPROVED', FALSE, 'This helps.', ?, now() - interval '1 hour')
                """, asked.place().serverId(), asked.id(), person, head);
        jdbc.update("""
                UPDATE github.pull_request SET reviews_read_whole_at = now(), checks_sha = head_sha,
                    checks_state = 'SUCCESS', checks_observed_at = now(), rollup_sha = head_sha, rollup_complete = TRUE,
                    rollup_observed_at = now(), rollup_awaiting_approval = FALSE
                WHERE id = ?
                """, asked.id());
        jdbc.update("""
                INSERT INTO github.status_check_rollup_context(pull_request_id, "position", kind, node_id, name, status,
                    conclusion, app_id, app_name)
                VALUES (?, 0, 'CheckRun', 'CR_1', 'verify', 'COMPLETED', 'SUCCESS', 1, 'GitHub Actions')
                """, asked.id());
    }

    private void reviewOnGitLab(StoredWorkFixtures.Work asked, long person) {
        jdbc.update("INSERT INTO gitlab.merge_request_assignee VALUES (?, ?)", asked.id(), person);
        jdbc.update(
                "INSERT INTO gitlab.issue_assignee VALUES (?, ?)",
                Objects.requireNonNull(issue).id(),
                person);
        // GitLab asks a reviewer again while their approval stays.
        jdbc.update(
                "INSERT INTO gitlab.reviewer(merge_request_id, user_id, state) VALUES (?, ?, 'UNREVIEWED')",
                asked.id(),
                person);
        jdbc.update(
                "INSERT INTO gitlab.approval(merge_request_id, user_id, approved_at) VALUES (?, ?, now())",
                asked.id(),
                person);
    }

    /** Who merged or closed the work did not write it. So the No AI of that person takes only them out. */
    @Test
    void shouldNameWhoMergedAndWhoClosedButNoPersonWhoChoseNoAiToAModel() {
        var work = prepare();
        long workspace = workspaceId(work);
        allowAi(workspace, work);
        var merged = Objects.requireNonNull(change);
        var closed = Objects.requireNonNull(issue);
        boolean gitHub = merged.place().gitHub();
        var pull = Address.item(
                gitHub ? ItemKind.GITHUB_PULL_REQUEST : ItemKind.GITLAB_MERGE_REQUEST,
                Objects.requireNonNull(work.items().get(types().getFirst().key())));
        var ticket = Address.item(
                gitHub ? ItemKind.GITHUB_ISSUE : ItemKind.GITLAB_WORK_ITEM,
                Objects.requireNonNull(work.items().get(types().getLast().key())));
        var end = Timestamp.from(Instant.now().minus(1, ChronoUnit.HOURS));
        var person = Objects.requireNonNull(other).getId();
        StoredWorkFixtures.change(
                jdbc,
                merged,
                gitHub
                        ? Map.of("state", "MERGED", "merged", true, "merged_at", end)
                        : Map.of("state", "merged", "merged_at", end));
        StoredWorkFixtures.change(jdbc, closed, Map.of("state", gitHub ? "CLOSED" : "closed", "closed_at", end));

        assertThat(people(workspace, work, Purpose.PERSONAL, pull))
                .as("the tool does not name who merged it")
                .containsOnlyKeys(ItemContent.Person.AUTHOR);
        assertThat(people(workspace, work, Purpose.PERSONAL, ticket)).containsOnlyKeys(ItemContent.Person.AUTHOR);

        StoredWorkFixtures.change(jdbc, merged, Map.of(gitHub ? "merged_by_id" : "merge_user_id", person));
        StoredWorkFixtures.change(jdbc, closed, Map.of("closed_by_id", person));
        var mergedBy = Map.of(ItemContent.Person.AUTHOR, "420001", ItemContent.Person.MERGED_BY, "420002");
        var closedBy = Map.of(ItemContent.Person.AUTHOR, "420001", ItemContent.Person.CLOSED_BY, "420002");
        assertThat(people(workspace, work, Purpose.PERSONAL, pull)).isEqualTo(mergedBy);
        assertThat(people(workspace, work, Purpose.PERSONAL, ticket)).isEqualTo(closedBy);

        choose(work.stranger(), "NO_AI");
        assertThat(people(workspace, work, Purpose.PERSONAL, pull)).containsOnlyKeys(ItemContent.Person.AUTHOR);
        assertThat(people(workspace, work, Purpose.PERSONAL, ticket)).containsOnlyKeys(ItemContent.Person.AUTHOR);
        assertThat(people(workspace, work, Purpose.VIEW, pull)).isEqualTo(mergedBy);
    }

    /** The page of the work and a model read who is asked and who approved from the same rows. */
    @Test
    void shouldNameWhoIsAssignedWhoIsAskedToReviewAndWhoApproved() {
        var work = prepare();
        long workspace = workspaceId(work);
        allowAi(workspace, work);
        var asked = Objects.requireNonNull(change);
        long pull = asked.id();
        boolean gitHub = asked.place().gitHub();
        long server = asked.place().serverId();
        var person = Objects.requireNonNull(other).getId();
        var item = Address.item(
                gitHub ? ItemKind.GITHUB_PULL_REQUEST : ItemKind.GITLAB_MERGE_REQUEST,
                Objects.requireNonNull(work.items().get(types().getFirst().key())));
        if (gitHub) {
            jdbc.update("INSERT INTO github.pull_request_assignee VALUES (?, ?)", pull, person);
            jdbc.update("INSERT INTO github.requested_reviewer(pull_request_id, user_id) VALUES (?, ?)", pull, person);
        } else {
            jdbc.update("INSERT INTO gitlab.merge_request_assignee VALUES (?, ?)", pull, person);
            jdbc.update(
                    "INSERT INTO gitlab.reviewer(merge_request_id, user_id, state) VALUES (?, ?, 'UNREVIEWED')",
                    pull,
                    person);
        }
        assertThat(people(workspace, work, Purpose.PERSONAL, item))
                .isEqualTo(Map.of(
                        ItemContent.Person.AUTHOR, "420001",
                        ItemContent.Person.ASSIGNEE, "420002",
                        ItemContent.Person.REQUESTED_REVIEWER, "420002"));
        assertThat(standing(workspace, pull)).isEqualTo(ToolWorkRows.Standing.REQUESTED);

        if (gitHub) {
            jdbc.update("DELETE FROM github.requested_reviewer WHERE pull_request_id = ?", pull);
            jdbc.update("""
                    INSERT INTO github.review(native_id, server_id, pull_request_id, author_id, state, is_dismissed, submitted_at)
                    VALUES (420004, ?, ?, ?, 'APPROVED', FALSE, now())
                    """, server, pull, person);
        } else {
            jdbc.update("UPDATE gitlab.reviewer SET state = 'APPROVED' WHERE merge_request_id = ?", pull);
            jdbc.update(
                    "INSERT INTO gitlab.approval(merge_request_id, user_id, approved_at) VALUES (?, ?, now())",
                    pull,
                    person);
        }
        var approved = Map.of(
                ItemContent.Person.AUTHOR, "420001",
                ItemContent.Person.ASSIGNEE, "420002",
                ItemContent.Person.REVIEWER, "420002",
                ItemContent.Person.APPROVER, "420002");
        assertThat(people(workspace, work, Purpose.PERSONAL, item)).isEqualTo(approved);
        assertThat(standing(workspace, pull)).isEqualTo(ToolWorkRows.Standing.APPROVED);

        choose(work.stranger(), "NO_AI");
        assertThat(people(workspace, work, Purpose.PERSONAL, item)).containsOnlyKeys(ItemContent.Person.AUTHOR);
        assertThat(people(workspace, work, Purpose.VIEW, item)).isEqualTo(approved);
    }

    private ToolWorkRows.Standing standing(long workspace, long pull) {
        var rows = tools.stream()
                .filter(tool -> tool.tool().equals(kind()))
                .findFirst()
                .orElseThrow();
        var reviewers =
                inWorkspace(workspace, () -> rows.reviewers(Set.of(pull)).get(pull));
        assertThat(reviewers).hasSize(1);
        return Objects.requireNonNull(reviewers).getFirst().standing();
    }

    /** The accounts in the tool by their role. The item itself is there whole for this reader. */
    private Map<String, String> people(long workspace, Work work, Purpose purpose, Address item) {
        return inWorkspace(workspace, () -> {
            var opened = reads.bind(workspace, source, work.reader(), purpose).open(item);
            assertThat(opened).isInstanceOfSatisfying(Content.class, content -> {
                assertThat(content.gap()).isEmpty();
                assertThat(content.value().fields()).containsKeys("title", "state");
            });
            return ((Content) opened)
                    .value().people().stream()
                            .collect(Collectors.toMap(
                                    ItemContent.Person::role,
                                    person -> person.identity().subject()));
        });
    }

    private ProviderUser person(IdentityProvider provider, long nativeId, String login) {
        var user = userRepository.save(TestUserFactory.createUser(nativeId, login, provider));
        TestUserFactory.ensureAccountForUser(fixtureSql, accountRepository, identities, user);
        return user;
    }

    private static String item(long workspace, long root, StoredWorkFixtures.Work work) {
        return Long.toString(
                StoredWorkFixtures.selectWork(workspace, root, work.id()).itemId());
    }

    private StoredWorkFixtures.Work work(Place place, ItemKind kind, ProviderUser author, int number) {
        var opened = Instant.now().minus(3, ChronoUnit.DAYS);
        var work = StoredWorkFixtures.work(
                jdbc, place, kind.equals(ScmItemEvents.PULL_REQUEST), number, "Work " + number, null);
        StoredWorkFixtures.change(
                jdbc,
                work,
                Map.of(
                        "author_id",
                        author.getId(),
                        "created_at",
                        Timestamp.from(opened),
                        "updated_at",
                        Timestamp.from(opened.plus(1, ChronoUnit.DAYS))));
        return work;
    }
}
