package de.tum.cit.aet.hephaestus.workspaces.project;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.practices.practice.PracticeState;
import de.tum.cit.aet.hephaestus.practices.version.DefinitionTestFixtures;
import de.tum.cit.aet.hephaestus.practices.version.PracticeVersionService;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.HeldTransaction;
import de.tum.cit.aet.hephaestus.testconfig.SqlReadMeasurement;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.PersonalSpaceFixtures;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.TeamProjectDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.TeamProjectMemberDTO;
import de.tum.cit.aet.hephaestus.workspaces.project.dto.TeamProjectReviewSetupDTO;
import de.tum.cit.aet.hephaestus.workspaces.review.setup.TeamReviewSetupService;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamReviewSetups;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

class TeamProjectControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String ROUTE = "/workspaces/{slug}/admin/team-projects";

    @Autowired
    private WebTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private PracticeVersionService practiceVersions;

    @Autowired
    private TeamReviewSetupService teamSetups;

    @Autowired
    private TeamReviewSetups standingSetups;

    private TeamProjectRows rows;
    private Workspace course;
    private long admin;

    @BeforeEach
    void setUp() {
        rows = new TeamProjectRows(jdbc);
        course = course("course");
        admin = member(course, "Ada Admin", WorkspaceRole.ADMIN);
    }

    @Test
    void shouldServeAnAdminAnOwnerAndAnInstanceAdminWhoActsInTheWorkspace() {
        long owner = member(course, "Olu Owner", WorkspaceRole.OWNER);
        long operator = id(persistInstanceAdmin("Ines Instance"));
        for (String token : List.of(token(admin), token(owner), "mock-jwt-admin-" + operator)) {
            var team = create(course, token, "Cups", UUID.randomUUID())
                    .expectStatus()
                    .isCreated()
                    .expectBody(TeamProjectDTO.class)
                    .returnResult()
                    .getResponseBody();
            UUID created = Objects.requireNonNull(team).id();

            assertThat(listed(course, token)).extracting(TeamProjectDTO::id).contains(created);
            for (var method : List.of(HttpMethod.PUT, HttpMethod.DELETE)) {
                member(course, token, method, created, owner)
                        .expectStatus()
                        .isNoContent()
                        .expectBody(Void.class);
            }
            remove(course, token, created).expectStatus().isNoContent().expectBody(Void.class);
            assertThat(rows.removed(created)).isTrue();
        }
    }

    @Test
    void shouldRefuseAMemberWithoutTheAdminRoleAndHideTheWorkspaceFromAnOutsider() {
        long member = member(course, "Mo Member", WorkspaceRole.MEMBER);
        long outsider = id(persistAccount("Olga Outsider"));
        UUID team = rows.team(id(course), "Cups", member);

        for (var method : List.of(HttpMethod.PUT, HttpMethod.DELETE)) {
            member(course, token(member), method, team, member)
                    .expectStatus()
                    .isForbidden()
                    .expectBody(Void.class);
            member(course, token(outsider), method, team, member)
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
        }
        list(course, token(member)).expectStatus().isForbidden().expectBody(Void.class);
        create(course, token(member), "Mugs", UUID.randomUUID())
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        remove(course, token(member), team).expectStatus().isForbidden().expectBody(Void.class);

        list(course, token(outsider)).expectStatus().isNotFound().expectBody(Void.class);
        create(course, token(outsider), "Mugs", UUID.randomUUID())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        remove(course, token(outsider), team).expectStatus().isNotFound().expectBody(Void.class);

        assertThat(rows.teams(id(course))).isOne();
        assertThat(rows.removed(team)).isFalse();
    }

    @Test
    void shouldNotExistInAPersonalSpace() {
        long owner = id(persistAccount("Pat Personal"));
        long space = PersonalSpaceFixtures.insert(jdbc, owner);
        rows.teamMentoring(space, true);
        Workspace personal = workspaces.findById(space).orElseThrow();

        list(personal, token(owner)).expectStatus().isNotFound().expectBody(Void.class);
        create(personal, token(owner), "Cups", UUID.randomUUID())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        // Before validation: a body that a team workspace would refuse gets the same answer.
        create(personal, token(owner), "", UUID.randomUUID())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        remove(personal, token(owner), UUID.randomUUID())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        for (var method : List.of(HttpMethod.PUT, HttpMethod.DELETE)) {
            member(personal, token(owner), method, UUID.randomUUID(), owner)
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
        }

        assertThat(rows.teams(space)).isZero();
    }

    @Test
    void shouldGiveNoAccessButStillTakeItAwayWhileTeamMentoringIsOff() {
        var created = createdTeam(course, "Cups", UUID.randomUUID());
        long member = member(course, "Mo Member", WorkspaceRole.MEMBER);
        long joiner = member(course, "Jo Joiner", WorkspaceRole.MEMBER);
        member(course, token(admin), HttpMethod.PUT, created.id(), member)
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        rows.teamMentoring(id(course), false);

        member(course, token(admin), HttpMethod.PUT, created.id(), joiner)
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        create(course, token(admin), "Mugs", UUID.randomUUID())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        assertThat(rows.members(created.id())).containsExactly(member);
        assertThat(rows.teams(id(course))).isOne();

        assertThat(listed(course, token(admin))).extracting(TeamProjectDTO::id).containsExactly(created.id());
        member(course, token(admin), HttpMethod.DELETE, created.id(), member)
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        assertThat(rows.members(created.id())).isEmpty();
        remove(course, token(admin), created.id()).expectStatus().isNoContent().expectBody(Void.class);
        assertThat(rows.removed(created.id())).isTrue();
    }

    @Test
    void shouldFindNoTeamOfAnotherWorkspace() {
        Workspace other = course("other");
        UUID elsewhere = rows.team(id(other), "Cups", member(other, "Nia Neighbour", WorkspaceRole.MEMBER));

        remove(course, token(admin), elsewhere).expectStatus().isNotFound().expectBody(Void.class);
        var before = rows.members(elsewhere);
        for (var method : List.of(HttpMethod.PUT, HttpMethod.DELETE)) {
            member(course, token(admin), method, elsewhere, admin)
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
        }
        assertThat(rows.members(elsewhere)).isEqualTo(before);

        assertThat(rows.removed(elsewhere)).isFalse();
        assertThat(rows.audit(elsewhere)).isEmpty();
        assertThat(listed(course, token(admin))).isEmpty();
    }

    @ParameterizedTest
    @MethodSource("acceptedNames")
    void shouldCreateATeamWithTheTrimmedNameAndRecordItOnce(String sent, String stored) {
        var team = createdTeam(course, sent, UUID.randomUUID());

        assertThat(team.name()).isEqualTo(stored);
        assertThat(team.members()).isEmpty();
        assertThat(rows.audit(team.id()))
                .singleElement()
                .satisfies(row -> assertThat(row)
                        .containsEntry("workspace_id", id(course))
                        .containsEntry("action", "CREATED")
                        .containsEntry("old_value", null)
                        .containsEntry("new_value", "{\"name\":\"" + stored + "\",\"memberCount\":0}"));
    }

    static Stream<Arguments> acceptedNames() {
        String longest = "😀".repeat(100);
        return Stream.of(
                Arguments.of("C", "C"),
                Arguments.of(longest, longest),
                // Spaces around the name go, also the ones that String.strip keeps.
                Arguments.of("   Cup return  \n", "Cup return"),
                // A format character beside visible ones belongs to the name, as in a joined emoji.
                Arguments.of("👩‍🔧 repairs", "👩‍🔧 repairs"));
    }

    @Test
    void shouldAnswerARepeatedCreateWithItsTeamAndWriteNothing() {
        UUID key = UUID.randomUUID();
        var first = createdTeam(course, "Cups", key);

        var again = createdTeam(course, " Cups ", key);

        AuditedRequestCheck.acceptUnchanged(TeamProjectController.class, "create");
        assertThat(again).isEqualTo(first);
        assertThat(rows.teams(id(course))).isOne();
        assertThat(rows.audit(first.id())).hasSize(1);
    }

    @Test
    void shouldRefuseARequestKeyThatNamedAnotherNameOrARemovedTeam() {
        UUID key = UUID.randomUUID();
        var team = createdTeam(course, "Cups", key);

        create(course, token(admin), "Mugs", key).expectStatus().isEqualTo(409).expectBody(Void.class);
        remove(course, token(admin), team.id()).expectStatus().isNoContent().expectBody(Void.class);
        create(course, token(admin), "Cups", key).expectStatus().isEqualTo(409).expectBody(Void.class);

        assertThat(rows.teams(id(course))).isOne();
        assertThat(rows.removed(team.id())).isTrue();
        assertThat(rows.audit(team.id())).extracting(row -> row.get("action")).containsExactly("CREATED", "DELETED");
    }

    @Test
    void shouldMakeASeparateTeamForTheSameKeyInAnotherWorkspace() {
        Workspace other = course("other");
        long otherAdmin = member(other, "Oz Admin", WorkspaceRole.ADMIN);
        UUID key = UUID.randomUUID();
        var here = createdTeam(course, "Cups", key);

        var there = create(other, token(otherAdmin), "Mugs", key)
                .expectStatus()
                .isCreated()
                .expectBody(TeamProjectDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(Objects.requireNonNull(there).id()).isNotEqualTo(here.id());
        assertThat(listed(course, token(admin)))
                .extracting(TeamProjectDTO::name)
                .containsExactly("Cups");
        assertThat(listed(other, token(otherAdmin)))
                .extracting(TeamProjectDTO::name)
                .containsExactly("Mugs");
    }

    @ParameterizedTest
    @MethodSource("refusedBodies")
    void shouldRefuseABodyWithoutAUsableNameOrKey(Map<String, @Nullable Object> body) {
        send(course, token(admin), HttpMethod.POST, body)
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);

        assertThat(rows.teams(id(course))).isZero();
    }

    static Stream<Map<String, @Nullable Object>> refusedBodies() {
        String key = UUID.randomUUID().toString();
        var names = Stream.of(
                        "",
                        "   ",
                        "   ",
                        "​⁠﻿",
                        "c".repeat(101),
                        "😀".repeat(101),
                        "Cup\u0000s",
                        "Cup\nreturn",
                        "Cup\u007Fs",
                        "Cup return")
                .map(name -> Map.<String, @Nullable Object>of("name", name, "requestKey", key));
        Map<String, @Nullable Object> noName = Map.of("requestKey", key);
        Map<String, @Nullable Object> noKey = Map.of("name", "Cups");
        Map<String, @Nullable Object> nullName = new HashMap<>(noName);
        nullName.put("name", null);
        return Stream.concat(names, Stream.of(noName, noKey, nullName));
    }

    @Test
    void shouldListTheStandingTeamsOfTheWorkspaceByNameWithTheirMembers() {
        User cups = persistUser("cup-maker");
        long maker = accountId(cups);
        ensureMembership(course, cups, WorkspaceRole.MEMBER);
        connectActivitySource(course, ensureGitHubProvider());
        long blocked = member(course, "Bo Blocked", WorkspaceRole.MEMBER);
        UUID mugs = rows.team(id(course), "Mugs");
        UUID bottles = rows.team(id(course), "Bottles", maker, blocked);
        UUID removed = rows.team(id(course), "Plates", maker);
        jdbc.update("UPDATE project_team SET removed_at = now() WHERE id = ?", removed);
        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", blocked);
        Workspace other = course("other");
        rows.team(id(other), "Cups", member(other, "Nia Neighbour", WorkspaceRole.MEMBER));

        var teams = listed(course, token(admin));

        assertThat(teams).extracting(TeamProjectDTO::id).containsExactly(bottles, mugs);
        assertThat(teams.getFirst().members())
                .extracting(TeamProjectMemberDTO::accountId)
                .as("a member who was blocked later stays listed")
                .containsExactly(blocked, maker);
        assertThat(teams.getFirst().members().getFirst())
                .isEqualTo(new TeamProjectMemberDTO(blocked, "Bo Blocked", null, null));
        assertThat(teams.getFirst().members().getLast().login()).isEqualTo("cup-maker");
        assertThat(teams.getFirst().members().getLast().avatarUrl()).isEqualTo("https://example.com/cup-maker.png");
        assertThat(teams.getLast().members()).isEmpty();

        var second = page(course, token(admin), 1, 1);
        assertThat(second.content()).extracting(TeamProjectDTO::id).containsExactly(mugs);
        assertThat(second.totalElements()).isEqualTo(2);
        assertThat(second.totalPages()).isEqualTo(2);
        client.get()
                .uri(ROUTE + "?size=101", course.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(token(admin)))
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
    }

    @Test
    void shouldRemoveATeamWithWhatItSubmittedAndRecordTheRemoval() {
        long member = member(course, "Mo Member", WorkspaceRole.MEMBER);
        UUID team = rows.team(id(course), "Cups", member);
        UUID standing = rows.team(id(course), "Mugs", member);
        long board = rows.item(id(course), team);
        long kept = rows.item(id(course), standing);
        rows.version(id(course), board, 1, member, "30 days");
        rows.version(id(course), board, 2, member, "30 days");
        rows.version(id(course), kept, 1, member, "30 days");

        remove(course, token(admin), team).expectStatus().isNoContent().expectBody(Void.class);

        assertThat(listed(course, token(admin))).extracting(TeamProjectDTO::id).containsExactly(standing);
        assertThat(rows.removed(team)).isTrue();
        assertThat(jdbc.queryForObject(
                        "SELECT removed_at IS NOT NULL FROM team_item WHERE id = ?", Boolean.class, board))
                .isTrue();
        assertThat(rows.versionStates(id(course), board)).containsExactly("WITHDRAWN", "WITHDRAWN");
        assertThat(rows.versionStates(id(course), kept)).containsExactly("AVAILABLE");
        assertThat(rows.audit(team))
                .singleElement()
                .satisfies(row -> assertThat(row)
                        .containsEntry("action", "DELETED")
                        .containsEntry("old_value", "{\"name\":\"Cups\",\"memberCount\":1}")
                        .containsEntry("new_value", null));
        assertThat(rows.removalFacts(id(course), team)).isOne();
    }

    @Test
    void shouldListEachTeamsStandingReviewSetupAndNoneForATeamWithout() {
        long first = practice(course, "board-b");
        long second = practice(course, "board-a");
        var offered = createdTeam(course, "Cups", UUID.randomUUID());
        var bare = createdTeam(course, "Mugs", UUID.randomUUID());
        var setup = teamSetups.offer(id(course), offered.id(), List.of(first, second), UUID.randomUUID());

        var listed = listed(course, token(admin));

        assertThat(listed)
                .filteredOn(team -> team.id().equals(offered.id()))
                .singleElement()
                .satisfies(team -> {
                    var listedSetup = Objects.requireNonNull(team.reviewSetup());
                    assertThat(listedSetup.setupId()).isEqualTo(setup.id());
                    assertThat(listedSetup.practiceSlugs()).containsExactly("board-a", "board-b");
                });
        assertThat(listed)
                .filteredOn(team -> team.id().equals(bare.id()))
                .singleElement()
                .satisfies(team -> assertThat(team.reviewSetup()).isNull());
    }

    @Test
    void shouldReadTheSetupsOfFiftyTeamsWithTheStatementsOfOne(@Autowired SqlReadMeasurement reads) {
        long first = practice(course, "board-b");
        long second = practice(course, "board-a");
        var teams =
                Stream.generate(() -> rows.team(id(course), "Cups")).limit(50).toList();
        // Each team has a practice of its own, so a statement for each practice shows too.
        for (int index = 0; index < teams.size(); index++)
            teamSetups.offer(
                    id(course),
                    teams.get(index),
                    List.of(first, second, practice(course, "board-c-" + index)),
                    UUID.randomUUID());

        var one = reads.measure(() -> standingSetups.standingOf(id(course), teams.subList(0, 1)));
        var fifty = reads.measure(() -> standingSetups.standingOf(id(course), teams));

        assertThat(one.value()).hasSize(1);
        assertThat(fifty.value())
                .hasSize(50)
                .allSatisfy((team, setup) -> assertThat(setup.practiceSlugs())
                        .containsExactly("board-a", "board-b", "board-c-" + teams.indexOf(team)));
        assertThat(fifty.cost().statements())
                .as("one=%s, fifty=%s", one.cost(), fifty.cost())
                .isEqualTo(one.cost().statements());
    }

    @Test
    void shouldListNoReviewSetupAfterAWithdrawalAndTheNewOneAfterAnotherOffer() {
        long practice = practice(course, "board-a");
        long another = practice(course, "board-b");
        var team = createdTeam(course, "Cups", UUID.randomUUID());
        teamSetups.offer(id(course), team.id(), List.of(practice), UUID.randomUUID());
        teamSetups.withdraw(id(course), team.id());

        assertThat(setupOf(team.id())).isNull();

        var replacement = teamSetups.offer(id(course), team.id(), List.of(another), UUID.randomUUID());

        var listed = Objects.requireNonNull(setupOf(team.id()));
        assertThat(listed.setupId()).isEqualTo(replacement.id());
        assertThat(listed.practiceSlugs()).containsExactly("board-b");
    }

    @Test
    void shouldRefuseTheReviewSetupToAMemberAndToAnAnonymousRequest() {
        long member = member(course, "Mo Member", WorkspaceRole.MEMBER);
        var team = createdTeam(course, "Cups", UUID.randomUUID());
        teamSetups.offer(id(course), team.id(), List.of(practice(course, "board-a")), UUID.randomUUID());

        list(course, token(member)).expectStatus().isForbidden().expectBody(Void.class);
        client.get()
                .uri(ROUTE, course.getWorkspaceSlug())
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
    }

    @Test
    void shouldShowAnAdminNoTeamOrReviewSetupOfAnotherWorkspace() {
        Workspace other = course("other");
        long neighbour = member(other, "Nia Neighbour", WorkspaceRole.ADMIN);
        UUID elsewhere = rows.team(id(other), "Cups", neighbour);
        var foreign = teamSetups.offer(id(other), elsewhere, List.of(practice(other, "board-x")), UUID.randomUUID());
        var own = createdTeam(course, "Mugs", UUID.randomUUID());
        var setup = teamSetups.offer(id(course), own.id(), List.of(practice(course, "board-a")), UUID.randomUUID());

        var listed = listed(course, token(admin));

        assertThat(listed).extracting(TeamProjectDTO::id).doesNotContain(elsewhere);
        assertThat(listed)
                .extracting(TeamProjectDTO::reviewSetup)
                .filteredOn(Objects::nonNull)
                .extracting(TeamProjectReviewSetupDTO::setupId)
                .contains(setup.id())
                .doesNotContain(foreign.id());
        // The read that the list uses ignores a team of another workspace, whichever workspace asks.
        assertThat(standingSetups.standingOf(id(course), List.of(elsewhere))).isEmpty();
        assertThat(standingSetups.standingOf(id(other), List.of(own.id()))).isEmpty();
        assertThat(listed(other, token(neighbour)))
                .filteredOn(team -> team.id().equals(elsewhere))
                .singleElement()
                .satisfies(team -> assertThat(
                                Objects.requireNonNull(team.reviewSetup()).setupId())
                        .isEqualTo(foreign.id()));
    }

    @Test
    void shouldAnswerARepeatedRemovalWithoutASecondRecordAndAnUnknownTeamWithNotFound() {
        var team = createdTeam(course, "Cups", UUID.randomUUID());
        remove(course, token(admin), team.id()).expectStatus().isNoContent().expectBody(Void.class);

        remove(course, token(admin), team.id()).expectStatus().isNoContent().expectBody(Void.class);
        AuditedRequestCheck.acceptUnchanged(TeamProjectController.class, "remove");
        remove(course, token(admin), UUID.randomUUID())
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);

        assertThat(rows.audit(team.id())).extracting(row -> row.get("action")).containsExactly("CREATED", "DELETED");
        assertThat(rows.removalFacts(id(course), team.id())).isOne();
    }

    @Test
    void shouldAnswerALockThatStaysHeldWithTheCodedConflictAndChangeNothing() throws Exception {
        var team = createdTeam(course, "Cups", UUID.randomUUID());
        var holder = HeldTransaction.holdIn(
                transactions,
                jdbc,
                () -> jdbc.queryForList("SELECT id FROM project_team WHERE id = ? FOR UPDATE", team.id()));

        var refused = CompletableFuture.runAsync(() -> remove(course, token(admin), team.id())
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.type")
                .value((String type) -> assertThat(type).endsWith("#concurrent-modification")));
        // The holder keeps the row until the removal gave up at the database's lock bound.
        holder.commitAfter(
                refused, () -> refused.orTimeout(25, TimeUnit.SECONDS).join());

        assertThat(rows.removed(team.id())).isFalse();
        assertThat(rows.removalFacts(id(course), team.id())).isZero();
    }

    private WebTestClient.ResponseSpec member(
            Workspace workspace, String token, HttpMethod method, UUID team, long account) {
        return client.method(method)
                .uri(ROUTE + "/{team}/members/{account}", workspace.getWorkspaceSlug(), team, account)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange();
    }

    private Workspace course(String name) {
        Workspace workspace = WorkspaceTestFixtures.activeWorkspace(
                name + "-" + UUID.randomUUID().toString().substring(0, 8));
        workspace.setPublicActivityEnabled(false);
        Workspace saved = workspaces.save(workspace);
        new TeamProjectRows(jdbc).teamMentoring(Objects.requireNonNull(saved.getId()), true);
        return saved;
    }

    private long member(Workspace workspace, String name, WorkspaceRole role) {
        long account = id(persistAccount(name));
        workspaceMembershipService.createMembership(workspace, account, role);
        return account;
    }

    private static long id(Workspace workspace) {
        return Objects.requireNonNull(workspace.getId());
    }

    private static long id(Account account) {
        return Objects.requireNonNull(account.getId());
    }

    private static String token(long account) {
        return "mock-jwt-member-" + account;
    }

    private TeamProjectDTO createdTeam(Workspace workspace, String name, UUID key) {
        return Objects.requireNonNull(create(workspace, token(admin), name, key)
                .expectStatus()
                .isCreated()
                .expectBody(TeamProjectDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private WebTestClient.ResponseSpec create(Workspace workspace, String token, String name, UUID key) {
        return send(workspace, token, HttpMethod.POST, Map.of("name", name, "requestKey", key));
    }

    private WebTestClient.ResponseSpec send(Workspace workspace, String token, HttpMethod method, Object body) {
        return client.method(method)
                .uri(ROUTE, workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(token))
                .bodyValue(body)
                .exchange();
    }

    private WebTestClient.ResponseSpec list(Workspace workspace, String token) {
        return client.get()
                .uri(ROUTE, workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(token))
                .exchange();
    }

    private List<TeamProjectDTO> listed(Workspace workspace, String token) {
        return page(workspace, token, 0, 100).content();
    }

    private OffsetPageDTO<TeamProjectDTO> page(Workspace workspace, String token, int page, int size) {
        return Objects.requireNonNull(client.get()
                .uri(ROUTE + "?page={page}&size={size}", workspace.getWorkspaceSlug(), page, size)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<OffsetPageDTO<TeamProjectDTO>>() {})
                .returnResult()
                .getResponseBody());
    }

    private @Nullable TeamProjectReviewSetupDTO setupOf(UUID team) {
        return listed(course, token(admin)).stream()
                .filter(row -> row.id().equals(team))
                .findFirst()
                .orElseThrow()
                .reviewSetup();
    }

    private long practice(Workspace workspace, String slug) {
        return Objects.requireNonNull(transactions.execute(status -> practiceVersions
                .create(new PracticeVersionService.NewPractice(
                        id(workspace),
                        slug,
                        new ItemKind("team.board"),
                        DefinitionTestFixtures.teamBoard(),
                        null,
                        0,
                        admin,
                        PracticeState.ACTIVE,
                        null))
                .getId()));
    }

    private WebTestClient.ResponseSpec remove(Workspace workspace, String token, UUID team) {
        return client.delete()
                .uri(ROUTE + "/{team}", workspace.getWorkspaceSlug(), team)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange();
    }
}
