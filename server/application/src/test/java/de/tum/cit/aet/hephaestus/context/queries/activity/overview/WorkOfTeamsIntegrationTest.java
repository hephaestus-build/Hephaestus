package de.tum.cit.aet.hephaestus.context.queries.activity.overview;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import de.tum.cit.aet.hephaestus.accounts.account.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.ToolRows;
import de.tum.cit.aet.hephaestus.testconfig.ToolRows.Tool;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * Work narrowed to a GitHub team or a GitLab group. A reader can name only what People shows them, and every other
 * number answers like one that does not exist.
 */
@Tag("integration")
class WorkOfTeamsIntegrationTest extends AbstractWorkspaceIntegrationTest {
    /** Stored work, and the activity of a period: both take the same places. */
    private static final List<String> BOTH = List.of("", "of=activity&from=2026-12-14&to=2026-12-28&");

    private static final String DAY = "2026-12-22T09:00:00Z";

    private static final String ASKS_MY_TEAMS = "role=team-reviewer&person=me";

    @Autowired
    private WebTestClient http;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    private final AtomicLong nativeIds = new AtomicLong(430_000);

    private ToolRows rows;
    private Workspace workspace;
    private long space;

    @BeforeEach
    void setUp() {
        rows = new ToolRows(fixtureRows);
        workspace = createWorkspace(
                "work-teams", "Work teams", "work-teams", AccountType.ORG, persistUser("work-teams-owner"));
        space = Objects.requireNonNull(workspace.getId());
    }

    /** One organization with a team that has a team inside, a secret team, and two repositories. */
    private final class OnGitHub {
        private final long provider = id(ensureGitHubProvider());
        private final long connection;
        private final ProviderUser reader = member("reader", WorkspaceRole.MEMBER);
        private final ProviderUser peer = member("peer", WorkspaceRole.MEMBER);
        private final ProviderUser outsider = member("outsider", WorkspaceRole.MEMBER);
        private final ProviderUser admin = member("admin", WorkspaceRole.ADMIN);
        private final long account = signedIn(reader);
        private final long organization;
        private final long course;
        private final long inside;
        private final long secret;
        private final long app = rows.gitHubRepository(provider, "work-teams/app");
        private final long library = rows.gitHubRepository(provider, "work-teams/library");
        private final long ofPeer;
        private final long ofOutsider;

        private OnGitHub() {
            connectActivitySource(workspace, ensureGitHubProvider());
            connection = WorkspaceTestFixtures.sourceId(space);
            organization = rows.gitHubOrganization(space, connection, provider, "work-teams");
            course = rows.gitHubTeam(organization, null, "course", "VISIBLE");
            inside = rows.gitHubTeam(organization, course, "inside", "VISIBLE");
            secret = rows.gitHubTeam(organization, null, "secret", "SECRET");
            rows.gitHubHolds(course, app);
            rows.gitHubHolds(secret, app);
            rows.gitHubMember(inside, peer);
            // GitHub lists the members of the teams inside a team as its members.
            rows.gitHubMember(course, peer);
            rows.gitHubMember(secret, peer);
            for (long repository : List.of(app, library))
                rows.connect(Tool.GITHUB, space, connection, repository, reader, admin);
            ofPeer = rows.gitHubPullRequest(app, 1, "Peer", peer, DAY);
            ofOutsider = rows.gitHubPullRequest(app, 2, "Outsider", outsider, DAY);
            index(space, connection, app, ofPeer, ofOutsider);
            index(space, connection, library, rows.gitHubPullRequest(library, 3, "Elsewhere", peer, DAY));
        }
    }

    @Test
    void shouldNarrowWorkToATeamOnlyForAReaderWhomPeopleShowsTheTeam() {
        var github = new OnGitHub();
        for (String base : BOTH) {
            // The reader can open the repository, but is in no team: People does not show them one.
            assertThat(titles(github.account, base + "repository=" + github.app))
                    .as(base)
                    .containsExactlyInAnyOrder("Peer", "Outsider");
            for (long unrelated : new long[] {github.course, github.inside, github.secret})
                likeNoTeam(github.account, base + "team=" + unrelated);
        }

        rows.gitHubMember(github.course, github.reader);
        for (String base : BOTH) {
            String ofCourse = base + "team=" + github.course;
            assertThat(titles(github.account, ofCourse)).containsExactly("Peer");
            assertThat(titles(github.account, ofCourse + "&repository=" + github.app))
                    .containsExactly("Peer");
            assertThat(total(github.account, base, "team=" + github.course)).isOne();
            for (String nothing : List.of(
                    "team=" + github.inside,
                    "team=" + github.secret,
                    "team=" + github.course + "&repository=" + github.library,
                    "group=" + github.course,
                    "group=" + github.organization)) likeNoTeam(github.account, base + nothing);
        }

        fixtureRows.update("DELETE FROM github.team_member WHERE user_id = ?", github.reader.getId());
        for (String base : BOTH) likeNoTeam(github.account, base + "team=" + github.course);
    }

