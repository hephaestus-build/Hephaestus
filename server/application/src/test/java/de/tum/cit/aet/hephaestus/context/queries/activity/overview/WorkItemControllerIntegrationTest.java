package de.tum.cit.aet.hephaestus.context.queries.activity.overview;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import com.zaxxer.hikari.HikariDataSource;
import de.tum.cit.aet.hephaestus.accounts.identities.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.Connection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionFixtures;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionState;
import de.tum.cit.aet.hephaestus.context.entities.actors.scm.ProviderUser;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryReaders.ReaderListing;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkActivityReader;
import de.tum.cit.aet.hephaestus.context.integrations.github.connections.connection.GitHubAppConfig;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.context.queries.activity.PersonSettings;
import de.tum.cit.aet.hephaestus.context.queries.workspace.SyncTargetProvider;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.organizations.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.organizations.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.testconfig.FixtureSql;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.StoredWorkFixtures.Place;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.ToolRows;
import de.tum.cit.aet.hephaestus.testconfig.WithUser;
import de.tum.cit.aet.hephaestus.testconfig.WorkFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;

/** The list, the counts and the durations of stored work answer only with what the reader may open in the tool. */
@WithUser
class WorkItemControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String WORK = "/workspaces/{workspaceSlug}/work";

    @Autowired
    private PersonSettings personSettings;

    @Autowired
    private WebTestClient http;

    @Autowired
    private SyncTargetProvider syncTargets;

    @Autowired
    private List<WorkActivityReader> activity;

    @Autowired
    private ConnectionRepository connections;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate jdbc;

    @Autowired
    @FixtureSql.Rows
    private JdbcTemplate fixtureRows;

    private final AtomicLong nativeIds = new AtomicLong(410_000);

    private IdentityProvider provider = new IdentityProvider();

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldListOnlyTheToolsReadableWorkAndLinkEachCountToItsList(IdentityProviderType type) {
        boolean lab = type == IdentityProviderType.GITLAB;
        provider = lab ? ensureGitLabProvider() : ensureGitHubProvider();
        var reader =
                userRepository.save(TestUserFactory.createUser(nativeIds.incrementAndGet(), "tool-reader", provider));
        var workspace = createWorkspace("tool-work", "Tool work", "tool-work", AccountType.ORG, reader);
        var other = createWorkspace("tool-other", "Other work", "tool-other", AccountType.ORG, reader);
        connectActivitySource(workspace, provider);
        connectActivitySource(other, provider);
        var place = repository();
        connect(workspace, place);
        if (lab) access(place, "PRIVATE", "PRIVATE", "PRIVATE");
        listed(workspace, place, reader);
        var account = signedIn(reader);
        var change = pull(workspace, place, reader, 7, "One change");
        var issue = StoredWorkFixtures.work(
                jdbc, place, false, 8, "One issue", null, reader.getId(), Instant.parse("2026-03-05T12:00:00Z"));
        long space = Objects.requireNonNull(workspace.getId());
        var root = StoredWorkFixtures.selectPlace(space, WorkspaceTestFixtures.sourceId(space), place.id());
        var item = Long.toString(
                StoredWorkFixtures.selectWork(space, root.itemId(), issue.id()).itemId());
        var base = lab ? "/gitlab/" : "/github/";
        var changes = base + (lab ? "merge-requests" : "pull-requests");
        var issues = base + "issues";
        var key = lab ? "project" : "repository";
        var selected = "?" + key + "=" + place.id();
        var roster = base + (lab ? "projects/" + place.id() + "/members" : "repositories/" + place.id() + "/access");
        var insights = base + "insights";
        var tool = lab ? "gitlab" : "github";
        long label = Objects.requireNonNull(fixtureRows.queryForObject(
                "INSERT INTO " + tool + ".label(server_id," + key
                        + "_id,name,color) VALUES (?,?,'urgent','aabbcc') RETURNING id",
                Long.class,
                place.serverId(),
                place.id()));
        fixtureRows.update("INSERT INTO " + tool + ".issue_label(issue_id,label_id) VALUES (?,?)", issue.id(), label);
        long milestone = Objects.requireNonNull(fixtureRows.queryForObject(
                lab
                        ? "INSERT INTO gitlab.milestone(server_id,project_id,iid,title,state) VALUES (?,?,1,'Launch','active') RETURNING id"
                        : "INSERT INTO github.milestone(server_id,repository_id,number,title,state) VALUES (?,?,1,'Launch','OPEN') RETURNING id",
                Long.class,
                place.serverId(),
                place.id()));
        fixtureRows.update("UPDATE " + tool + ".issue SET milestone_id=? WHERE id=?", milestone, issue.id());
        assertThat(asList(as(workspace, account, issues + "?label=urgent&milestone=Launch")
                        .get("content")))
                .hasSize(1);
        for (var filter : List.of("label=other", "milestone=Other")) {
            assertThat(asList(as(workspace, account, issues + "?" + filter).get("content")))
                    .isEmpty();
            assertThat(count(as(workspace, account, insights + "?" + filter).get("issues")))
                    .isZero();
        }
        if (!lab) {
            var organization = new ToolRows(jdbc)
                    .gitHubOrganization(space, WorkspaceTestFixtures.sourceId(space), place.serverId(), "readers");
            fixtureRows.update("UPDATE github.repository SET organization_id=? WHERE id=?", organization, place.id());
            assertThat(asList(as(workspace, account, changes + "?organization=" + organization)
                            .get("content")))
                    .hasSize(1);
            refused(workspace, account, changes + "?organization=0", 404);
        }
        if (lab)
            fixtureRows.update(
                    "INSERT INTO gitlab.project_member(project_id,user_id,origin,access_level) VALUES (?,?,'DIRECT','DEVELOPER')",
                    place.id(),
                    reader.getId());
        else
            fixtureRows.update(
                    "INSERT INTO github.repository_collaborator(repository_id,user_id,permission) VALUES (?,?,'WRITE')",
                    place.id(),
                    reader.getId());
        var onlyPerson = asList(as(workspace, account, roster).get("content"));
        assertThat(onlyPerson).hasSize(1);
        var person = asMap(onlyPerson.getFirst());
        assertThat(asMap(person.get("person"))).containsEntry("key", "member." + account);
        var role = asMap(asList(person.get(lab ? "memberships" : "permissions")).getFirst());
        assertThat(asMap(role.get(lab ? "role" : "permission"))).containsEntry("code", lab ? "DEVELOPER" : "WRITE");
        if (lab) assertThat(role).containsEntry("origin", "DIRECT");
        var summary = as(workspace, account, insights + selected + "&from=2026-03-02&to=2026-03-16");
        assertThat(asList(summary.get("durations"))).isEmpty();
        var places = asList(summary.get(lab ? "projects" : "repositories"));
        assertThat(places).hasSize(1);
        var group = asMap(places.getFirst());
        assertThat(group).containsEntry(key + "Id", Long.toString(place.id()));
        for (var entry : Map.of(changes, change, issues, item).entrySet()) {
            var list = entry.getKey();
            var id = entry.getValue();
            var field = list.equals(issues) ? "issues" : lab ? "mergeRequests" : "pullRequests";
            var rows = asList(as(workspace, account, list + selected).get("content"));
            assertThat(rows).hasSize(1);
            var row = asMap(rows.getFirst());
            assertThat(row).containsEntry(key + "Id", Long.toString(place.id()));
            assertThat(asMap(row.get("work"))).containsEntry("id", id);
            assertThat(asMap(asMap(as(workspace, account, list + "/" + id).get("work"))
                            .get("item")))
                    .containsEntry("id", id);
            var local = asMap(group.get(field));
            var weeks = asList(local.get("weeks"));
            assertThat(weeks).hasSize(2);
            for (var number : List.of(
                    asMap(summary.get(field)),
                    asMap(local.get("total")),
                    asMap(local.get("open")),
                    asMap(asMap(weeks.getFirst()).get("opened")))) {
                assertThat(number).containsEntry("count", 1);
                var linked = asList(
                        as(workspace, account, list + "?" + number.get("query")).get("content"));
                assertThat(linked)
                        .singleElement()
                        .satisfies(value ->
                                assertThat(asMap(asMap(value).get("work"))).containsEntry("id", id));
            }
            var empty = asMap(asMap(weeks.getLast()).get("opened"));
            assertThat(empty).containsEntry("count", 0);
            assertThat(asList(as(workspace, account, list + "?" + empty.get("query"))
                            .get("content")))
                    .isEmpty();
            for (var bad : List.of("type", "of", "place", lab ? "repository" : "project"))
                refused(workspace, account, list + "?" + bad + "=1", 400);
        }
        refused(workspace, account, issues + "/" + change, 404);
        refused(workspace, account, changes + "/" + item, 404);
        var paths = List.of(changes, issues, changes + "/" + change, issues + "/" + item, roster, insights);
        for (var path : paths) refused(workspace, account, path + "?unknown=1", 400);
        listed(workspace, place);
        for (var target : List.of(other, workspace)) {
            for (var path : List.of(
                    changes + "/" + change,
                    issues + "/" + item,
                    roster,
                    changes + selected,
                    issues + selected,
                    insights + selected)) refused(target, account, path, 404);
            for (var path : List.of(changes, issues))
                assertThat(asList(as(target, account, path).get("content"))).isEmpty();
            var denied = as(target, account, insights);
            assertThat(denied).doesNotContainKeys("issues", lab ? "mergeRequests" : "pullRequests");
            assertThat(asList(denied.get(lab ? "projects" : "repositories"))).isEmpty();
        }
    }

    private void refused(Workspace workspace, long account, String path, int status) {
        http.get()
                .uri(WORK + path, workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .exchange()
                .expectStatus()
                .isEqualTo(status)
                .expectBody(Void.class);
    }

    @Test
    void shouldListAndCountOnlyWorkOfRepositoriesThatTheReaderMayRead() {
        provider = ensureGitHubProvider();
        ProviderUser reader = persistUser("testuser");
        Workspace workspace = createWorkspace("work-items", "Work items", "work-items", AccountType.ORG, reader);
        connectActivitySource(workspace, provider);
        Workspace other = createWorkspace("work-items-b", "Other items", "work-items-b", AccountType.ORG, reader);
        connectActivitySource(other, provider);

        Place open = repository();
        Place closed = repository();
        for (Place repository : List.of(open, closed)) {
            connect(workspace, repository);
        }
        listed(workspace, open, reader);
        listed(workspace, closed);
        String shown = pull(workspace, open, reader, 7, "Restore the route");
        String hidden = pull(workspace, closed, reader, 8, "Rotate the key");

        get(workspace, "/items/" + shown)
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.item.id")
                .isEqualTo(shown)
                .jsonPath("$.github")
                .exists();
        get(workspace, "/items/" + hidden).expectStatus().isNotFound();
        get(other, "/items/" + shown).expectStatus().isNotFound();
        get(workspace, "/items?type=github.pull_request")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content.length()")
                .isEqualTo(1)
                .jsonPath("$.content[0].id")
                .isEqualTo(shown)
                .jsonPath("$.content[0].type")
                .isEqualTo("github.pull_request")
                .jsonPath("$.content[0].reference.title")
                .isEqualTo("Restore the route")
                .jsonPath("$.content[0].status")
                .isEqualTo("open")
                .jsonPath("$.nextCursor")
                .doesNotExist();
        get(workspace, "/counts?type=github.pull_request&by=type")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.total.count")
                .isEqualTo(1)
                .jsonPath("$.groups.length()")
                .isEqualTo(1)
                .jsonPath("$.groups[0].by.type")
                .isEqualTo("github.pull_request")
                .jsonPath("$.groups[0].count")
                .isEqualTo(1)
                .jsonPath("$.groups[0].latest[0].id")
                .isEqualTo(shown);
        // Without one type there is no number, as different types are never added up.
        get(workspace, "/counts?by=person")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.total")
                .doesNotExist()
                .jsonPath("$.groups[0].count")
                .doesNotExist()
                .jsonPath("$.groups[0].latest[0].id")
                .isEqualTo(shown);
        // A tool stands for all its types and connections, and a type narrows it.
        // A repository narrows it too. One that the reader may not read, one that is not there and the id of the other
        // tool answer alike: nothing, and no number that says so.
        String ofOpen = "repository=" + open.id();
        assertThat(titles(workspace, "/items?" + ofOpen)).containsExactly("Restore the route");
        var counted = body(workspace, "/counts?type=github.pull_request&by=type&" + ofOpen);
        assertThat(count(counted.get("total"))).isOne();
        assertThat(asMap(counted.get("total")).get("query")).isEqualTo(ofOpen + "&type=github.pull_request");
        opensWhatItCounts(workspace, "/counts?type=github.pull_request&by=type&" + ofOpen);
        for (String nothing : List.of("repository=" + closed.id(), "repository=999999999", "project=" + open.id())) {
            assertThat(titles(workspace, "/items?" + nothing)).as(nothing).isEmpty();
            assertThat(body(workspace, "/counts?type=github.pull_request&by=type&" + nothing))
                    .as(nothing)
                    .doesNotContainKey("total")
                    .containsEntry("groups", List.of());
        }
        assertThat(titles(workspace, "/items?project=" + open.id() + "&" + ofOpen))
                .hasSize(1);
        for (String tool : List.of("tool=github", "tool=GITHUB&type=github.pull_request"))
            get(workspace, "/items?" + tool)
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.content.length()")
                    .isEqualTo(1)
                    .jsonPath("$.content[0].id")
                    .isEqualTo(shown);
        get(workspace, "/items?tool=gitlab")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content")
                .isEmpty();
        get(workspace, "/items?type=github.issue")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content")
                .isEmpty();

        get(other, "/items?type=github.pull_request")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content")
                .isEmpty();
        get(other, "/counts?type=github.pull_request&by=type")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.total")
                .doesNotExist()
                .jsonPath("$.groups")
                .isEmpty();

        for (String refused : List.of(
                "/items",
                "/items?type=github.commit",
                "/items?tool=unknown",
                "/items?type=github.pull_request&place=github.repository.1",
                "/counts?type=github.pull_request&by=place",
                "/items?tool=gitlab&type=github.pull_request",
                "/counts?tool=slack",
                "/items?type=slack.thread&status=open",
                "/items?type=github.pull_request&from=2026-03-01&to=2026-03-08",
                "/items?type=github.issue&status=merged",
                "/items?type=github.issue&role=reviewer&person=me",
                "/counts?type=slack.thread",
                "/counts?by=status",
                "/counts?of=activity&from=2026-03-01&to=2026-03-08&by=status",
                "/durations?measure=merge&person=me",
                "/durations?measure=merge&team=1",
                "/durations?measure=merge&group=1",
                "/durations?measure=merge&by=person"))
            get(workspace, refused).expectStatus().isBadRequest().expectBody(Void.class);

        listed(workspace, open);
        get(workspace, "/items?type=github.pull_request")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content")
                .isEmpty();
        get(workspace, "/counts?type=github.pull_request&by=type")
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.total")
                .doesNotExist()
                .jsonPath("$.groups")
                .isEmpty();
    }

    @Test
    void shouldCountAndMeasureOnlyReadableWorkAndListExactlyWhatItCounted() {
        provider = ensureGitHubProvider();
        ProviderUser reader = persistUser("testuser");
        ProviderUser peer = persistUser("peer");
        Workspace workspace = createWorkspace("work-counts", "Work counts", "work-counts", AccountType.ORG, reader);
        connectActivitySource(workspace, provider);
        Place open = repository();
        Place closed = repository();
        for (Place repository : List.of(open, closed)) {
            connect(workspace, repository);
        }
        listed(workspace, open, reader);
        listed(workspace, closed);

        pull(workspace, open, reader, 1, "Draft", "2026-12-21T09:00:00Z", Map.of("draft", true));
        long asked = Long.parseLong(pull(workspace, open, reader, 2, "Asked", "2026-12-22T09:00:00Z", Map.of()));
        String early = pull(
                workspace,
                open,
                reader,
                3,
                "Early",
                "2026-12-22T10:00:00Z",
                Map.of("state", "MERGED", "merged_at", time("2026-12-23T10:00:00Z")));
        pull(
                workspace,
                open,
                reader,
                4,
                "Late",
                "2026-12-28T10:00:00Z",
                Map.of("state", "MERGED", "merged_at", time("2026-12-28T12:00:00Z")));
        pull(
                workspace,
                closed,
                reader,
                5,
                "Unreadable",
                "2026-12-22T10:00:00Z",
                Map.of("state", "MERGED", "merged_at", time("2026-12-23T11:00:00Z")));
        fixtureRows.update("""
                INSERT INTO github.requested_reviewer(pull_request_id,user_id,requested_at,requested_by_id)
                SELECT w.id,?,CAST('2026-12-22T09:30:00Z' AS timestamptz),? FROM item i JOIN github.pull_request w ON w.server_id=i.server_id AND CAST(w.native_id AS text)=i.native_id WHERE i.kind='github.pull_request' AND i.id=?
                """, peer.getId(), reader.getId(), asked);
        fixtureRows.update("""
                INSERT INTO github.review(native_id,server_id,pull_request_id,author_id,submitted_at,state,
                    is_dismissed,body)
                SELECT ?,?,w.id,?,CAST('2026-12-22T12:00:00Z' AS timestamptz),'COMMENTED',false,''
                FROM item i JOIN github.pull_request w ON w.server_id=i.server_id AND CAST(w.native_id AS text)=i.native_id WHERE i.kind='github.pull_request' AND i.id=?
                """, nativeIds.incrementAndGet(), provider.getId(), peer.getId(), Long.parseLong(early));

        // This person reviewed the pull request that now waits for somebody else, and is only on closed work besides.
        ProviderUser former = persistUser("former");
        fixtureRows.update("""
                INSERT INTO github.review(native_id,server_id,pull_request_id,author_id,submitted_at,state,
                    is_dismissed,body)
                SELECT ?,?,w.id,?,CAST('2026-12-22T09:20:00Z' AS timestamptz),'COMMENTED',false,''
                FROM item i JOIN github.pull_request w ON w.server_id=i.server_id AND CAST(w.native_id AS text)=i.native_id WHERE i.kind='github.pull_request' AND i.id=?
                """, nativeIds.incrementAndGet(), provider.getId(), former.getId(), asked);
        fixtureRows.update("""
                INSERT INTO github.pull_request_assignee(pull_request_id,user_id) SELECT w.id,? FROM item i JOIN github.pull_request w ON w.server_id=i.server_id AND CAST(w.native_id AS text)=i.native_id WHERE i.kind='github.pull_request' AND i.id=?
                """, former.getId(), Long.parseLong(early));
        String changes = "/counts?type=github.pull_request";
        for (String question : List.of(
                changes + "&by=status&role=reviewer&person=github.account." + peer.getId(),
                changes + "&by=status,person&role=reviewer",
                changes + "&by=person&role=assignee",
                changes + "&by=person",
                changes + "&by=stage",
                changes + "&by=stage&from=2026-12-22&to=2026-12-23",
                "/counts?type=github.pull_request&type=gitlab.merge_request&by=type,status"))
            opensWhatItCounts(workspace, question);
        assertThat(groups(body(workspace, changes + "&by=status&role=reviewer&person=github.account." + peer.getId())))
                .containsExactlyInAnyOrderEntriesOf(Map.of("review", 1, "merged", 1));
        assertThat(groups(body(workspace, changes + "&by=person&role=assignee")))
                .containsExactlyEntriesOf(Map.of("github.account." + former.getId(), 1));
        var stages = body(workspace, changes + "&by=stage&from=2026-12-22&to=2026-12-23");
        assertThat(groups(stages)).containsExactlyInAnyOrderEntriesOf(Map.of("opened", 2, "review", 2, "merged", 0));
        // Which items had their latest change in a past period is not known.
        assertThat(stages).doesNotContainKey("total");
        assertThat(asMap(asMap(asList(stages.get("groups")).getFirst()).get("before")))
                .containsEntry("count", 1);
        assertThat(body(workspace, changes + "&person=github.account.999999999"))
                .doesNotContainKey("total");
        assertThat(asMap(asList(body(workspace, changes + "&by=person").get("groups"))
                        .getFirst()))
                .doesNotContainKey("oldest");

        var lanes = body(workspace, "/counts?type=github.pull_request&by=status");
        assertThat(count(lanes.get("total"))).isEqualTo(4);
        assertThat(groups(lanes)).containsExactlyInAnyOrderEntriesOf(Map.of("draft", 1, "review", 1, "merged", 2));
        String waiting = "/items?type=github.pull_request&status=review&role=reviewer&person=github.account.";
        assertThat(asList(body(workspace, waiting + peer.getId()).get("content")))
                .singleElement()
                .satisfies(row -> assertThat(asMap(row).get("id")).isEqualTo(Long.toString(asked)));
        // The reader is a member, so their accounts have the key of the member.
        String waitingForMe = waiting.replace("github.account.", "me");
        assertThat(asList(body(workspace, waitingForMe).get("content"))).isEmpty();
        // The time of a request to somebody else is not in a list, and it does not select the work of a person.
        assertThat(asMap(asList(body(workspace, waiting + peer.getId()).get("content"))
                        .getFirst()))
                .doesNotContainKey("waitingSince");
        fixtureRows.update("""
                INSERT INTO github.requested_reviewer(pull_request_id,user_id,requested_at,requested_by_id)
                SELECT w.id,?,CAST('2026-12-24T08:00:00Z' AS timestamptz),? FROM item i JOIN github.pull_request w ON w.server_id=i.server_id AND CAST(w.native_id AS text)=i.native_id WHERE i.kind='github.pull_request' AND i.id=?
                """, reader.getId(), peer.getId(), asked);
        assertThat(asMap(asList(body(workspace, waitingForMe).get("content")).getFirst()))
                .containsEntry("waitingSince", "2026-12-24T08:00:00Z");
        String requested = "/items?type=github.pull_request&stage=review&from=2026-12-24&to=2026-12-25";
        assertThat(asList(body(workspace, requested).get("content"))).hasSize(1);
        assertThat(asList(body(workspace, requested + "&person=me").get("content")))
                .isEmpty();

        var days =
                body(workspace, "/counts?type=github.pull_request&stage=merged&from=2026-12-21&to=2026-12-30&by=day");
        assertThat(count(days.get("total"))).isEqualTo(2);
        assertThat(groups(days)).containsExactlyInAnyOrderEntriesOf(Map.of("2026-12-23", 1, "2026-12-28", 1));
        var day = asList(days.get("groups")).stream()
                .map(WorkItemControllerIntegrationTest::asMap)
                .filter(group -> asMap(group.get("by")).containsValue("2026-12-23"))
                .findFirst()
                .orElseThrow();
        // The query of a count lists exactly the counted items.
        var counted = body(workspace, "/items?" + day.get("query"));
        assertThat(asList(counted.get("content")))
                .singleElement()
                .satisfies(row -> assertThat(asMap(row).get("id")).isEqualTo(early));

        var weeks =
                body(workspace, "/counts?type=github.pull_request&stage=merged&from=2026-12-21&to=2026-12-30&by=week");
        assertThat(groups(weeks)).containsExactlyInAnyOrderEntriesOf(Map.of("2026-12-21", 1, "2026-12-28", 1));

        // Without days or weeks the same length before is comparable.
        var whole = body(workspace, "/counts?type=github.pull_request&stage=merged&from=2026-12-28&to=2026-12-30");
        assertThat(count(whole.get("total"))).isEqualTo(1);
        assertThat(asMap(asMap(whole.get("total")).get("before")).get("count")).isEqualTo(0);

        var merge = asMap(asList(body(workspace, "/durations?measure=merge").get("groups"))
                .getFirst());
        assertThat(count(merge.get("n"))).isEqualTo(2);
        assertThat(String.valueOf(merge.get("median"))).isEqualTo("46800");
        var review =
                asMap(asList(body(workspace, "/durations?measure=first-review").get("groups"))
                        .getFirst());
        // One took 20 minutes and the other two hours.
        assertThat(count(review.get("n"))).isEqualTo(2);
        assertThat(String.valueOf(review.get("median"))).isEqualTo("4200");

        // The links to the work of a person, never with work that the reader may not open.
        String peerWork = "/items?person=github.account." + peer.getId();
        assertThat(titles(workspace, "/items?person=me&role=author"))
                .containsExactlyInAnyOrder("Draft", "Asked", "Early", "Late");
        assertThat(titles(workspace, peerWork)).containsExactlyInAnyOrder("Asked", "Early");
        assertThat(titles(workspace, peerWork + "&role=reviewed")).containsExactly("Early");
        assertThat(titles(workspace, peerWork + "&role=author")).isEmpty();
        assertThat(titles(workspace, "/items?person=github.account.999999999")).isEmpty();

        // A search reads titles, the repository with the number, and the names of people.
        for (var search : Map.of(
                        "earl", List.of("Early"),
                        "PEER", List.of("Asked", "Early"),
                        "unreadable", List.<String>of())
                .entrySet()) {
            assertThat(titles(workspace, "/items?q=" + search.getKey()))
                    .as(search.getKey())
                    .containsExactlyInAnyOrderElementsOf(search.getValue());
            assertThat(count(body(workspace, "/counts?type=github.pull_request&q=" + search.getKey())
                            .get("total")))
                    .as(search.getKey())
                    .isEqualTo(search.getValue().size());
        }
        assertThat(titles(workspace, "/items?q=" + "repository-" + open.nativeId()))
                .hasSize(4);
        assertThat(titles(workspace, "/items?q=" + "repository-" + closed.nativeId()))
                .isEmpty();
        // The name of a person must not lead to the time that their work waits.
        assertThat(asMap(asList(body(workspace, "/counts?type=github.pull_request&by=status&q=peer")
                                .get("groups"))
                        .getFirst()))
                .doesNotContainKey("oldest");
        for (String refused : List.of("/durations?measure=merge&q=peer", "/items?type=slack.thread&q=peer"))
            get(workspace, refused).expectStatus().isBadRequest().expectBody(Void.class);

        get(workspace, "/counts?type=github.pull_request&by=day")
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
        get(workspace, "/durations").expectStatus().isBadRequest().expectBody(Void.class);

        // Hidden stays hidden when the account is no longer linked.
        var hidden = ensureMembership(workspace, peer, WorkspaceRole.MEMBER);
        hidden.setHidden(true);
        workspaceMembershipRepository.saveAndFlush(hidden);
        fixtureRows.update("UPDATE identity SET disabled_at=now() WHERE account_id=?", hidden.getAccountId());
        assertThat(asList(body(workspace, waiting.replace("&status=review", "") + peer.getId())
                        .get("content")))
                .isEmpty();
        assertThat(body(workspace, "/items?type=github.pull_request").toString())
                .doesNotContain("peer");
        assertThat(titles(workspace, "/items?q=peer")).isEmpty();
        assertThat(body(workspace, changes + "&by=person&role=reviewer").toString())
                .doesNotContain("github.account." + peer.getId());

        listed(workspace, open);
        assertThat(body(workspace, "/counts?type=github.pull_request&by=status"))
                .doesNotContainKey("total");
        assertThat(asList(body(workspace, "/durations?measure=merge").get("groups")))
                .isEmpty();
    }

    @Test
    void shouldShowWorkOfTwoConnectionsOnceWhileOneOfThemAdmitsTheReader() {
        provider = ensureGitHubProvider();
        ProviderUser reader = persistUser("testuser");
        Workspace workspace = createWorkspace("work-twice", "Work twice", "work-twice", AccountType.ORG, reader);
        connectActivitySource(workspace, provider);
        long space = Objects.requireNonNull(workspace.getId());
        long one = WorkspaceTestFixtures.sourceId(space);
        Place shared = repository();
        StoredWorkFixtures.connect(jdbc, space, one, shared);
        String first = pull(workspace, shared, reader, 7, "Shared");

        var connection = new Connection(space, IntegrationKind.GITHUB, new GitHubAppConfig(space + 700_000, null));
        ConnectionFixtures.confirmRoot(connection, new Connection.Root(7_231L, AccountType.ORG, "readers", null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        long two = Objects.requireNonNull(connections.saveAndFlush(connection).getId());
        StoredWorkFixtures.connect(jdbc, space, two, shared);
        var root = StoredWorkFixtures.selectPlace(space, two, shared.id());
        listed(workspace, one, shared);
        listed(workspace, two, shared, reader);
        // Only the repository has reached this connection so far.
        get(workspace, "/items/" + first).expectStatus().isNotFound();
        String nativeId = Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT native_id FROM item WHERE workspace_id=? AND id=?",
                String.class,
                space,
                Long.parseLong(first)));
        String second = Long.toString(
                WorkFixtures.supply(space, two, new ItemKind(ItemKind.GITHUB_PULL_REQUEST), nativeId, root.itemId())
                        .itemId());
        assertThat(second).isEqualTo(first);

        listed(workspace, one, shared, reader);
        assertThat(ids(workspace)).containsExactly(first);
        var counts = body(workspace, "/counts?type=github.pull_request&by=type");
        assertThat(count(counts.get("total"))).isEqualTo(1);
        assertThat(groups(counts)).containsExactlyEntriesOf(Map.of("github.pull_request", 1));
        // The server is the same for both connections. The people of the work are still known.
        assertThat(asList(asMap(asList(body(workspace, "/items?tool=github").get("content"))
                                .getFirst())
                        .get("people")))
                .hasSize(1);
        assertThat(asList(body(workspace, "/counts?type=github.pull_request&by=person")
                        .get("groups")))
                .hasSize(1);
        opensWhatItCounts(workspace, "/counts?type=github.pull_request&by=person");
        String opened = "/counts?of=activity&type=github.pull_request&from=2026-03-01&to=2026-03-08";
        assertThat(count(body(workspace, opened).get("total"))).isEqualTo(1);

        // The first connection does not admit this reader any more. The second one still does.
        listed(workspace, one, shared);
        assertThat(ids(workspace)).containsExactly(first);
        assertThat(count(body(workspace, "/counts?type=github.pull_request").get("total")))
                .isEqualTo(1);

        assertThat(body(workspace, "/items/" + first).get("github"))
                .as("the page of the work opens through the second connection")
                .isNotNull();

        // Its events stay with the connection that still admits the reader.
        assertThat(count(body(workspace, opened).get("total"))).isEqualTo(1);
        opensWhatItCounts(workspace, opened + "&by=person");

        // A connection whose monitor ended gives nobody access to the work.
        listed(workspace, one, shared, reader);
        assertThat(ids(workspace)).containsExactly(first);
        WorkFixtures.withdraw(space, one, root.itemId());
        fixtureRows.update(
                "DELETE FROM github.connected_repository WHERE workspace_id=? AND connection_id=?", space, one);
        assertThat(ids(workspace)).containsExactly(first);
        assertThat(fixtureRows.queryForObject(
                        "SELECT public.acting_connection(workspace_id,id) FROM item WHERE id=?",
                        Long.class,
                        Long.parseLong(first)))
                .as("the connection that still reads the repository acts on the work")
                .isEqualTo(two);

        // The work is deleted in the tool, so no connection shows it.
        fixtureRows.update(
                "UPDATE github.pull_request SET deleted_at=now() WHERE server_id=? AND native_id=?",
                shared.serverId(),
                Long.parseLong(nativeId));
        assertThat(ids(workspace)).isEmpty();
        fixtureRows.update(
                "UPDATE github.pull_request SET deleted_at=NULL WHERE server_id=? AND native_id=?",
                shared.serverId(),
                Long.parseLong(nativeId));
        assertThat(ids(workspace)).containsExactly(first);

        listed(workspace, two, shared);
        assertThat(ids(workspace)).isEmpty();
        assertThat(asList(body(workspace, opened + "&by=person").get("groups"))).isEmpty();
    }

    /** Two tools give the same number to a place and to a person, the same path, and the same number to their work. */
    @Test
    void shouldKeepTwoToolsApartWhenTheirPlacesPeopleAndWorkHaveTheSameNumbers() {
        var gitHub = ensureGitHubProvider();
        var gitLab = ensureGitLabProvider();
        ProviderUser onGitHub = persistUser("twin-reader");
        ProviderUser onGitLab =
                userRepository.save(TestUserFactory.createUser(onGitHub.getNativeId(), "same-number", gitLab));
        Workspace workspace = createWorkspace("work-twins", "Twins", "work-twins", AccountType.ORG, onGitHub);
        ensureMembership(workspace, onGitLab, WorkspaceRole.MEMBER);
        var items = new HashMap<ProviderUser, String>();
        for (var tool : List.of(Map.entry(gitHub, onGitHub), Map.entry(gitLab, onGitLab))) {
            connectActivitySource(workspace, tool.getKey());
            Place place = StoredWorkFixtures.place(jdbc, tool.getKey(), "readers/twin", 4_711L, "PRIVATE");
            connect(workspace, place);
            if (tool.getKey().equals(gitLab)) access(place, "PRIVATE", "PRIVATE", "PRIVATE");
            listed(workspace, place, tool.getValue());
            items.put(
                    tool.getValue(),
                    pull(workspace, place, tool.getValue(), 7, "Twin", "2026-12-22T09:00:00Z", Map.of()));
        }

        for (ProviderUser reader : List.of(onGitHub, onGitLab)) {
            String own = Objects.requireNonNull(items.get(reader));
            long account = signedIn(reader);
            assertThat(listedIds(as(workspace, account, "/items?tool=github&tool=gitlab")))
                    .containsExactly(own);
            assertThat(listedIds(as(workspace, account, "/items?tool=github&tool=gitlab&person=me")))
                    .containsExactly(own);
            assertThat(asList(as(workspace, account, "/overview?from=2026-12-21&to=2026-12-28")
                                    .get("tools"))
                            .stream()
                            .flatMap(tool -> asList(asMap(tool).get("counts")).stream())
                            .map(WorkItemControllerIntegrationTest::asMap)
                            .filter(count -> "PULL_REQUEST_OPENED".equals(count.get("activity")))
                            .mapToInt(count -> ((Number) Objects.requireNonNull(count.get("total"))).intValue())
                            .sum())
                    .isOne();
        }
    }

    /** Both connections read the same server. Each lets the reader open a different part of it. */
    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldCountEachPieceOfWorkOnceInTheOverviewOfTwoConnections(IdentityProviderType type) {
        boolean gitHub = type == IdentityProviderType.GITHUB;
        provider = gitHub ? ensureGitHubProvider() : ensureGitLabProvider();
        var people = Stream.of("grants-reader", "grants-peer", "grants-quiet")
                .map(login ->
                        userRepository.save(TestUserFactory.createUser(nativeIds.incrementAndGet(), login, provider)))
                .toList();
        ProviderUser reader = people.get(0);
        ProviderUser peer = people.get(1);
        ProviderUser quiet = people.get(2);
        Workspace workspace = createWorkspace("work-grants", "Work grants", "work-grants", AccountType.ORG, reader);
        connectActivitySource(workspace, provider);
        long space = Objects.requireNonNull(workspace.getId());
        long one = WorkspaceTestFixtures.sourceId(space);
        Place first = repository();
        Place shared = repository();
        for (Place place : List.of(first, shared)) connect(workspace, place);
        String opened = "2026-12-22T09:00:00Z";
        String inFirst = pull(workspace, first, reader, 1, "First", opened, Map.of());
        String inShared = pull(workspace, shared, reader, 2, "Shared", opened, Map.of());

        var connection = gitHub
                ? new Connection(space, IntegrationKind.GITHUB, new GitHubAppConfig(space + 700_000, null))
                : new Connection(space, IntegrationKind.GITLAB, new GitLabConfig(provider.getServerUrl(), 43L, null));
        ConnectionFixtures.confirmRoot(
                connection, new Connection.Root(gitHub ? 7_232L : 43L, AccountType.ORG, "readers", null));
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        long two = Objects.requireNonNull(connections.saveAndFlush(connection).getId());
        Place second = repository();
        Place closed = repository();
        for (Place place : List.of(shared, second, closed)) StoredWorkFixtures.connect(jdbc, space, two, place);
        var sharedRoot = StoredWorkFixtures.selectPlace(space, two, shared.id());
        long sharedRow = StoredWorkFixtures.mirrorId(fixtureRows, space, Long.parseLong(inShared));
        StoredWorkFixtures.selectWork(space, two, sharedRoot.itemId(), sharedRow);
        String inSecond = pull(workspace, second, reader, 3, "Second", opened, Map.of());
        String unreadable = pull(workspace, closed, reader, 4, "Unreadable", opened, Map.of());
        for (Place place : List.of(first, shared)) listed(workspace, one, place, reader);
        for (Place place : List.of(shared, second)) listed(workspace, two, place, reader);
        listed(workspace, two, closed);
        if (!gitHub)
            for (Place place : List.of(first, shared, second, closed)) access(place, "PRIVATE", "PRIVATE", "PRIVATE");

        String commented = "2026-12-23T09:00:00Z";
        var comments = List.of(
                Map.entry(inFirst, quiet),
                Map.entry(inShared, peer),
                Map.entry(inShared, peer),
                Map.entry(inShared, quiet),
                Map.entry(unreadable, peer));
        for (var comment : comments) {
            if (gitHub)
                codeComment(
                        comment.getKey(),
                        review(comment.getKey(), comment.getValue(), "COMMENTED", null, commented),
                        null,
                        comment.getValue(),
                        commented);
            else note(comment.getKey(), comment.getValue(), commented);
        }
        var membership = ensureMembership(workspace, quiet, WorkspaceRole.MEMBER);
        long account = signedIn(reader);

        overviewCounts(workspace, account, "PULL_REQUEST_OPENED", inFirst, inShared, inSecond);
        overviewCounts(workspace, account, "CODE_COMMENTED", inFirst, inShared);

        membership.setHidden(true);
        workspaceMembershipRepository.saveAndFlush(membership);
        overviewCounts(workspace, account, "PULL_REQUEST_OPENED", inFirst, inShared, inSecond);
        overviewCounts(workspace, account, "CODE_COMMENTED", inShared);

        // Only the second connection still admits the reader to the shared work, and then none does.
        listed(workspace, one, shared);
        overviewCounts(workspace, account, "PULL_REQUEST_OPENED", inFirst, inShared, inSecond);
        overviewCounts(workspace, account, "CODE_COMMENTED", inShared);
        listed(workspace, two, shared);
        overviewCounts(workspace, account, "PULL_REQUEST_OPENED", inFirst, inSecond);
        overviewCounts(workspace, account, "CODE_COMMENTED");
    }

    /** The number, its days, its list, and the open work and the rows beside it are of exactly these items. */
    private void overviewCounts(Workspace workspace, long account, String activity, String... items) {
        var overview = as(workspace, account, "/overview?from=2026-12-21&to=2026-12-28");
        var tool = asMap(asList(overview.get("tools")).getFirst());
        var count = asList(tool.get("counts")).stream()
                .map(WorkItemControllerIntegrationTest::asMap)
                .filter(row -> activity.equals(row.get("activity")))
                .findFirst()
                .orElseThrow();
        assertThat(count).as(activity).containsEntry("total", items.length);
        // All acts of one kind are of one day here.
        assertThat(asList(count.get("buckets")).stream()
                        .mapToInt(day ->
                                ((Number) Objects.requireNonNull(asMap(day).get("count"))).intValue())
                        .sum())
                .as(activity)
                .isEqualTo(items.length);
        assertThat(listedIds(as(workspace, account, "/items?size=50&" + count.get("query"))))
                .as(activity)
                .containsExactlyInAnyOrder(items);
        if (!activity.equals("PULL_REQUEST_OPENED")) return;
        assertThat(listedIds(asMap(overview.get("items")))).containsExactlyInAnyOrder(items);
        assertThat(asList(tool.get("open")).stream()
                        .map(WorkItemControllerIntegrationTest::asMap)
                        .filter(row -> !String.valueOf(row.get("type")).endsWith(".issue")))
                .singleElement()
                .satisfies(row -> assertThat(row).containsEntry("total", items.length));
    }

    private static List<String> listedIds(Map<String, Object> page) {
        return asList(page.get("content")).stream()
                .map(row -> String.valueOf(asMap(row).get("id")))
                .toList();
    }

    /** An old or stopped listing proves nothing: the reader can have lost the access since. */
    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldShowWorkOnlyWhileTheLastCompleteListingOfItsReadersIsRecent(IdentityProviderType type) {
        boolean gitHub = type == IdentityProviderType.GITHUB;
        provider = gitHub ? ensureGitHubProvider() : ensureGitLabProvider();
        ProviderUser reader = userRepository.save(
                TestUserFactory.createUser(nativeIds.incrementAndGet(), "listing-reader", provider));
        Workspace workspace = createWorkspace("work-listing", "Listing", "work-listing", AccountType.ORG, reader);
        connectActivitySource(workspace, provider);
        Place place = repository();
        connect(workspace, place);
        if (!gitHub) access(place, "PRIVATE", "PRIVATE", "PRIVATE");
        String shown = pull(workspace, place, reader, 1, "Listed", "2026-12-22T09:00:00Z", Map.of());
        long account = signedIn(reader);

        listed(workspace, place, reader);
        assertShown(workspace, account, shown);
        WorkspaceTestFixtures.stoppedListing(jdbc, place.id());
        assertShown(workspace, account);
        listed(workspace, place, reader);
        assertShown(workspace, account, shown);
        WorkspaceTestFixtures.listReaders(jdbc, List.of(place.id()), Duration.ofHours(49));
        assertShown(workspace, account);
    }

    private void assertShown(Workspace workspace, long account, String... items) {
        String period = "from=2026-12-21&to=2026-12-28";
        assertThat(listedIds(asMap(as(workspace, account, "/overview?" + period).get("items"))))
                .containsExactly(items);
        String type =
                provider.getType() == IdentityProviderType.GITHUB ? "github.pull_request" : "gitlab.merge_request";
        assertThat(listedIds(as(workspace, account, "/items?type=" + type))).containsExactly(items);
        assertThat(asList(as(workspace, account, "/counts?by=type&type=" + type).get("groups")))
                .hasSize(items.length);
    }

    @Test
    void shouldRefuseWorkToAnonymousReadersAndToPeopleOutsideTheWorkspace() {
        persistUser("testuser");
        Workspace workspace = createWorkspace(
                "work-outside", "Outside", "work-outside", AccountType.ORG, persistUser("work-outside-owner"));
        String period = "from=2026-12-21&to=2026-12-28";
        for (String path : List.of(
                "/overview?" + period,
                "/items?type=github.pull_request",
                "/items/1",
                "/counts?type=github.pull_request",
                "/durations?measure=merge&" + period)) {
            get(workspace, path).expectStatus().isNotFound().expectBody(Void.class);
            http.get()
                    .uri(WORK + path, Objects.requireNonNull(workspace.getWorkspaceSlug()))
                    .exchange()
                    .expectStatus()
                    .value(status -> assertThat(status).as(path).isIn(401, 403))
                    .expectBody(Void.class);
        }
    }

    private List<String> ids(Workspace workspace) {
        return listedIds(body(workspace, "/items?tool=github"));
    }

    @Test
    void shouldKeepIssuesAndCodeFactsFromAReaderWhomGitLabGivesOnlyTheMergeRequests() {
        provider = ensureGitLabProvider();
        ProviderUser reader =
                userRepository.save(TestUserFactory.createUser(nativeIds.incrementAndGet(), "gitlab-reader", provider));
        Workspace workspace = createWorkspace("work-kinds", "Work kinds", "work-kinds", AccountType.ORG, reader);
        connectActivitySource(workspace, provider);
        Place project = repository();
        connect(workspace, project);
        listed(workspace, project, reader);
        String change = pull(
                workspace,
                project,
                reader,
                9,
                "Failed checks",
                "2026-12-22T09:00:00Z",
                Map.of(
                        "head_sha",
                        "a".repeat(40),
                        "source_branch",
                        "topic",
                        "target_branch",
                        "main",
                        "head_pipeline_sha",
                        "a".repeat(40),
                        "head_pipeline_status",
                        "failed",
                        "head_pipeline_observed_at",
                        time("2026-12-22T09:30:00Z")));
        long account = signedIn(reader);

        access(project, "PRIVATE", "PRIVATE", "PRIVATE");
        assertThat(only(workspace, account)).containsEntry("status", "failed");
        assertThat(asMap(asList(as(workspace, account, "/gitlab/merge-requests").get("content"))
                        .getFirst()))
                .containsEntry("sourceBranch", "topic")
                .containsEntry("targetBranch", "main")
                .containsKey("pipeline");
        assertThat(count(as(workspace, account, "/counts?type=gitlab.merge_request&status=failed")
                        .get("total")))
                .isEqualTo(1);
        // The reader may read issues and there are none: a true zero.
        assertThat(count(as(workspace, account, "/counts?type=gitlab.issue").get("total")))
                .isZero();

        ProviderUser peer =
                userRepository.save(TestUserFactory.createUser(nativeIds.incrementAndGet(), "gitlab-peer", provider));
        fixtureRows.update(
                "INSERT INTO gitlab.approval(merge_request_id,user_id,approved_at) SELECT w.id,?,? FROM item i JOIN gitlab.merge_request w ON w.server_id=i.server_id AND CAST(w.native_id AS text)=i.native_id WHERE i.kind='gitlab.merge_request' AND i.id=?",
                peer.getId(),
                time("2026-12-23T09:00:00Z"),
                Long.parseLong(change));
        String reviewed = "/items?of=activity&type=gitlab.merge_request&from=2026-12-21&to=2026-12-28";
        assertThat(asList(as(workspace, account, reviewed).get("content")))
                .singleElement()
                .satisfies(row -> assertThat(asMap(row)).containsEntry("lastEventKind", "REVIEW_APPROVED"));
        note(change, peer, "2026-12-24T09:00:00Z");
        assertThat(asList(as(workspace, account, reviewed).get("content")))
                .singleElement()
                .satisfies(row -> assertThat(asMap(row)).containsEntry("lastEventKind", "CODE_COMMENTED"));

        // The failed checks were those of an earlier commit.
        fixtureRows.update("UPDATE gitlab.merge_request SET head_sha=repeat('b',40) WHERE project_id=?", project.id());
        assertThat(only(workspace, account)).containsEntry("status", "open");
        fixtureRows.update("UPDATE gitlab.merge_request SET head_sha=repeat('a',40) WHERE project_id=?", project.id());

        access(project, "DISABLED", "PRIVATE", "DISABLED");
        assertThat(asMap(asList(as(workspace, account, "/gitlab/merge-requests").get("content"))
                        .getFirst()))
                .doesNotContainKeys("sourceBranch", "targetBranch", "pipeline");
        assertThat(as(workspace, account, "/gitlab/insights")).doesNotContainKey("issues");
        assertThat(only(workspace, account)).containsEntry("status", "open");
        assertThat(as(workspace, account, "/counts?type=gitlab.issue")).doesNotContainKey("total");
        // Who reviewed the files or commented on them is not told either. That the request was opened still is.
        assertThat(asList(as(workspace, account, reviewed).get("content")))
                .singleElement()
                .satisfies(row -> assertThat(asMap(row)).containsEntry("lastEventKind", "PULL_REQUEST_OPENED"));

        // Without the files it is not known whether checks failed, and that is not zero.
        assertThat(as(workspace, account, "/counts?type=gitlab.merge_request&status=failed"))
                .doesNotContainKey("total");

        access(project, "PRIVATE", "DISABLED", "DISABLED");
        assertThat(as(workspace, account, "/counts?type=gitlab.merge_request")).doesNotContainKey("total");
        // Only a merge request has stages, and this reader may read none: that is not zero.
        assertThat(asList(as(workspace, account, "/counts?by=stage").get("groups")))
                .isEmpty();
    }

    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldOpenAnIssueOnlyForAReaderOfItsRepository(IdentityProviderType type) {
        boolean gitLab = type == IdentityProviderType.GITLAB;
        provider = gitLab ? ensureGitLabProvider() : ensureGitHubProvider();
        ProviderUser reader =
                userRepository.save(TestUserFactory.createUser(nativeIds.incrementAndGet(), "issue-reader", provider));
        Workspace workspace = createWorkspace("work-issue", "Work issue", "work-issue", AccountType.ORG, reader);
        connectActivitySource(workspace, provider);
        Place repository = repository();
        connect(workspace, repository);
        listed(workspace, repository, reader);
        if (gitLab) access(repository, "PRIVATE", "PRIVATE", "PRIVATE");
        long account = signedIn(reader);
        var issue = StoredWorkFixtures.work(jdbc, repository, false, 2, "A question", null);
        var at = time("2026-12-22T09:00:00Z");
        StoredWorkFixtures.change(
                jdbc,
                issue,
                Map.of(
                        "author_id", Objects.requireNonNull(reader.getId()),
                        "state", gitLab ? "closed" : "CLOSED",
                        "created_at", at,
                        "updated_at", at,
                        "closed_at", at));
        long space = Objects.requireNonNull(workspace.getId());
        var root = StoredWorkFixtures.selectPlace(space, WorkspaceTestFixtures.sourceId(space), repository.id());
        String id = Long.toString(
                StoredWorkFixtures.selectWork(space, root.itemId(), issue.id()).itemId());

        assertThat(as(workspace, account, "/items/" + id))
                .hasEntrySatisfying("item", item -> assertThat(asMap(item)).containsEntry("id", id))
                .hasEntrySatisfying(
                        gitLab ? "gitlab" : "github",
                        detail -> assertThat(detail).isNotNull());

        listed(workspace, repository);
        http.get()
                .uri(WORK + "/items/" + id, workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    void shouldOpenAMergeRequestOnlyInItsWorkspaceAndOnlyForAReaderOfItsProject() {
        provider = ensureGitLabProvider();
        ProviderUser reader =
                userRepository.save(TestUserFactory.createUser(nativeIds.incrementAndGet(), "gitlab-opener", provider));
        Workspace workspace = createWorkspace("open-one", "Open one", "open-one", AccountType.ORG, reader);
        connectActivitySource(workspace, provider);
        Workspace other = createWorkspace("open-one-b", "Open one B", "open-one-b", AccountType.ORG, reader);
        connectActivitySource(other, provider);
        Place open = repository();
        Place closed = repository();
        for (Place project : List.of(open, closed)) {
            connect(workspace, project);
            access(project, "PRIVATE", "PRIVATE", "PRIVATE");
        }
        listed(workspace, open, reader);
        listed(workspace, closed);
        String shown = pull(workspace, open, reader, 9, "Restore the route");
        String hidden = pull(workspace, closed, reader, 10, "Rotate the key");
        ProviderUser peer = userRepository.save(
                TestUserFactory.createUser(nativeIds.incrementAndGet(), "gitlab-answering", provider));
        fixtureRows.update(
                "INSERT INTO gitlab.approval(merge_request_id,user_id,approved_at) SELECT w.id,?,? FROM item i JOIN gitlab.merge_request w ON w.server_id=i.server_id AND CAST(w.native_id AS text)=i.native_id WHERE i.kind='gitlab.merge_request' AND i.id=?",
                peer.getId(),
                time("2026-12-23T09:00:00Z"),
                Long.parseLong(shown));
        note(shown, peer, "2026-12-24T09:00:00Z");
        long account = signedIn(reader);

        var detail = as(workspace, account, "/items/" + shown);
        assertThat(asMap(detail.get("item"))).containsEntry("id", shown);
        assertThat(detail.get("gitlab")).isNotNull();
        assertThat(detail.get("github")).isNull();
        assertThat(asList(detail.get("history")))
                .extracting(event -> asMap(event).get("kind"))
                .contains("PULL_REQUEST_OPENED", "REVIEW_APPROVED", "CODE_COMMENTED");
        // The reader is a member there too, so each 404 below is about the item.
        assertThat(asList(as(other, account, "/items?tool=gitlab").get("content")))
                .isEmpty();
        for (var refused : List.of(Map.entry(workspace, hidden), Map.entry(other, shown), Map.entry(other, hidden))) {
            http.get()
                    .uri(WORK + "/items/" + refused.getValue(), refused.getKey().getWorkspaceSlug())
                    .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                    .exchange()
                    .expectStatus()
                    .isNotFound();
        }
        listed(workspace, open);
        http.get()
                .uri(WORK + "/items/" + shown, workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .exchange()
                .expectStatus()
                .isNotFound();
    }

    @Test
    void shouldReadStoredWorkThroughAllItsPagesInBothOrders() {
        provider = ensureGitHubProvider();
        ProviderUser reader = persistUser("testuser");
        Workspace workspace = createWorkspace("work-pages", "Work pages", "work-pages", AccountType.ORG, reader);
        connectActivitySource(workspace, provider);
        Place open = repository();
        connect(workspace, open);
        listed(workspace, open, reader);
        pull(
                workspace,
                open,
                reader,
                1,
                "Oldest",
                "2026-12-01T09:00:00Z",
                Map.of("updated_at", time("2026-12-20T09:00:00Z")));
        // Two with the same times: only their ids order them.
        pull(workspace, open, reader, 2, "Twin one", "2026-12-03T09:00:00Z", Map.of());
        pull(workspace, open, reader, 3, "Twin two", "2026-12-03T09:00:00Z", Map.of());
        pull(workspace, open, reader, 4, "Later", "2026-12-10T09:00:00Z", Map.of());
        pull(workspace, open, reader, 5, "Newest", "2026-12-12T09:00:00Z", Map.of());

        String all = "/items?type=github.pull_request";
        assertThat(paged(workspace, all)).containsExactly("Oldest", "Newest", "Later", "Twin two", "Twin one");
        assertThat(paged(workspace, all + "&sort=openedAt"))
                .containsExactly("Oldest", "Twin one", "Twin two", "Later", "Newest");
    }

    /** A read that asks for a second connection while it holds one waits for itself here, until the pool gives up. */
    @Test
    void shouldAnswerEachReadOfWorkWithOneDatabaseConnection(@Autowired DataSource pooled) throws SQLException {
        provider = ensureGitHubProvider();
        ProviderUser reader = persistUser("testuser");
        Workspace workspace = createWorkspace("work-pool", "Work pool", "work-pool", AccountType.ORG, reader);
        connectActivitySource(workspace, provider);
        Place open = repository();
        connect(workspace, open);
        listed(workspace, open, reader);
        String item = pull(workspace, open, reader, 1, "Only", "2026-12-01T09:00:00Z", Map.of());

        var pool = pooled.unwrap(HikariDataSource.class);
        int connections = pool.getMaximumPoolSize();
        pool.setMaximumPoolSize(1);
        pool.getHikariPoolMXBean().softEvictConnections();
        try {
            for (var read : List.of(
                    "/work/items/" + item,
                    "/work/items?type=github.pull_request",
                    "/work/items?type=github.pull_request&of=activity&from=2026-12-01&to=2026-12-31",
                    "/work/counts?type=github.pull_request&by=status",
                    "/work/overview?from=2026-12-01&to=2026-12-31",
                    "/tools"))
                http.get()
                        .uri("/workspaces/{workspaceSlug}" + read, workspace.getWorkspaceSlug())
                        .headers(TestAuthUtils.withCurrentUser())
                        .exchange()
                        .expectStatus()
                        .value(status -> assertThat(status).as(read).isEqualTo(200))
                        .expectBody(Void.class);
        } finally {
            pool.setMaximumPoolSize(connections);
        }
    }

    /** The titles of all pages of one item each. */
    private List<String> paged(Workspace workspace, String question) {
        var titles = new ArrayList<String>();
        var next = "";
        for (int page = 0; page < 10; page++) {
            var answer = body(workspace, question + "&size=1" + next);
            asList(answer.get("content"))
                    .forEach(row -> titles.add(
                            String.valueOf(asMap(asMap(row).get("reference")).get("title"))));
            if (answer.get("nextCursor") == null) return titles;
            next = "&cursor=" + answer.get("nextCursor");
        }
        throw new AssertionError("The pages do not end: " + titles);
    }

    @Test
    void shouldNamePeopleWithoutTheOrderOfTheirNumbersAndOpenTheirClosedWork() {
        provider = ensureGitHubProvider();
        ProviderUser reader = persistUser("testuser");
        ProviderUser busy = persistUser("busy");
        ProviderUser recent = persistUser("recent");
        ProviderUser guest = persistUser("guest");
        Workspace workspace = createWorkspace("work-people", "Work people", "work-people", AccountType.ORG, reader);
        connectActivitySource(workspace, provider);
        Place open = repository();
        connect(workspace, open);
        listed(workspace, open, reader);
        long member = Objects.requireNonNull(
                ensureMembership(workspace, busy, WorkspaceRole.MEMBER).getAccountId());

        // The member and the guest are only on closed work, and nothing recorded what they did.
        Map<String, Object> closed = Map.of("state", "CLOSED");
        pull(workspace, open, reader, 1, "Oldest", "2026-12-01T09:00:00Z", Map.of());
        for (int number = 2; number < 5; number++)
            pull(workspace, open, busy, number, "Busy " + number, "2026-12-10T09:00:00Z", closed);
        pull(workspace, open, recent, 5, "Recent", "2026-12-20T09:00:00Z", Map.of());
        pull(workspace, open, guest, 6, "Guest", "2026-12-05T09:00:00Z", closed);

        String byPerson = "/counts?type=github.pull_request&by=person";
        var counts = body(workspace, byPerson);
        assertThat(asMap(asList(counts.get("groups")).getFirst())).containsEntry("viewer", true);
        assertThat(asList(counts.get("groups")).stream()
                        .skip(1)
                        .map(group -> asMap(asMap(group).get("by")).get("person")))
                .containsExactly(
                        "github.account." + recent.getId(), "member." + member, "github.account." + guest.getId());
        assertThat(groups(counts)).containsEntry("member." + member, 3);
        for (var group : asList(counts.get("groups")))
            assertThat(asMap(asMap(group).get("person")))
                    .containsEntry("key", asMap(asMap(group).get("by")).get("person"))
                    .containsKeys("name", "account");
        assertThat(asMap(asList(body(workspace, "/counts?type=github.pull_request&by=type")
                                .get("groups"))
                        .getFirst()))
                .doesNotContainKey("person");
        opensWhatItCounts(workspace, byPerson);
        assertThat(count(body(workspace, "/counts?type=github.pull_request&person=member." + member)
                        .get("total")))
                .isEqualTo(3);
        assertThat(body(workspace, "/counts?type=github.pull_request&person=member.999999999"))
                .doesNotContainKey("total");
    }

    @Test
    void shouldListExactlyTheItemsThatItsActivityCounts() {
        provider = ensureGitHubProvider();
        ProviderUser reader = persistUser("testuser");
        ProviderUser peer = persistUser("peer");
        // They acted only where the reader may not read, so no answer may name them.
        ProviderUser unseen = persistUser("unseen");
        Workspace workspace =
                createWorkspace("work-activity", "Work activity", "work-activity", AccountType.ORG, reader);
        connectActivitySource(workspace, provider);
        Place open = repository();
        Place closed = repository();
        for (Place repository : List.of(open, closed)) {
            connect(workspace, repository);
        }
        // The older work of the unreadable repository is not imported, and that is not told either.
        imported(open);
        listed(workspace, open, reader);
        listed(workspace, closed);
        String first = pull(workspace, open, reader, 1, "First", "2026-12-14T09:00:00Z", Map.of());
        String second = pull(workspace, open, peer, 2, "Second", "2026-12-22T09:00:00Z", Map.of());
        pull(workspace, closed, unseen, 3, "Unreadable", "2026-12-22T09:00:00Z", Map.of());

        var counted =
                body(workspace, "/counts?of=activity&type=github.pull_request&from=2026-12-21&to=2026-12-28&by=type");
        assertThat(count(counted.get("total"))).isEqualTo(1);
        assertThat(asMap(asMap(counted.get("total")).get("before")).get("count"))
                .isEqualTo(1);
        assertThat(asList(counted.get("groups"))).singleElement().satisfies(group -> {
            assertThat(asMap(asMap(group).get("by"))).containsEntry("type", "github.pull_request");
            assertThat(asList(body(workspace, "/items?" + asMap(group).get("query"))
                            .get("content")))
                    .singleElement()
                    .satisfies(row -> assertThat(asMap(row))
                            .containsEntry("id", second)
                            .containsEntry("status", "open")
                            .containsEntry("lastEventKind", "PULL_REQUEST_OPENED"));
        });

        var overview = body(workspace, "/overview?from=2026-12-21&to=2026-12-28&size=1");
        assertThat(asList(asMap(overview.get("items")).get("content")))
                .singleElement()
                .satisfies(row -> assertThat(asMap(row)).containsEntry("id", second));
        assertThat(asList(body(workspace, "/items?" + overview.get("query")).get("content")))
                .hasSize(1);
        assertThat(asList(overview.get("tools"))).singleElement().satisfies(tool -> {
            assertThat(asMap(tool)).containsEntry("tool", "GITHUB").containsEntry("complete", true);
            var counts = asList(asMap(tool).get("counts")).stream()
                    .collect(Collectors.toMap(count -> asMap(count).get("key"), count -> asMap(count)));
            // The unreadable request was opened on the same day, and is in no number and behind no query.
            var opened = Objects.requireNonNull(counts.get("github.pull_request.pull_request_opened"));
            assertThat(opened)
                    .containsEntry("type", "github.pull_request")
                    .containsEntry("activity", "PULL_REQUEST_OPENED")
                    .containsEntry("total", 1)
                    .containsEntry("before", 1)
                    .containsEntry("bucket", "DAY")
                    .doesNotContainKey("missing");
            assertThat(asList(opened.get("buckets")))
                    .hasSize(7)
                    .element(1)
                    .isEqualTo(Map.of("start", "2026-12-22", "count", 1));
            assertThat(asList(body(workspace, "/items?" + opened.get("query")).get("content")))
                    .singleElement()
                    .satisfies(row -> assertThat(asMap(row)).containsEntry("id", second));
            // Nothing was merged, and the reader may read such work: that is zero, with a list that is empty.
            var merged = Objects.requireNonNull(counts.get("github.pull_request.pull_request_merged"));
            assertThat(merged).containsEntry("total", 0).containsEntry("before", 0);
            assertThat(asList(merged.get("buckets"))).hasSize(7);
            assertThat(asList(body(workspace, "/items?" + merged.get("query")).get("content")))
                    .isEmpty();
            assertThat(counts).containsKeys("github.pull_request.reviewed", "github.issue.issue_closed");
            // Open work is what is open now, so also what had no activity in the period. The unreadable one is not
            // told.
            assertThat(asList(asMap(tool).get("open")))
                    .extracting(
                            lane -> asMap(lane).get("type"), lane -> asMap(lane).get("total"))
                    .containsExactly(tuple("github.issue", 0), tuple("github.pull_request", 2));
            var status = asMap(asList(
                            asMap(asList(asMap(tool).get("open")).getLast()).get("statuses"))
                    .getFirst());
            assertThat(status).containsEntry("status", "open").containsEntry("count", 2);
            assertThat(asList(body(workspace, "/items?" + status.get("query")).get("content")))
                    .hasSize(2);
        });
        var year = body(workspace, "/overview?from=2026-06-01&to=2026-12-28&person=me");
        var mine = asMap(asList(asMap(asList(year.get("tools")).getFirst()).get("counts")).stream()
                .filter(count -> "PULL_REQUEST_OPENED".equals(asMap(count).get("activity")))
                .findFirst()
                .orElseThrow());
        assertThat(mine).containsEntry("total", 1).containsEntry("bucket", "WEEK");
        assertThat(asList(mine.get("buckets"))).first().isEqualTo(Map.of("start", "2026-06-01", "count", 0));
        assertThat(asList(body(workspace, "/overview?from=2026-12-21&to=2026-12-28&tool=gitlab")
                        .get("tools")))
                .isEmpty();
        get(workspace, "/overview?from=2026-12-21&to=2026-12-28&person=github.account.999999999")
                .expectStatus()
                .isNotFound();
        for (String refused : List.of(
                "/overview",
                "/overview?from=2026-12-21&to=2026-12-28&tool=unknown",
                "/overview?from=2026-12-21&to=2026-12-28&type=github.issue",
                "/overview?from=2026-12-21&to=2026-12-28&tool=gitlab&size=51",
                "/items?type=github.pull_request&event=REVIEWED",
                "/items?of=activity&tool=github&event=UNKNOWN&from=2026-12-21&to=2026-12-28"))
            get(workspace, refused).expectStatus().isBadRequest().expectBody(Void.class);

        String all = "/items?of=activity&type=github.pull_request&from=2026-12-14&to=2026-12-28&size=1";
        var page = body(workspace, all);
        assertThat(asMap(asList(page.get("content")).getFirst())).containsEntry("id", second);
        var next = body(workspace, all + "&cursor=" + page.get("nextCursor"));
        assertThat(asMap(asList(next.get("content")).getFirst())).containsEntry("id", first);
        assertThat(next).doesNotContainKey("nextCursor");

        var people = body(workspace, "/counts?of=activity&from=2026-12-14&to=2026-12-28&by=person");
        assertThat(asList(people.get("groups")))
                .extracting(group -> asMap(asMap(group).get("by")).get("person"))
                // The reader is the first, although the other person was active later.
                .containsExactly("member." + accountId(reader), "github.account." + peer.getId());
        assertThat(asMap(asList(people.get("groups")).getFirst())).containsEntry("viewer", true);
        assertThat(asMap(asList(people.get("groups")).getLast())).doesNotContainKeys("count", "viewer");
        assertThat(asMap(asMap(asList(people.get("groups")).getLast()).get("person")))
                .containsEntry("key", "github.account." + peer.getId());

        String unseenActs = "/counts?of=activity&from=2026-12-14&to=2026-12-28&person=github.account." + unseen.getId();
        assertThat(body(workspace, unseenActs)).doesNotContainKey("total");

        // Of a hidden person nothing is told, not even zero. A hidden reader still has their own work.
        String ofPerson = "/counts?of=activity&type=github.pull_request&from=2026-12-14&to=2026-12-28&person=";
        assertThat(count(body(workspace, ofPerson + "github.account." + peer.getId())
                        .get("total")))
                .isEqualTo(1);
        for (ProviderUser user : new ProviderUser[] {peer, reader}) {
            var membership = ensureMembership(workspace, user, WorkspaceRole.MEMBER);
            membership.setHidden(true);
            workspaceMembershipRepository.saveAndFlush(membership);
        }
        for (var key : List.of("github.account." + peer.getId(), "member." + accountId(peer), "member.999999999"))
            assertThat(body(workspace, ofPerson + key)).as(key).doesNotContainKey("total");
        assertThat(count(body(workspace, ofPerson + "me").get("total"))).isEqualTo(1);
        assertThat(count(body(workspace, "/counts?type=github.pull_request&person=me")
                        .get("total")))
                .isEqualTo(1);
        assertThat(titles(workspace, "/items?type=github.pull_request&person=me"))
                .containsExactly("First");
        assertThat(count(body(
                                workspace,
                                "/counts?of=activity&type=github.pull_request&from=2026-11-02&to=2026-11-09&person=me")
                        .get("total")))
                .isZero();
        // An account that the hidden member no longer has linked stays without a name too.
        fixtureRows.update("UPDATE identity SET disabled_at=now() WHERE account_id=?", accountId(peer));
        assertThat(body(workspace, ofPerson + "github.account." + peer.getId())).doesNotContainKey("total");
        assertThat(asList(body(workspace, "/counts?of=activity&from=2026-12-14&to=2026-12-28&by=person")
                        .get("groups")))
                .extracting(group -> asMap(asMap(group).get("by")).get("person"))
                .containsExactly("member." + accountId(reader));
        // One person's open work says nothing about how long it waits.
        assertThat(asList(body(workspace, "/counts?type=github.pull_request&by=status&person=me")
                        .get("groups")))
                .singleElement()
                .satisfies(group -> assertThat(asMap(group)).doesNotContainKey("oldest"));

        // A request that names only a team waits for a review too.
        OrganizationJobs.workspace(workspace.getId())
                .run(() -> fixtureRows.update(
                        """
                WITH owner AS (INSERT INTO github.organization(server_id,native_id,login) VALUES (?,?,'asked') RETURNING id),
                asked AS (INSERT INTO github.team(server_id,native_id,organization_id,name,slug)
                    SELECT ?,?,id,'App','app' FROM owner RETURNING id)
                INSERT INTO github.requested_team(pull_request_id,team_id)
                SELECT w.id,asked.id FROM asked,item i JOIN github.pull_request w ON w.server_id=i.server_id AND CAST(w.native_id AS text)=i.native_id WHERE i.id=?
                """,
                        provider.getId(),
                        nativeIds.incrementAndGet(),
                        provider.getId(),
                        nativeIds.incrementAndGet(),
                        Long.parseLong(second)));
        assertThat(asList(body(workspace, "/items?type=github.pull_request&status=review")
                        .get("content")))
                .singleElement()
                .satisfies(row -> assertThat(asMap(row)).containsEntry("id", second));
    }

    @Test
    void shouldTellNothingOfAHiddenPersonWhoIsAskedTogetherWithAVisibleOne() {
        provider = ensureGitHubProvider();
        ProviderUser reader = persistUser("testuser");
        ProviderUser guest = persistUser("guest");
        ProviderUser withheld = persistUser("quiet-peer");
        Workspace workspace = createWorkspace("work-mixed", "Work mixed", "work-mixed", AccountType.ORG, reader);
        connectActivitySource(workspace, provider);
        Place open = repository();
        connect(workspace, open);
        imported(open);
        listed(workspace, open, reader);
        var membership = ensureMembership(workspace, withheld, WorkspaceRole.MEMBER);
        // The hidden person has work of their own in both periods, and the latest act on the work of the reader.
        pull(workspace, open, reader, 1, "Mine before", "2026-12-15T09:00:00Z", Map.of());
        pull(workspace, open, withheld, 2, "Theirs before", "2026-12-16T09:00:00Z", Map.of());
        String mine = pull(workspace, open, reader, 3, "Mine", "2026-12-22T09:00:00Z", Map.of());
        pull(workspace, open, withheld, 4, "Theirs", "2026-12-23T09:00:00Z", Map.of());
        pull(workspace, open, guest, 5, "Guest", "2026-12-24T09:00:00Z", Map.of());
        review(mine, withheld, "APPROVED", null, "2026-12-25T09:00:00Z");

        String period = "from=2026-12-21&to=2026-12-28";
        var questions = List.of(
                "/overview?" + period,
                "/counts?of=activity&type=github.pull_request&by=event&" + period,
                "/counts?of=activity&type=github.pull_request&by=day&" + period,
                "/items?of=activity&type=github.pull_request&" + period,
                "/counts?type=github.pull_request&by=status",
                "/counts?type=github.pull_request&by=type&role=reviewer",
                "/items?type=github.pull_request");
        String member = "member." + accountId(withheld);
        // While the member is shown, each of these questions tells more with them than without.
        for (String question : questions)
            assertThat(answer(workspace, question, List.of("me", member), member))
                    .as(question)
                    .isNotEqualTo(answer(workspace, question, List.of("me"), member));

        membership.setHidden(true);
        workspaceMembershipRepository.saveAndFlush(membership);
        var visible = List.of("me", "member." + accountId(reader), "github.account." + guest.getId());
        for (String absent :
                List.of(member, "github.account." + withheld.getId(), "member.999999999", "github.account.999999999")) {
            for (String question : questions) {
                for (String person : visible) {
                    String alone = answer(workspace, question, List.of(person), absent);
                    assertThat(alone).as(question).doesNotContain("quiet-peer", "Theirs");
                    for (var asked : List.of(List.of(person, absent), List.of(absent, person)))
                        assertThat(answer(workspace, question, asked, absent))
                                .as("%s of %s", question, asked)
                                .isEqualTo(alone);
                }
            }
            get(workspace, "/overview?" + period + "&person=" + absent)
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
        }

        // Somebody who is no member of the workspace is hidden in the same way.
        String outside = "github.account." + guest.getId();
        personSettings.hide(Objects.requireNonNull(workspace.getId()), Objects.requireNonNull(guest.getId()), true);
        for (String question : questions)
            assertThat(answer(workspace, question, List.of("me", outside), outside))
                    .as(question)
                    .isEqualTo(answer(workspace, question, List.of("me"), outside));
        get(workspace, "/overview?" + period + "&person=" + outside)
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    /** The answer without its time and without the echo of one key, which only the reader told. */
    private String answer(Workspace workspace, String question, List<String> people, String echo) {
        String body = Objects.requireNonNull(get(workspace, question + "&person=" + String.join("&person=", people))
                .expectStatus()
                .isOk()
                .expectBody(String.class)
                .returnResult()
                .getResponseBody());
        return body.replaceAll("\"asOf\":\"[^\"]*\"", "").replace("person=" + echo + "&", "");
    }

    @Test
    void shouldCompareAPeriodOnlyIfTheOlderWorkOfEveryReadableRepositoryIsImported() {
        provider = ensureGitHubProvider();
        ProviderUser reader = persistUser("testuser");
        Workspace workspace =
                createWorkspace("work-compared", "Work compared", "work-compared", AccountType.ORG, reader);
        connectActivitySource(workspace, provider);
        Place old = repository();
        Place young = repository();
        for (Place repository : List.of(old, young)) {
            connect(workspace, repository);
            listed(workspace, repository, reader);
        }
        pull(workspace, old, reader, 1, "Earlier", "2026-12-14T09:00:00Z", Map.of());
        pull(workspace, young, reader, 2, "First of its repository", "2026-12-22T09:00:00Z", Map.of());

        // Neither, then one of two: the number stays with a warning, and nothing stands beside it.
        assertThat(compared(workspace, "pull_request_opened"))
                .containsEntry("total", 1)
                .doesNotContainKey("before");
        imported(old);
        assertThat(compared(workspace, "pull_request_opened"))
                .containsEntry("total", 1)
                .doesNotContainKey("before");
        assertThat(compared(workspace, "pull_request_merged"))
                .containsEntry("total", 0)
                .doesNotContainKey("before");
        String counts = "/counts?of=activity&type=github.pull_request&from=2026-12-21&to=2026-12-28&by=type";
        assertThat(asMap(body(workspace, counts).get("total"))).doesNotContainKey("before");
        assertThat(asMap(asList(body(workspace, counts).get("groups")).getFirst()))
                .containsEntry("count", 1)
                .doesNotContainKey("before");

        assertThat(tool(workspace)).containsEntry("complete", true).containsEntry("historyComplete", false);

        // The young repository had no work in the period before. Its import is complete, so that is a zero.
        imported(young);
        assertThat(compared(workspace, "pull_request_opened"))
                .containsEntry("total", 1)
                .containsEntry("before", 1);
        assertThat(compared(workspace, "pull_request_merged"))
                .containsEntry("total", 0)
                .containsEntry("before", 0);
        assertThat(tool(workspace)).containsEntry("historyComplete", true);
    }

    private Map<String, Object> tool(Workspace workspace) {
        return asMap(asList(body(workspace, "/overview?from=2026-12-21&to=2026-12-28")
                        .get("tools"))
                .getFirst());
    }

    private Map<String, Object> compared(Workspace workspace, String measure) {
        return asList(tool(workspace).get("counts")).stream()
                .map(WorkItemControllerIntegrationTest::asMap)
                .filter(count -> ("github.pull_request." + measure).equals(count.get("key")))
                .findFirst()
                .orElseThrow();
    }

    /** The import of the older issues and pull requests reached the first one. */
    private void imported(Place repository) {
        fixtureRows.update(
                "UPDATE github.connected_repository SET issue_backfill_high_water_mark=0,"
                        + "pull_request_backfill_high_water_mark=9,pull_request_backfill_checkpoint=0 WHERE native_id=?",
                repository.nativeId());
    }

    @Test
    void shouldCreditAMergeAndACloseToWhoeverDidThemAndToNobodyIfTheToolDoesNotSay() {
        provider = ensureGitHubProvider();
        ProviderUser author = persistUser("testuser");
        ProviderUser maintainer = persistUser("maintainer");
        Workspace workspace = createWorkspace("work-credit", "Credit", "work-credit", AccountType.ORG, author);
        connectActivitySource(workspace, provider);
        Place repository = repository();
        connect(workspace, repository);
        listed(workspace, repository, author);
        Timestamp end = time("2026-12-22T09:00:00Z");
        pull(
                workspace,
                repository,
                author,
                1,
                "Merged",
                "2026-11-02T09:00:00Z",
                Map.of(
                        "state",
                        "MERGED",
                        "merged",
                        true,
                        "merged_at",
                        end,
                        "closed_at",
                        end,
                        "merged_by_id",
                        maintainer.getId()));
        pull(
                workspace,
                repository,
                author,
                2,
                "Closed",
                "2026-11-02T09:00:00Z",
                Map.of("state", "CLOSED", "closed_at", end, "head_sha", "a".repeat(40)));
        // A comment stored this one without its head, so nobody knows whether it was merged.
        pull(
                workspace,
                repository,
                author,
                3,
                "Closed or merged",
                "2026-11-02T09:00:00Z",
                Map.of("state", "CLOSED", "closed_at", end));

        String december = "?of=activity&type=github.pull_request&from=2026-12-21&to=2026-12-28";
        assertThat(count(body(workspace, "/counts" + december).get("total"))).isEqualTo(2);
        assertThat(groups(body(workspace, "/counts" + december + "&by=person")))
                .containsExactlyEntriesOf(Map.of("github.account." + maintainer.getId(), 1));
        assertThat(titles(workspace, "/items" + december + "&person=github.account." + maintainer.getId()))
                .containsExactly("Merged");
        assertThat(titles(workspace, "/items" + december + "&person=me")).isEmpty();
    }

    @Test
    void shouldTellEachActOnGitHubWorkOnceAndNoneThatWasNotSentOrIsNoReview() {
        provider = ensureGitHubProvider();
        ProviderUser author = persistUser("testuser");
        ProviderUser peer = persistUser("peer");
        ProviderUser waiting = persistUser("waiting");
        ProviderUser answering = persistUser("answering");
        ProviderUser dismissed = persistUser("dismissed");
        Workspace workspace = createWorkspace("work-acts", "Acts", "work-acts", AccountType.ORG, author);
        connectActivitySource(workspace, provider);
        Place repository = repository();
        connect(workspace, repository);
        listed(workspace, repository, author);
        String at = "2026-12-22T09:00:00Z";
        String change = pull(workspace, repository, author, 1, "Reviewed", at, Map.of());
        long comment = codeComment(change, review(change, peer, "COMMENTED", "Two notes", at), null, peer, at);
        codeComment(change, review(change, waiting, "PENDING", null, at), null, waiting, at);
        codeComment(change, review(change, answering, "COMMENTED", null, at), comment, answering, at);
        review(change, dismissed, "DISMISSED", "Not yet", at);
        review(change, author, "COMMENTED", "My own work", at);
        var closed = StoredWorkFixtures.work(jdbc, repository, false, 2, "Closed", null);
        long stored = closed.id();
        StoredWorkFixtures.change(
                jdbc,
                closed,
                Map.of(
                        "author_id",
                        author.getId(),
                        "state",
                        "CLOSED",
                        "created_at",
                        time(at),
                        "updated_at",
                        time(at),
                        "closed_at",
                        time(at),
                        "closed_by_id",
                        peer.getId()));
        long space = Objects.requireNonNull(workspace.getId());
        long parent = Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT parent_item_id FROM item_connection WHERE workspace_id=? AND item_id=? AND connection_id=?",
                Long.class,
                space,
                Long.parseLong(change),
                WorkspaceTestFixtures.sourceId(space)));
        StoredWorkFixtures.selectWork(space, parent, stored);
        fixtureRows.update("""
                INSERT INTO github.comment(server_id,native_id,issue_id,author_id,body,created_at,updated_at)
                VALUES (?,?,?,?,'Which release?',CAST(? AS timestamptz),CAST(? AS timestamptz))
                """, repository.serverId(), nativeIds.incrementAndGet(), stored, answering.getId(), at, at);

        var names = Stream.of(author, peer, waiting, answering, dismissed)
                .collect(Collectors.toMap(user -> "github.account." + user.getId(), ProviderUser::getLogin));
        var acts = activity.stream()
                .filter(reader -> reader.covers(IntegrationKind.GITHUB))
                .flatMap(reader -> OrganizationJobs.workspace(workspace.getId())
                        .call(() -> reader.activity(
                                space,
                                accountId(author),
                                Instant.parse("2026-12-22T00:00:00Z"),
                                Instant.parse("2026-12-23T00:00:00Z")))
                        .events()
                        .stream())
                .map(event -> names.get(Objects.requireNonNull(event.actor()).key()) + " " + event.kind());
        assertThat(acts)
                .containsExactlyInAnyOrder(
                        "testuser PULL_REQUEST_OPENED",
                        "peer REVIEW_COMMENTED",
                        "peer CODE_COMMENTED",
                        "answering CODE_COMMENTED",
                        "dismissed REVIEW_COMMENTED",
                        "testuser ISSUE_OPENED",
                        "peer ISSUE_CLOSED",
                        "answering COMMENTED");
    }

    /** The number is of work. Each comment only says on which UTC days the work had one. */
    @ParameterizedTest
    @EnumSource(
            value = IdentityProviderType.class,
            names = {"GITHUB", "GITLAB"})
    void shouldCountWorkWithManyCommentsOnceAndShowItOnEachUtcDayOfAComment(IdentityProviderType type) {
        boolean gitHub = type == IdentityProviderType.GITHUB;
        provider = gitHub ? ensureGitHubProvider() : ensureGitLabProvider();
        var people = Stream.of("comments-reader", "comments-peer")
                .map(login ->
                        userRepository.save(TestUserFactory.createUser(nativeIds.incrementAndGet(), login, provider)))
                .toList();
        ProviderUser reader = people.getFirst();
        ProviderUser peer = people.getLast();
        Workspace workspace = createWorkspace("work-comments", "Comments", "work-comments", AccountType.ORG, reader);
        connectActivitySource(workspace, provider);
        Place place = repository();
        connect(workspace, place);
        if (!gitHub) access(place, "PRIVATE", "PRIVATE", "PRIVATE");
        listed(workspace, place, reader);
        String item = pull(workspace, place, reader, 1, "Discussed", "2026-12-14T09:00:00Z", Map.of());
        for (String at : List.of(
                "2026-12-20T23:59:59Z",
                "2026-12-21T00:00:00Z",
                "2026-12-21T23:59:59Z",
                "2026-12-22T00:00:00Z",
                "2026-12-22T09:00:00Z",
                "2026-12-24T00:00:00Z")) {
            if (gitHub) codeComment(item, review(item, peer, "COMMENTED", null, at), null, peer, at);
            else note(item, peer, at);
        }

        var overview = as(workspace, signedIn(reader), "/overview?from=2026-12-21&to=2026-12-24");
        var comments = asList(asMap(asList(overview.get("tools")).getFirst()).get("counts")).stream()
                .map(WorkItemControllerIntegrationTest::asMap)
                .filter(count -> "CODE_COMMENTED".equals(count.get("activity")))
                .findFirst()
                .orElseThrow();

        assertThat(comments).containsEntry("total", 1);
        assertThat(asList(comments.get("buckets")))
                .extracting(day -> asMap(day).get("start") + " " + asMap(day).get("count"))
                .containsExactly("2026-12-21 1", "2026-12-22 1", "2026-12-23 0");
    }

    @Test
    void shouldPutReviewsAndCommentsOnTheirUtcDayAndLeaveOutTheEndOfThePeriod() {
        provider = ensureGitHubProvider();
        ProviderUser author = persistUser("testuser");
        ProviderUser peer = persistUser("peer");
        Workspace workspace = createWorkspace("work-days", "Days", "work-days", AccountType.ORG, author);
        connectActivitySource(workspace, provider);
        Place repository = repository();
        connect(workspace, repository);
        listed(workspace, repository, author);
        String change = pull(workspace, repository, author, 1, "Reviewed", "2026-12-20T09:00:00Z", Map.of());
        long first = review(change, peer, "COMMENTED", "Two notes", "2026-12-21T23:59:59Z");
        review(change, peer, "COMMENTED", "One more", "2026-12-23T00:00:00Z");
        for (String at :
                List.of("2026-12-21T09:00:00Z", "2026-12-21T23:59:59Z", "2026-12-22T00:00:00Z", "2026-12-23T00:00:00Z"))
            codeComment(change, first, null, peer, at);

        var acts = activity.stream()
                .filter(reader -> reader.covers(IntegrationKind.GITHUB))
                .flatMap(reader -> OrganizationJobs.workspace(workspace.getId())
                        .call(() -> reader.activity(
                                Objects.requireNonNull(workspace.getId()),
                                accountId(author),
                                Instant.parse("2026-12-21T00:00:00Z"),
                                Instant.parse("2026-12-23T00:00:00Z")))
                        .events()
                        .stream());
        assertThat(acts)
                .extracting(event -> event.kind() + " " + event.at() + " " + event.day())
                .containsExactlyInAnyOrder(
                        "REVIEW_COMMENTED 2026-12-21T23:59:59Z 2026-12-21",
                        "CODE_COMMENTED 2026-12-21T23:59:59Z 2026-12-21",
                        "CODE_COMMENTED 2026-12-22T00:00:00Z 2026-12-22");
    }

    /** The promise of every number: its query lists that many items. */
    private void opensWhatItCounts(Workspace workspace, String question) {
        var groups = asList(body(workspace, question).get("groups"));
        assertThat(groups).as(question).isNotEmpty();
        for (var group : groups) {
            var query = asMap(group).get("query");
            assertThat(asList(body(workspace, "/items?size=50&" + query).get("content")))
                    .as("%s", query)
                    .hasSize(((Number) Objects.requireNonNull(asMap(group).get("count"))).intValue());
        }
    }

    /** Stores a review of the pull request. */
    private long review(String item, ProviderUser reviewer, String state, @Nullable String body, String at) {
        return Objects.requireNonNull(fixtureRows.queryForObject(
                """
                INSERT INTO github.review(server_id,native_id,pull_request_id,author_id,state,body,html_url,
                    is_dismissed,submitted_at,created_at,updated_at)
                SELECT w.server_id,?,w.id,?,?,?,'https://example.com/review',false,?,?,?
                FROM item i JOIN github.pull_request w ON w.server_id=i.server_id AND CAST(w.native_id AS text)=i.native_id WHERE i.id=? RETURNING id
                """,
                Long.class,
                nativeIds.incrementAndGet(),
                reviewer.getId(),
                state,
                body,
                time(at),
                time(at),
                time(at),
                Long.parseLong(item)));
    }

    /** Stores a comment on the code of the pull request, in a thread of its own. */
    private long codeComment(String item, long review, @Nullable Long answers, ProviderUser author, String at) {
        long thread = Objects.requireNonNull(
                fixtureRows.queryForObject("""
                INSERT INTO github.review_thread(server_id,native_id,pull_request_id,state)
                SELECT w.server_id,?,w.id,'UNRESOLVED' FROM item i JOIN github.pull_request w ON w.server_id=i.server_id AND CAST(w.native_id AS text)=i.native_id
                WHERE i.id=? RETURNING id
                """, Long.class, nativeIds.incrementAndGet(), Long.parseLong(item)));
        return Objects.requireNonNull(fixtureRows.queryForObject(
                """
                INSERT INTO github.review_comment(server_id,native_id,pull_request_id,review_id,in_reply_to_id,
                    thread_id,author_id,body,line,original_line,created_at,updated_at)
                SELECT t.server_id,?,t.pull_request_id,?,?,t.id,?,'Name this value.',1,1,?,?
                FROM github.review_thread t WHERE t.id=? RETURNING id
                """,
                Long.class,
                nativeIds.incrementAndGet(),
                review,
                answers,
                author.getId(),
                time(at),
                time(at),
                thread));
    }

    /** Stores a note on the code of the merge request, in a thread of its own. */
    private void note(String item, ProviderUser author, String at) {
        fixtureRows.update("""
                WITH thread AS (INSERT INTO gitlab.discussion(server_id,merge_request_id)
                    SELECT w.server_id,w.id FROM item i JOIN gitlab.merge_request w ON w.server_id=i.server_id AND CAST(w.native_id AS text)=i.native_id WHERE i.id=? RETURNING *)
                INSERT INTO gitlab.note(server_id,native_id,merge_request_id,discussion_id,author_id,body,new_path,new_line,
                    created_at,updated_at)
                SELECT server_id,?,merge_request_id,id,?,'Name this value.','src/App.java',1,?,? FROM thread
                """, Long.parseLong(item), nativeIds.incrementAndGet(), author.getId(), time(at), time(at));
    }

    private void access(Place project, String issues, String changes, String files) {
        fixtureRows.update("""
                UPDATE gitlab.project SET issues_access=?,merge_requests_access=?,repository_access=?,
                    feature_access_read_at=now() - interval '1 minute' WHERE id=?
                """, issues, changes, files, project.id());
    }

    private Map<String, Object> only(Workspace workspace, long account) {
        var content = asList(
                as(workspace, account, "/items?type=gitlab.merge_request").get("content"));
        assertThat(content).hasSize(1);
        return asMap(content.getFirst());
    }

    /** An account from an import opens nothing until its person signs in. */
    private long signedIn(ProviderUser user) {
        var account = accountRepository.findById(accountId(user)).orElseThrow();
        account.claim();
        return Objects.requireNonNull(accountRepository.saveAndFlush(account).getId());
    }

    private Map<String, Object> as(Workspace workspace, long account, String path) {
        return Objects.requireNonNull(http.get()
                .uri(WORK + path, workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + account))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<Map<String, Object>>() {})
                .returnResult()
                .getResponseBody());
    }

    private Map<String, Object> body(Workspace workspace, String path) {
        return Objects.requireNonNull(get(workspace, path)
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<Map<String, Object>>() {})
                .returnResult()
                .getResponseBody());
    }

    private List<String> titles(Workspace workspace, String path) {
        return asList(body(workspace, path).get("content")).stream()
                .map(row -> String.valueOf(asMap(asMap(row).get("reference")).get("title")))
                .toList();
    }

    /** The count of each group by the value of its one key. */
    private static Map<String, Integer> groups(Map<String, Object> counts) {
        return asList(counts.get("groups")).stream()
                .map(WorkItemControllerIntegrationTest::asMap)
                .collect(Collectors.toMap(
                        group -> String.valueOf(
                                asMap(group.get("by")).values().iterator().next()),
                        group -> ((Number) Objects.requireNonNull(group.get("count"))).intValue()));
    }

    private static int count(@Nullable Object counted) {
        return ((Number) Objects.requireNonNull(asMap(counted).get("count"))).intValue();
    }

    @SuppressWarnings("unchecked") // parsed JSON
    private static Map<String, Object> asMap(@Nullable Object value) {
        return (Map<String, Object>) Objects.requireNonNull(value);
    }

    @SuppressWarnings("unchecked") // parsed JSON
    private static List<Object> asList(@Nullable Object value) {
        return (List<Object>) Objects.requireNonNull(value);
    }

    private String pull(Workspace workspace, Place repository, ProviderUser author, int number, String title) {
        return pull(workspace, repository, author, number, title, "2026-03-04T12:00:00Z", Map.of());
    }

    private String pull(
            Workspace workspace,
            Place repository,
            ProviderUser author,
            int number,
            String title,
            String opened,
            Map<String, Object> facts) {
        long space = Objects.requireNonNull(workspace.getId());
        var root = StoredWorkFixtures.selectPlace(space, WorkspaceTestFixtures.sourceId(space), repository.id());
        var work = StoredWorkFixtures.work(jdbc, repository, true, number, title, null);
        var values = new HashMap<String, @Nullable Object>();
        values.put("author_id", author.getId());
        values.put("created_at", time(opened));
        values.put("updated_at", Timestamp.from(Instant.parse(opened).plusSeconds(86_400)));
        values.put("head_sha", null);
        values.putAll(facts);
        StoredWorkFixtures.change(jdbc, work, values);
        var item = StoredWorkFixtures.selectWork(space, root.itemId(), work.id());
        return Long.toString(item.itemId());
    }

    private Place repository() {
        long nativeId = nativeIds.incrementAndGet();
        return StoredWorkFixtures.place(jdbc, provider, "readers/repository-" + nativeId, nativeId, "PRIVATE");
    }

    private void connect(Workspace workspace, Place repository) {
        long space = Objects.requireNonNull(workspace.getId());
        StoredWorkFixtures.connect(jdbc, space, WorkspaceTestFixtures.sourceId(space), repository);
    }

    private static Timestamp time(String at) {
        return Timestamp.from(Instant.parse(at));
    }

    /** One sync of {@code target} listed exactly {@code readers}. */
    private void listed(Workspace target, Place repository, ProviderUser... readers) {
        listed(target, WorkspaceTestFixtures.sourceId(Objects.requireNonNull(target.getId())), repository, readers);
    }

    private void listed(Workspace target, long connection, Place repository, ProviderUser... readers) {
        long space = Objects.requireNonNull(target.getId());
        long connected = Objects.requireNonNull(fixtureRows.queryForObject(
                "SELECT id FROM " + repository.connectedTable()
                        + " WHERE workspace_id=? AND connection_id=? AND native_id=?",
                Long.class,
                space,
                connection,
                repository.nativeId()));
        syncTargets.recordRepositoryReaders(
                syncTargets.beginReadersProof(space, connected, repository.nativeId(), repository.serverId()),
                new ReaderListing.Listed(
                        Arrays.stream(readers).map(ProviderUser::getNativeId).collect(Collectors.toSet())));
    }

    private WebTestClient.ResponseSpec get(Workspace workspace, String path) {
        return http.get()
                .uri(WORK + path, Objects.requireNonNull(workspace.getWorkspaceSlug()))
                .headers(TestAuthUtils.withCurrentUser())
                .exchange();
    }
}