    @Test
    void shouldKeepASecretTeamFromAnAdminOfTheWorkspaceWhoIsNotInIt() {
        var github = new OnGitHub();
        long admin = signedIn(github.admin);
        for (String base : BOTH) {
            assertThat(titles(admin, base + "team=" + github.course)).containsExactly("Peer");
            likeNoTeam(admin, base + "team=" + github.secret);
        }

        rows.gitHubMember(github.secret, github.admin);
        for (String base : BOTH)
            assertThat(titles(admin, base + "team=" + github.secret)).containsExactly("Peer");
    }

    @Test
    void shouldAnswerForAHiddenTeamLikeForANumberThatNoTeamHas() {
        var github = new OnGitHub();
        rows.gitHubMember(github.course, github.reader);
        rows.gitHubMember(github.inside, github.reader);

        for (boolean hidden : new boolean[] {true, true, false}) {
            rows.gitHubHides(space, github.course, hidden);
            for (String base : BOTH)
                for (long team : new long[] {github.course, github.inside}) {
                    if (hidden) likeNoTeam(github.account, base + "team=" + team);
                }
            if (!hidden)
                assertThat(titles(github.account, "team=" + github.course)).containsExactly("Peer");
        }
    }

    @Test
    void shouldLeaveTheRepositoriesOfAHiddenTeamOutOfTheTeamAroundIt() {
        var github = new OnGitHub();
        rows.gitHubMember(github.course, github.reader);
        rows.gitHubMember(github.inside, github.reader);
        rows.gitHubHolds(github.inside, github.library);
        String ofCourse = "team=" + github.course;

        for (boolean hidden : new boolean[] {false, true, false}) {
            rows.gitHubHides(space, github.inside, hidden);
            List<String> expected = hidden ? List.of("Peer") : List.of("Peer", "Elsewhere");
            for (String base : BOTH) {
                assertThat(titles(github.account, base + ofCourse))
                        .as("%s hidden: %s", base, hidden)
                        .containsExactlyInAnyOrderElementsOf(expected);
                assertThat(total(github.account, base, ofCourse)).isEqualTo(expected.size());
            }
        }
    }

    @Test
    void shouldNotReadATeamThroughAWorkspaceThatDidNotConnectIt() {
        var github = new OnGitHub();
        rows.gitHubMember(github.course, github.reader);
        var other = createWorkspace("work-teams-b", "Other", "work-teams-b", AccountType.ORG, persistUser("other"));
        ensureMembership(other, github.reader, WorkspaceRole.MEMBER);
        connectActivitySource(other, ensureGitHubProvider());
        long otherSpace = Objects.requireNonNull(other.getId());
        long connection = WorkspaceTestFixtures.sourceId(otherSpace);
        rows.connect(Tool.GITHUB, otherSpace, connection, github.app, github.reader);
        index(otherSpace, connection, github.app, github.ofPeer, github.ofOutsider);
        rows.gitHubAsks(github.ofOutsider, github.course);

        assertThat(titles(github.account, ASKS_MY_TEAMS)).containsExactly("Outsider");
        workspace = other;
        for (String base : BOTH) {
            assertThat(titles(github.account, base + "repository=" + github.app))
                    .as(base)
                    .hasSize(2);
            likeNoTeam(github.account, base + "team=" + github.course);
        }
        assertThat(titles(github.account, ASKS_MY_TEAMS)).isEmpty();
    }

    @Test
    void shouldKeepARequestToAHiddenTeamInTheWorkOfItsMembersWithoutItsName() {
        var github = new OnGitHub();
        rows.gitHubMember(github.secret, github.reader);
        assertThat(titles(github.account, ASKS_MY_TEAMS)).isEmpty();
        rows.gitHubAsks(github.ofOutsider, github.secret);
        // Neither a team that the reader is not in, nor a repository that they cannot open, adds a row or a count.
        rows.gitHubAsks(github.ofPeer, github.course);
        long closed = rows.gitHubRepository(github.provider, "work-teams/closed");
        rows.connect(Tool.GITHUB, space, github.connection, closed, github.outsider);
        long unreadable = rows.gitHubPullRequest(closed, 4, "Closed", github.outsider, DAY);
        index(space, github.connection, closed, unreadable);
        rows.gitHubAsks(unreadable, github.secret);

        for (boolean hidden : new boolean[] {false, true, true, false}) {
            rows.gitHubHides(space, github.secret, hidden);
            String asked = read(github.account, "/items?" + ASKS_MY_TEAMS);
            assertThat(JsonPath.<List<String>>read(asked, "$.content[*].reference.title"))
                    .containsExactly("Outsider");
            assertThat(JsonPath.<List<String>>read(asked, "$.content[*].requestedTeams[*]"))
                    .as("hidden: %s", hidden)
                    .containsExactlyElementsOf(hidden ? List.of() : List.of("secret"));
            assertThat(total(github.account, "", ASKS_MY_TEAMS)).isOne();
            for (String base : BOTH) if (hidden) likeNoTeam(github.account, base + "team=" + github.secret);
        }

        fixtureRows.update("DELETE FROM github.team_member WHERE user_id = ?", github.reader.getId());
        assertThat(titles(github.account, ASKS_MY_TEAMS))
                .as("who left the team is no longer asked")
                .isEmpty();
    }

    @Test
    void shouldListARequestToATeamOnlyWhileItWaitsForTheReader() {
        var github = new OnGitHub();
        rows.gitHubMember(github.course, github.reader);
        rows.gitHubAsks(github.ofOutsider, github.course);
        fixtureRows.update("UPDATE github.pull_request SET draft=NULL WHERE id=?", github.ofOutsider);
        assertThat(titles(github.account, ASKS_MY_TEAMS))
                .as("draft state unknown")
                .isEmpty();
        fixtureRows.update("UPDATE github.pull_request SET draft=false WHERE id=?", github.ofOutsider);
        assertThat(titles(github.account, ASKS_MY_TEAMS)).containsExactly("Outsider");

        fixtureRows.update(
                "INSERT INTO github.requested_reviewer (pull_request_id, user_id) VALUES (?, ?)",
                github.ofOutsider,
                github.reader.getId());
        index(space, github.connection, github.app, github.ofOutsider);
        assertThat(titles(github.account, ASKS_MY_TEAMS)).as("asked by name").isEmpty();
        fixtureRows.update("DELETE FROM github.requested_reviewer WHERE pull_request_id = ?", github.ofOutsider);
        index(space, github.connection, github.app, github.ofOutsider);
        assertThat(titles(github.account, ASKS_MY_TEAMS)).containsExactly("Outsider");

        fixtureRows.update("""
                INSERT INTO github.review (native_id, server_id, pull_request_id, author_id, state, is_dismissed,
                    submitted_at)
                VALUES (?, ?, ?, ?, 'APPROVED', false, now())
                """, nativeIds.incrementAndGet(), github.provider, github.ofOutsider, github.reader.getId());
        assertThat(titles(github.account, ASKS_MY_TEAMS)).as("answered").isEmpty();
    }

    @Test
    void shouldNarrowWorkToTheProjectsOfAGroupThatPeopleShows() {
        var provider = ensureGitLabProvider();
        connectActivitySource(workspace, provider);
        long connection = WorkspaceTestFixtures.sourceId(space);
        long server = id(provider);
        var reader = onGitLab("group-reader", provider);
        var stranger = onGitLab("group-stranger", provider);
        long account = signedIn(reader);
        long group = rows.gitLabRootGroup(space, connection, server, "course");
        long subgroup = rows.gitLabGroup(space, connection, server, group, "course/tools");
        long shut = rows.gitLabGroup(space, connection, server, group, "course/shut");
        long project = rows.gitLabProject(server, subgroup, "course/tools/app");
        long direct = rows.gitLabProject(server, group, "course/plan");
        long unreadable = rows.gitLabProject(server, shut, "course/shut/exam");
        rows.connect(Tool.GITLAB, space, connection, project, reader);
        rows.connect(Tool.GITLAB, space, connection, direct, reader);
        rows.connect(Tool.GITLAB, space, connection, unreadable, stranger);
        index(space, connection, project, rows.gitLabMergeRequest(project, 1, "Inside", stranger, DAY));
        index(space, connection, direct, rows.gitLabMergeRequest(direct, 1, "Direct", stranger, DAY));
        index(space, connection, unreadable, rows.gitLabMergeRequest(unreadable, 1, "Exam", stranger, DAY));

        List<String> shown = JsonPath.read(read(account, "/gitlab/groups"), "$[*].id");
        assertThat(shown).containsExactlyInAnyOrder(Long.toString(group), Long.toString(subgroup));
        for (var id : shown) {
            var query = "group=" + id + "&type=gitlab.merge_request";
            var expected = id.equals(Long.toString(group)) ? 2 : 1;
            assertThat(titles(account, query)).hasSize(expected);
            int total = JsonPath.read(read(account, "/counts?" + query), "$.total.count");
            assertThat(total).isEqualTo(expected);
            List<String> own =
                    JsonPath.read(read(account, "/gitlab/merge-requests?group=" + id), "$.content[*].work.id");
            assertThat(own).hasSize(expected);
        }
        for (String base : BOTH) {
            // Nobody has to be a member: a group stands for its projects, and GitLab shows a group that holds a
            // project which the reader can open.
            assertThat(titles(account, base + "group=" + group)).as(base).containsExactlyInAnyOrder("Inside", "Direct");
            for (String places : List.of("group=" + subgroup, "project=" + project))
                assertThat(titles(account, base + places)).as(base + places).containsExactly("Inside");
            // A group with only an unreadable project is not shown, and a group is no team.
            likeNoTeam(account, base + "group=" + shut);
            likeNoTeam(account, base + "team=" + group);
        }

        for (boolean hidden : new boolean[] {true, false}) {
            rows.gitLabHides(space, subgroup, hidden);
            for (String base : BOTH) {
                if (hidden) likeNoTeam(account, base + "group=" + subgroup);
                else assertThat(titles(account, base + "group=" + subgroup)).containsExactly("Inside");
                assertThat(titles(account, base + "group=" + group))
                        .as("%s hidden: %s", base, hidden)
                        .containsExactlyInAnyOrderElementsOf(hidden ? List.of("Direct") : List.of("Inside", "Direct"));
            }
        }
    }

    /** The answer for this question and the one for a number that nothing has are the same, also in the counts. */
    private void likeNoTeam(long account, String question) {
        String unknown = question.replaceAll("(team|group)=\\d+", "$1=999999999");
        assertThat(titles(account, question)).as(question).isEmpty();
        String type = "/counts?by=type&type=github.pull_request&type=gitlab.merge_request&";
        assertThat(counts(account, type + question)).as(question).isEqualTo(counts(account, type + unknown));
    }

    /** The counts without the time of the answer. */
    private String counts(long account, String path) {
        return JsonPath.parse(read(account, path)).delete("$.asOf").jsonString();
    }

    private int total(long account, String base, String question) {
        return JsonPath.read(
                read(account, "/counts?" + base + "type=github.pull_request&" + question), "$.total.count");
    }

    private List<String> titles(long account, String question) {
        return JsonPath.read(read(account, "/items?" + question), "$.content[*].reference.title");
    }

    private String read(long account, String path) {
        return Objects.requireNonNull(http.get()
                .uri("/workspaces/" + workspace.getWorkspaceSlug() + "/work" + path)
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody());
    }

    private void index(long target, long connection, long repository, long... work) {
        var root = StoredWorkFixtures.selectPlace(target, connection, repository);
        for (long change : work) StoredWorkFixtures.selectWork(target, root.itemId(), change);
    }

    private ProviderUser member(String login, WorkspaceRole role) {
        var user = persistUser(login);
        ensureMembership(workspace, user, role);
        return user;
    }

    private ProviderUser onGitLab(String login, IdentityProvider provider) {
        var user = userRepository.save(TestUserFactory.createUser(nativeIds.incrementAndGet(), login, provider));
        ensureMembership(workspace, user, WorkspaceRole.MEMBER);
        return user;
    }

    /** An account from an import opens nothing until its person signs in. */
    private long signedIn(ProviderUser user) {
        var account = accountRepository.findById(accountId(user)).orElseThrow();
        if (account.getStatus() == Account.Status.UNCLAIMED) account.claim();
        return Objects.requireNonNull(accountRepository.saveAndFlush(account).getId());
    }

    private static long id(IdentityProvider provider) {
        return Objects.requireNonNull(provider.getId());
    }
}
