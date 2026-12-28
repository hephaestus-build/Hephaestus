package de.tum.cit.aet.hephaestus.workspaces;

import static org.assertj.core.api.Assertions.assertThat;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AiChoice;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.Identity;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.IdentityRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProvider;
import de.tum.cit.aet.hephaestus.accounts.identity.IdentityProviderRepository;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IdentityProviderType;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.platform.web.OffsetPageDTO;
import de.tum.cit.aet.hephaestus.reviews.review.ProductReferenceQuery;
import de.tum.cit.aet.hephaestus.testconfig.ProviderSyncs;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.TestUserFactory;
import de.tum.cit.aet.hephaestus.testconfig.WithAdminUser;
import de.tum.cit.aet.hephaestus.testconfig.WithMentorUser;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.Organization;
import de.tum.cit.aet.hephaestus.work.scm.domain.organization.OrganizationRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.Team;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.TeamRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembership;
import de.tum.cit.aet.hephaestus.work.scm.domain.team.membership.TeamMembershipRepository;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.dto.AssignRoleRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.SetMemberHiddenRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.dto.WorkspaceMembershipDTO;
import de.tum.cit.aet.hephaestus.workspaces.spi.MembershipRoster;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceMemberships;
import jakarta.persistence.EntityManagerFactory;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import org.hibernate.SessionFactory;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ProblemDetail;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.transaction.support.TransactionTemplate;

class MembershipControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {

    @Autowired
    private WorkspaceMemberships members;

    @Autowired
    private MembershipRoster roster;

    @Autowired
    private ProductReferenceQuery references;

    @Autowired
    private ProviderSyncLocks providerSyncLocks;

    @Autowired
    private ProviderMembers providerMembers;

    @Autowired
    private TransactionTemplate transactionTemplate;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private EntityManagerFactory entityManagerFactory;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private IdentityRepository identities;

    @Autowired
    private IdentityProviderRepository providers;

    @Autowired
    private OrganizationRepository organizations;

    @Autowired
    private TeamRepository teams;

    @Autowired
    private TeamMembershipRepository teamMemberships;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaceRepository;

    @Test
    void shouldListPeopleWithoutWorkAndKeepAnotherWorkspacesPeopleOut() {
        User owner = persistUser("directory-owner");
        User reader = persistUser("directory-reader");
        User within = persistUser("directory-within");
        User unclaimed = persistUser("directory-unclaimed");
        User hidden = persistUser("directory-hidden");
        User former = persistUser("directory-former");
        User outside = persistUser("directory-outside");
        Workspace workspace = createWorkspace("people-test", "People test", "people-test", AccountType.ORG, owner);
        ensureMembership(workspace, reader, WorkspaceRole.MEMBER);
        ensureMembership(workspace, within, WorkspaceRole.MEMBER);
        ensureMembership(workspace, unclaimed, WorkspaceRole.MEMBER);
        var concealed = ensureMembership(workspace, hidden, WorkspaceRole.MEMBER);
        concealed.setHidden(true);
        workspaceMembershipRepository.saveAndFlush(concealed);
        var left = ensureMembership(workspace, former, WorkspaceRole.MEMBER);
        left.setLeftAt(left.getJoinedAt());
        workspaceMembershipRepository.saveAndFlush(left);
        createWorkspace("people-other", "People other", "people-other", AccountType.ORG, outside);
        for (User user : List.of(owner, reader, within, hidden, former, outside)) {
            var account = accounts.findById(accountId(user)).orElseThrow();
            account.claim();
            accounts.saveAndFlush(account);
        }
        String token = "mock-jwt-member-" + accountId(reader);

        webTestClient
                .get()
                .uri("/workspaces/{slug}/people", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[?(@.id=='" + accountId(within) + "')]")
                .isNotEmpty()
                .jsonPath("$.content[?(@.id=='" + accountId(unclaimed) + "')]")
                .isEmpty()
                .jsonPath("$.content[?(@.id=='" + accountId(outside) + "')]")
                .isEmpty()
                .jsonPath("$.content[?(@.id=='" + accountId(hidden) + "')]")
                .isEmpty()
                .jsonPath("$.content[?(@.id=='" + accountId(former) + "')]")
                .isEmpty()
                .jsonPath("$.content[0].role")
                .doesNotExist();

        webTestClient
                .get()
                .uri("/workspaces/{slug}/people/{id}", workspace.getWorkspaceSlug(), accountId(within))
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.id")
                .isEqualTo(Long.toString(accountId(within)))
                .jsonPath("$.feedback")
                .doesNotExist();
        for (User unavailable : List.of(outside, hidden, former, unclaimed)) {
            webTestClient
                    .get()
                    .uri("/workspaces/{slug}/people/{id}", workspace.getWorkspaceSlug(), accountId(unavailable))
                    .headers(headers -> headers.setBearerAuth(token))
                    .exchange()
                    .expectStatus()
                    .isNotFound()
                    .expectBody(Void.class);
        }
        webTestClient
                .get()
                .uri("/workspaces/{slug}/people?q=directory-unclaimed", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + accountId(owner)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[0].id")
                .isEqualTo(Long.toString(accountId(unclaimed)));
        webTestClient
                .get()
                .uri("/workspaces/{slug}/people/{id}", workspace.getWorkspaceSlug(), accountId(former))
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + accountId(owner)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.formerMember")
                .isEqualTo(true);
    }

    @Test
    void shouldLimitNamedAiChoicesAndTheirCountsToTheCurrentWorkspacesAdmins() {
        var owner = persistUser("choices-owner");
        var elsewhere = persistUser("choices-elsewhere");
        var member = persistUser("choices-member");
        var workspace = createWorkspace("choice-team", "Team", "team", AccountType.ORG, owner);
        var other = createWorkspace("choice-other", "Other", "other", AccountType.ORG, elsewhere);
        ensureMembership(workspace, member, WorkspaceRole.MEMBER);
        ensureMembership(workspace, persistUser("choices-unclaimed"), WorkspaceRole.MEMBER);
        for (var user : List.of(owner, elsewhere, member)) {
            var account = accounts.findById(accountId(user)).orElseThrow();
            account.claim();
            accounts.saveAndFlush(account);
        }
        var account = accounts.findById(accountId(member)).orElseThrow();
        var chosenAt = Instant.parse("2026-01-03T11:00:00Z");
        String base = "/workspaces/" + workspace.getWorkspaceSlug() + "/members";
        String admin = "mock-jwt-member-" + accountId(owner);
        for (AiChoice choice : AiChoice.values()) {
            account.setAiChoice(choice);
            account.setAiChoiceAt(chosenAt);
            account = accounts.saveAndFlush(account);
            webTestClient
                    .get()
                    .uri(base + "?filter=" + choice.name())
                    .headers(h -> h.setBearerAuth(admin))
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.totalElements")
                    .isEqualTo(1)
                    .jsonPath("$.content[0].account.id")
                    .isEqualTo(Long.toString(accountId(member)))
                    .jsonPath("$.content[0].aiChoice.choice")
                    .isEqualTo(choice.name())
                    .jsonPath("$.content[0].aiChoice.chosenAt")
                    .isEqualTo(chosenAt.toString());
        }
        webTestClient
                .get()
                .uri(base + "/ai-choices")
                .headers(h -> h.setBearerAuth(admin))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.cloud")
                .isEqualTo(1)
                .jsonPath("$.unanswered")
                .isEqualTo(1)
                .jsonPath("$.noAi")
                .isEqualTo(0)
                .jsonPath("$.inHouseOnly")
                .isEqualTo(0);
        webTestClient
                .get()
                .uri(base + "?filter=UNANSWERED")
                .headers(h -> h.setBearerAuth(admin))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(1)
                .jsonPath("$.content[0].account.id")
                .isEqualTo(Long.toString(accountId(owner)));
        for (String path : List.of(base + "?filter=CLOUD", base + "/ai-choices")) {
            webTestClient
                    .get()
                    .uri(path)
                    .headers(h -> h.setBearerAuth("mock-jwt-member-" + accountId(member)))
                    .exchange()
                    .expectStatus()
                    .isForbidden()
                    .expectBody(Void.class);
        }
        webTestClient
                .get()
                .uri("/workspaces/{slug}/members?accountId={id}", other.getWorkspaceSlug(), accountId(member))
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + accountId(elsewhere)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(0);
        webTestClient
                .get()
                .uri("/workspaces/{slug}/people/{id}", workspace.getWorkspaceSlug(), accountId(member))
                .headers(h -> h.setBearerAuth("mock-jwt-member-" + accountId(member)))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.aiChoice")
                .doesNotExist();
    }

    @Test
    @WithAdminUser
    void shouldShowAnAdminWhoHasNotAnsweredThePublicActivityQuestionOnlyWhereTheWorkspacePublishes() {
        User owner = persistUser("public-answer-owner");
        Workspace workspace =
                createWorkspace("public-answers", "Public answers", "public-answers", AccountType.ORG, owner);
        ensureAdminMembership(workspace);
        User answered = persistUser("public-answer-answered");
        User unanswered = persistUser("public-answer-unanswered");
        User former = persistUser("public-answer-former");
        User reader = persistUser("mentor");
        for (User member : List.of(answered, unanswered, former, reader)) {
            ensureMembership(workspace, member, WorkspaceRole.MEMBER);
        }
        var seen = ensureMembership(workspace, answered, WorkspaceRole.MEMBER);
        seen.setPublicActivitySeen(true);
        workspaceMembershipRepository.saveAndFlush(seen);
        var left = ensureMembership(workspace, former, WorkspaceRole.MEMBER);
        left.setLeftAt(left.getJoinedAt());
        workspaceMembershipRepository.saveAndFlush(left);

        var unpublished = publicActivityAnswered(workspace, TestAuthUtils.withCurrentUser());
        assertThat(unpublished.get(Long.toString(accountId(answered)))).isNull();
        assertThat(unpublished.get(Long.toString(accountId(unanswered)))).isNull();

        jdbc.update("INSERT INTO public_activity_policy (id, allowed, version) VALUES (1,true,0)"
                + " ON CONFLICT (id) DO UPDATE SET allowed=true");
        workspace.setPublicActivityEnabled(true);
        workspaceRepository.saveAndFlush(workspace);

        var asAdmin = publicActivityAnswered(workspace, TestAuthUtils.withCurrentUser());
        assertThat(asAdmin.get(Long.toString(accountId(answered)))).isTrue();
        assertThat(asAdmin.get(Long.toString(accountId(unanswered)))).isFalse();
        assertThat(asAdmin.get(Long.toString(accountId(former)))).isNull();

        Consumer<HttpHeaders> asMember = headers -> headers.setBearerAuth("mock-jwt-token-for-mentor-user");
        webTestClient
                .get()
                .uri("/workspaces/{slug}/members", workspace.getWorkspaceSlug())
                .headers(asMember)
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        webTestClient
                .get()
                .uri("/workspaces/{slug}/members/me", workspace.getWorkspaceSlug())
                .headers(asMember)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(WorkspaceMembershipDTO.class)
                .value(membership -> {
                    assertThat(membership.account().id()).isEqualTo(Long.toString(accountId(reader)));
                    assertThat(membership.publicActivityAnswered()).isNull();
                });
    }

    @Test
    @WithAdminUser
    void shouldShowEveryEligibleMemberInReviewScopeWhileThePeopleScopeIsAllEligibleMembers() {
        User owner = persistUser("scope-owner");
        Workspace workspace = createWorkspace("scope-all", "Scope all", "scope-all", AccountType.ORG, owner);
        ensureAdminMembership(workspace);
        User unselected = persistUser("scope-unselected");
        User hidden = persistUser("scope-hidden");
        ensureMembership(workspace, unselected, WorkspaceRole.MEMBER);
        var hiddenMember = ensureMembership(workspace, hidden, WorkspaceRole.MEMBER);
        hiddenMember.setHidden(true);
        workspaceMembershipRepository.saveAndFlush(hiddenMember);

        var page = Objects.requireNonNull(webTestClient
                .get()
                .uri("/workspaces/{slug}/members?size=50", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<OffsetPageDTO<WorkspaceMembershipDTO>>() {})
                .returnResult()
                .getResponseBody());
        Map<String, Boolean> inScope = new HashMap<>();
        for (var member : page.content()) inScope.put(member.account().id(), member.inReviewScope());

        // No member carries a selection flag, and the default people scope admits every eligible member.
        assertThat(workspaceMembershipRepository.findSelectedAccountIds(workspace.getId()))
                .isEmpty();
        assertThat(inScope.get(Long.toString(accountId(unselected)))).isTrue();
        // A hidden member is not eligible, so no people scope admits them.
        assertThat(inScope.get(Long.toString(accountId(hidden)))).isFalse();
    }

    /** A person's own settings are private, so two members who differ only in them read the same to every reader. */
    @Test
    @WithAdminUser
    void shouldDescribeMembersWhoDifferOnlyInTheirOwnSettingsTheSame() {
        User owner = persistUser("own-settings-owner");
        Workspace workspace = createWorkspace("own-settings", "Own settings", "own-settings", AccountType.ORG, owner);
        ensureAdminMembership(workspace);
        User usual = persistUser("own-settings-usual");
        User changed = persistUser("own-settings-changed");
        for (User member : List.of(usual, changed)) ensureMembership(workspace, member, WorkspaceRole.MEMBER);
        jdbc.update(
                "UPDATE account SET ai_choice='NO_AI',ai_choice_at=now(),feedback_delivery_enabled=false WHERE id=?",
                accountId(changed));

        var listed = listedMembers(workspace, TestAuthUtils.withCurrentUser());
        assertSameButForTheAccount(listed.get(accountId(usual)), listed.get(accountId(changed)));
        assertSameButForTheAccount(shown(workspace, usual), shown(workspace, changed));
    }

    private Map<Long, WorkspaceMembershipDTO> listedMembers(Workspace workspace, Consumer<HttpHeaders> caller) {
        var page = Objects.requireNonNull(webTestClient
                .get()
                .uri("/workspaces/{slug}/members?size=50", workspace.getWorkspaceSlug())
                .headers(caller)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<OffsetPageDTO<WorkspaceMembershipDTO>>() {})
                .returnResult()
                .getResponseBody());
        Map<Long, WorkspaceMembershipDTO> members = new HashMap<>();
        for (var member : page.content())
            members.put(Long.parseLong(member.account().id()), member);
        return members;
    }

    private WorkspaceMembershipDTO shown(Workspace workspace, User member) {
        return Objects.requireNonNull(webTestClient
                .patch()
                .uri("/workspaces/{slug}/members/{id}/hidden", workspace.getWorkspaceSlug(), accountId(member))
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new SetMemberHiddenRequestDTO(false))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(WorkspaceMembershipDTO.class)
                .returnResult()
                .getResponseBody());
    }

    private static void assertSameButForTheAccount(
            @Nullable WorkspaceMembershipDTO usual, @Nullable WorkspaceMembershipDTO changed) {
        assertThat(usual).isNotNull();
        assertThat(usual.eligibleForPracticeReview()).isTrue();
        assertThat(usual.inReviewScope()).isTrue();
        assertThat(changed)
                .usingRecursiveComparison()
                .ignoringFields("account", "joinedAt")
                .isEqualTo(usual);
    }

    /** Whether each listed member answered, by account id; a missing fact maps to null. */
    private Map<String, @Nullable Boolean> publicActivityAnswered(Workspace workspace, Consumer<HttpHeaders> caller) {
        var page = Objects.requireNonNull(webTestClient
                .get()
                .uri("/workspaces/{slug}/members?size=50", workspace.getWorkspaceSlug())
                .headers(caller)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<OffsetPageDTO<WorkspaceMembershipDTO>>() {})
                .returnResult()
                .getResponseBody());
        Map<String, @Nullable Boolean> answers = new HashMap<>();
        for (var member : page.content()) answers.put(member.account().id(), member.publicActivityAnswered());
        return answers;
    }

    @Test
    @WithAdminUser
    void shouldFilterAndSortMemberPagesWithinTheConnectedTeamNamespace() {
        var owner = persistUser("member-search-owner");
        var workspace = createWorkspace("member-search", "Members", "member-search-org", AccountType.ORG, owner);
        ensureAdminMembership(workspace);
        connectActivitySource(
                workspace, providers.findById(owner.getProviderId()).orElseThrow());
        var organization = linkOrganization(workspace, owner, "member-search-org-now");
        var alpha = persistUser("zulu-login");
        alpha.setName("Searchable Alpha");
        userRepository.saveAndFlush(alpha);
        var beta = persistUser("alpha-login");
        beta.setName("Searchable Beta");
        userRepository.saveAndFlush(beta);
        ensureMembership(workspace, alpha, WorkspaceRole.MEMBER);
        ensureMembership(workspace, beta, WorkspaceRole.MEMBER);
        var team = memberTeam("own", organization, 900_001);
        var foreignTeam = memberTeam(
                "foreign", organization(workspace.getAccountLogin(), owner.getProviderId(), 910_002), 900_002);
        for (var actor : List.of(alpha, beta)) {
            teamMemberships.saveAndFlush(new TeamMembership(team, actor, TeamMembership.Role.MEMBER));
            teamMemberships.saveAndFlush(new TeamMembership(foreignTeam, actor, TeamMembership.Role.MEMBER));
        }
        for (int page = 0; page < 2; page++) {
            webTestClient
                    .get()
                    .uri(
                            "/workspaces/{slug}/members?q=SEARCHABLE&team={team}&size=1&page={page}&sort=username,asc",
                            workspace.getWorkspaceSlug(),
                            team.getId(),
                            page)
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.totalElements")
                    .isEqualTo(2)
                    .jsonPath("$.content.length()")
                    .isEqualTo(1)
                    .jsonPath("$.content[0].account.id")
                    .isEqualTo(Long.toString(accountId(page == 0 ? beta : alpha)));
        }
        webTestClient
                .get()
                .uri("/workspaces/{slug}/members?q=SEARCHABLE&size=1&sort=name,desc", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(2)
                .jsonPath("$.content[0].account.id")
                .isEqualTo(Long.toString(accountId(beta)));
        var noLocalTeam = persistUser("member-with-only-a-foreign-team");
        ensureMembership(workspace, noLocalTeam, WorkspaceRole.MEMBER);
        teamMemberships.saveAndFlush(new TeamMembership(foreignTeam, noLocalTeam, TeamMembership.Role.MEMBER));
        webTestClient
                .get()
                .uri("/workspaces/{slug}/members?withoutTeam=true", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[?(@.account.id=='" + accountId(noLocalTeam) + "')]")
                .isNotEmpty()
                .jsonPath("$.content[?(@.account.id=='" + accountId(alpha) + "')]")
                .isEmpty();
        webTestClient
                .get()
                .uri("/workspaces/{slug}/members?team={team}", workspace.getWorkspaceSlug(), foreignTeam.getId())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(0);
    }

    @Test
    @WithAdminUser
    void shouldSortMemberPagesByTheDisplayedNameIncludingProviderLoginFallback() {
        var owner = persistUser("display-order-owner");
        var workspace = createWorkspace("display-order", "Members", "display-order", AccountType.ORG, owner);
        ensureAdminMembership(workspace);
        connectActivitySource(
                workspace, providers.findById(owner.getProviderId()).orElseThrow());
        var fallback = persistUser("alpha-fallback");
        fallback.setName(null);
        userRepository.saveAndFlush(fallback);
        var first = persistUser("display-order-aaron");
        var last = persistUser("display-order-bravo");
        for (var actor : List.of(fallback, first, last)) ensureMembership(workspace, actor, WorkspaceRole.MEMBER);
        for (var entry : Map.of(fallback, " ", first, "Aaron", last, "Bravo").entrySet()) {
            var account = accounts.findById(accountId(entry.getKey())).orElseThrow();
            account.setDisplayName(entry.getValue());
            accounts.saveAndFlush(account);
        }
        var organization = organization(workspace.getAccountLogin(), owner.getProviderId(), 910_003);
        workspace.setOrganizationId(organization.getId());
        workspaceRepository.saveAndFlush(workspace);
        var team = memberTeam("display-order", organization, 900_003);
        for (var actor : List.of(fallback, first, last))
            teamMemberships.saveAndFlush(new TeamMembership(team, actor, TeamMembership.Role.MEMBER));
        webTestClient
                .get()
                .uri(
                        "/workspaces/{slug}/members?team={team}&size=1&page=1&sort=name,asc",
                        workspace.getWorkspaceSlug(),
                        team.getId())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.totalElements")
                .isEqualTo(3)
                .jsonPath("$.content[0].account.id")
                .isEqualTo(Long.toString(accountId(fallback)))
                .jsonPath("$.content[0].account.status")
                .isEqualTo("UNCLAIMED")
                .jsonPath("$.content[0].account.identities[0].login")
                .isEqualTo("alpha-fallback");
    }

    @Test
    @WithAdminUser
    void shouldCountAndOrderEveryMemberPageByTheVisibleFields() {
        var owner = persistUser("ordered-members-owner");
        var workspace = createWorkspace("ordered-members", "Members", "ordered-org", AccountType.ORG, owner);
        connectActivitySource(
                workspace, providers.findById(owner.getProviderId()).orElseThrow());
        var organization = linkOrganization(workspace, owner, "ordered-source");
        var team = memberTeam("ordered", organization, 900_004);
        var first = persistUser("bravo-login");
        var second = persistUser("alpha-login");
        var deleting = persistUser("charlie-login");
        var deleted = persistUser("delta-login");
        var people = List.of(first, second, deleting, deleted);
        var accountIds = new ArrayList<Long>();
        var joined = Instant.parse("2025-03-01T00:00:00Z");
        for (int i = 0; i < people.size(); i++) {
            var actor = people.get(i);
            var membership = ensureMembership(workspace, actor, WorkspaceRole.MEMBER);
            membership.setJoinedAt(joined.plusSeconds(i));
            workspaceMembershipRepository.saveAndFlush(membership);
            teamMemberships.saveAndFlush(new TeamMembership(team, actor, TeamMembership.Role.MEMBER));
            long accountId = Objects.requireNonNull(membership.getAccountId());
            accountIds.add(accountId);
            var account = accounts.findById(accountId).orElseThrow();
            account.setDisplayName(i < 2 ? "Equal names" : "A removed name");
            if (i == 0 && account.getStatus() == Account.Status.UNCLAIMED) account.claim();
            if (i >= 2) account.startDeletion(Instant.now());
            if (i == 3) account.markDeleted();
            accounts.saveAndFlush(account);
        }
        long a = accountIds.get(0);
        long b = accountIds.get(1);
        long c = accountIds.get(2);
        long d = accountIds.get(3);
        long teamId = Objects.requireNonNull(team.getId());
        var equalNames = List.of(Math.min(a, b), Math.max(a, b));
        var unnamed = List.of(Math.min(c, d), Math.max(c, d));
        assertMemberOrder(
                workspace,
                teamId,
                Sort.by("name"),
                List.of(equalNames.getFirst(), equalNames.getLast(), unnamed.getFirst(), unnamed.getLast()));
        assertMemberOrder(
                workspace,
                teamId,
                Sort.by("name").descending(),
                List.of(unnamed.getFirst(), unnamed.getLast(), equalNames.getFirst(), equalNames.getLast()));
        assertMemberOrder(workspace, teamId, Sort.by("username"), List.of(b, a, unnamed.getFirst(), unnamed.getLast()));
        assertMemberOrder(
                workspace,
                teamId,
                Sort.by("username").descending(),
                List.of(unnamed.getFirst(), unnamed.getLast(), a, b));
        assertMemberOrder(workspace, teamId, Sort.by("joinedAt"), List.of(a, b, c, d));
        assertMemberOrder(workspace, teamId, Sort.by("joinedAt").descending(), List.of(d, c, b, a));
        assertThat(workspaceMembershipService
                        .listMembers(workspace.getId(), "  ", teamId, true, PageRequest.of(0, 5))
                        .map(member -> Objects.requireNonNull(member.getAccountId()))
                        .getContent())
                .containsExactly(a);
        for (String query : List.of("charlie-login", "delta-login", "removed name")) {
            assertThat(workspaceMembershipService.listMembers(
                            workspace.getId(), query, teamId, false, PageRequest.of(0, 5)))
                    .isEmpty();
        }
    }

    private void assertMemberOrder(Workspace workspace, long teamId, Sort sort, List<Long> expected) {
        var actual = new ArrayList<Long>();
        for (int offset = 0; offset < expected.size(); offset += 2) {
            var page = workspaceMembershipService.listMembers(
                    workspace.getId(), null, teamId, false, PageRequest.of(offset / 2, 2, sort));
            assertThat(page.getTotalElements()).as(sort.toString()).isEqualTo(expected.size());
            actual.addAll(page.map(member -> Objects.requireNonNull(member.getAccountId()))
                    .getContent());
        }
        assertThat(actual).as(sort.toString()).containsExactlyElementsOf(expected);
    }

    @Test
    @WithAdminUser
    void shouldHideAccountProfileWhenAMemberIsDeleting() {
        var owner = persistUser("member-erasure-owner");
        var workspace = createWorkspace("member-erasure", "Members", "member-erasure", AccountType.ORG, owner);
        ensureAdminMembership(workspace);
        connectActivitySource(
                workspace, providers.findById(owner.getProviderId()).orElseThrow());
        var active = persistUser("member-erasure-active");
        var deleting = persistUser("member-erasure-deleting");
        ensureMembership(workspace, active, WorkspaceRole.MEMBER);
        ensureMembership(workspace, deleting, WorkspaceRole.MEMBER);
        long activeId = accountId(active);
        long deletingId = accountId(deleting);
        var activeAccount = accounts.findById(activeId).orElseThrow();
        if (activeAccount.getStatus() == Account.Status.UNCLAIMED) activeAccount.claim();
        activeAccount.setDisplayName("Active member");
        accounts.saveAndFlush(activeAccount);
        var deletingAccount = accounts.findById(deletingId).orElseThrow();
        deletingAccount.startDeletion(Instant.now());
        accounts.saveAndFlush(deletingAccount);

        var page = Objects.requireNonNull(webTestClient
                .get()
                .uri("/workspaces/{slug}/members", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<OffsetPageDTO<WorkspaceMembershipDTO>>() {})
                .returnResult()
                .getResponseBody());
        assertThat(page.content())
                .map(WorkspaceMembershipDTO::account)
                .filteredOn(account -> account.id().equals(Long.toString(activeId)))
                .singleElement()
                .satisfies(account -> {
                    assertThat(account.status()).isEqualTo(Account.Status.ACTIVE);
                    assertThat(account.displayName()).isEqualTo("Active member");
                    assertThat(account.avatarUrl()).isEqualTo(active.getAvatarUrl());
                    assertThat(account.identities()).singleElement().satisfies(identity -> {
                        assertThat(identity.login()).isEqualTo("member-erasure-active");
                        assertThat(identity.displayName()).isEqualTo(active.getName());
                        assertThat(identity.avatarUrl()).isEqualTo(active.getAvatarUrl());
                    });
                });
        assertThat(page.content())
                .map(WorkspaceMembershipDTO::account)
                .filteredOn(account -> account.id().equals(Long.toString(deletingId)))
                .singleElement()
                .satisfies(account -> {
                    assertThat(account.status()).isEqualTo(Account.Status.DELETING);
                    assertThat(account.displayName()).isNull();
                    assertThat(account.avatarUrl()).isNull();
                    assertThat(account.identities()).isEmpty();
                });
        // A search must not tie the hidden name or login back to the nameless row.
        assertThat(memberIds(workspace, "member-erasure-deleting")).isEmpty();
        assertThat(memberIds(workspace, "member-erasure-active")).containsExactly(Long.toString(activeId));
    }

    private List<String> memberIds(Workspace workspace, String query) {
        var page = Objects.requireNonNull(webTestClient
                .get()
                .uri(builder -> builder.path("/workspaces/{slug}/members")
                        .queryParam("q", query)
                        .build(workspace.getWorkspaceSlug()))
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<OffsetPageDTO<WorkspaceMembershipDTO>>() {})
                .returnResult()
                .getResponseBody());
        return page.content().stream().map(member -> member.account().id()).toList();
    }

    private Organization linkOrganization(Workspace workspace, User owner, String login) {
        var organization = organization(login, Objects.requireNonNull(owner.getProviderId()), 910_001);
        workspace.setOrganizationId(organization.getId());
        workspaceRepository.save(workspace);
        return organization;
    }

    private Organization organization(String login, long providerId, long nativeId) {
        var organization = new Organization();
        organization.setProviderId(providerId);
        organization.setNativeId(nativeId);
        organization.setLogin(login);
        organization.setHtmlUrl("https://github.com/" + login);
        return organizations.saveAndFlush(organization);
    }

    private Team memberTeam(String slug, Organization organization, long nativeId) {
        var team = new Team();
        team.setProviderId(organization.getProviderId());
        team.setNativeId(nativeId);
        team.setSlug(slug);
        team.setName(slug);
        team.setOrganization(organization);
        team.setHtmlUrl("https://github.com/orgs/" + organization.getLogin() + "/teams/" + slug);
        return teams.saveAndFlush(team);
    }

    @Test
    @WithAdminUser
    void shouldKeepProviderProfileQueriesBoundedForFiftyMembers() {
        var owner = persistUser("profile-batch-owner");
        var workspace = createWorkspace("profile-batch", "Profiles", "profiles", AccountType.ORG, owner);
        ensureAdminMembership(workspace);
        connectActivitySource(
                workspace, providers.findById(owner.getProviderId()).orElseThrow());
        var gitlab = providers.saveAndFlush(new IdentityProvider(IdentityProviderType.GITLAB, "https://gitlab.com"));
        for (int index = 0; index < 50; index++) {
            var member = persistUser("profile-batch-" + index);
            ensureMembership(workspace, member, WorkspaceRole.MEMBER);
            var secondProfile = userRepository.saveAndFlush(
                    TestUserFactory.createUser(900_000 + index, "gitlab-profile-" + index, gitlab));
            var identity = new Identity();
            var account = accounts.findById(accountId(member)).orElseThrow();
            if (account.getStatus() == Account.Status.UNCLAIMED) account.claim();
            accounts.saveAndFlush(account);
            identity.setAccount(account);
            identity.setProviderId(Objects.requireNonNull(gitlab.getId()));
            identity.setProviderUserKey(secondProfile.getNativeId().toString());
            identities.saveAndFlush(identity);
        }
        var statistics = entityManagerFactory.unwrap(SessionFactory.class).getStatistics();
        boolean enabled = statistics.isStatisticsEnabled();
        statistics.setStatisticsEnabled(true);
        try {
            var counts = new ArrayList<Long>();
            for (int size : List.of(10, 50)) {
                long before = statistics.getPrepareStatementCount();
                webTestClient
                        .get()
                        .uri("/workspaces/{slug}/members?size={size}", workspace.getWorkspaceSlug(), size)
                        .headers(TestAuthUtils.withCurrentUser())
                        .exchange()
                        .expectStatus()
                        .isOk()
                        .expectBody()
                        .jsonPath("$.content.length()")
                        .isEqualTo(size);
                counts.add(statistics.getPrepareStatementCount() - before);
            }
            assertThat(counts.getLast() - counts.getFirst()).isLessThanOrEqualTo(2);
        } finally {
            statistics.setStatisticsEnabled(enabled);
        }
    }

    @Test
    @WithAdminUser
    void shouldReturnNotFoundWhenTheWorkspaceDoesNotExist() {
        webTestClient
                .get()
                .uri("/workspaces/absent-membership-space/members")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody()
                .jsonPath("$.status")
                .isEqualTo(404);
    }

    @ParameterizedTest
    @CsvSource({"OWNER,MEMBER", "OWNER,ADMIN", "OWNER,OWNER", "ADMIN,MEMBER", "ADMIN,ADMIN", "ADMIN,OWNER"})
    void shouldGiveOneAnswerForEveryAccountWithoutAMembershipRecord(WorkspaceRole callerRole, WorkspaceRole role) {
        User caller = persistUser("role-scope-caller");
        TestUserFactory.ensureAccountForUser(accounts, identities, caller);
        Workspace workspace = createWorkspace(
                "role-scope", "Role scope", "role-scope", AccountType.ORG, persistUser("role-scope-owner"));
        ensureMembership(workspace, caller, callerRole);
        User elsewhere = persistUser("role-scope-elsewhere");
        createWorkspace("role-scope-other", "Other", "role-scope-other", AccountType.ORG, elsewhere);
        long existing = accountId(elsewhere);

        ProblemDetail unknown = refusedRole(workspace, caller, Long.MAX_VALUE, role);
        ProblemDetail known = refusedRole(workspace, caller, existing, role);

        assertThat(unknown.getStatus()).isEqualTo(404);
        assertThat(known)
                .usingRecursiveComparison()
                .ignoringFields("properties.requestId")
                .isEqualTo(unknown);
        assertThat(workspaceMembershipRepository.findByWorkspace_IdAndId_AccountId(workspace.getId(), existing))
                .isEmpty();
        assertThat(jdbc.queryForObject(
                        "SELECT count(*) FROM config_audit_event WHERE workspace_id = ? AND entity_id = ?",
                        Long.class,
                        workspace.getId(),
                        Long.toString(existing)))
                .isZero();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldNotTakeAContributorForAFormerMemberAfterAnAdminHidThem(boolean stillHidden) {
        User owner = persistUser("contributor-choice-owner");
        TestUserFactory.ensureAccountForUser(accounts, identities, owner);
        Workspace workspace = createWorkspace(
                "contributor-choice", "Contributor choice", "contributor-choice", AccountType.ORG, owner);
        ensureMembership(workspace, owner, WorkspaceRole.OWNER);
        User contributor = persistUser("contributor-choice-outside");
        long contributorId = accountId(contributor);
        hideContributor(workspace, contributorId, true);
        if (!stillHidden) hideContributor(workspace, contributorId, false);

        ProblemDetail unknown = refusedRole(workspace, owner, Long.MAX_VALUE, WorkspaceRole.MEMBER);
        ProblemDetail known = refusedRole(workspace, owner, contributorId, WorkspaceRole.MEMBER);

        assertThat(known)
                .usingRecursiveComparison()
                .ignoringFields("properties.requestId")
                .isEqualTo(unknown);
        assertThat(listedMembers(workspace)).containsExactly(accountId(owner));
        assertThat(references.developers(workspace.getId(), List.of(contributorId, accountId(owner))))
                .containsOnlyKeys(accountId(owner));
        assertThat(workspaceMembershipRepository.findByWorkspace_IdAndId_AccountId(workspace.getId(), contributorId))
                .hasValueSatisfying(row -> assertThat(row.isHidden()).isEqualTo(stillHidden));
    }

    @Test
    void shouldListAContributorAsAFormerMemberOnceTheyJoinedAndLeft() {
        User owner = persistUser("contributor-joins-owner");
        Workspace workspace =
                createWorkspace("contributor-joins", "Contributor joins", "contributor-joins", AccountType.ORG, owner);
        long contributorId = accountId(persistUser("contributor-joins-outside"));
        hideContributor(workspace, contributorId, true);
        Instant hiddenAt = workspaceMembershipRepository
                .findByWorkspace_IdAndId_AccountId(workspace.getId(), contributorId)
                .orElseThrow()
                .getJoinedAt();

        workspaceMembershipService.createMembership(workspace, contributorId, WorkspaceRole.MEMBER);
        workspaceMembershipService.leave(workspace.getId(), contributorId);

        assertThat(workspaceMembershipRepository.findByWorkspace_IdAndId_AccountId(workspace.getId(), contributorId))
                .hasValueSatisfying(row -> {
                    assertThat(row.isNeverJoined()).isFalse();
                    assertThat(row.getJoinedAt()).isAfter(hiddenAt);
                    assertThat(row.getLeftAt()).isNotNull();
                });
        assertThat(listedMembers(workspace)).contains(contributorId);
    }

    /** The previous release does not know the mark: it changes only the end of the row when the person joins and leaves. */
    @Test
    void shouldKeepAPersonOutWhoJoinedAndLeftOnAServerOfThePreviousRelease() {
        User owner = persistUser("contributor-rolling-owner");
        Workspace workspace = createWorkspace(
                "contributor-rolling", "Contributor rolling", "contributor-rolling", AccountType.ORG, owner);
        User contributor = persistUser("contributor-rolling-outside");
        long contributorId = accountId(contributor);
        hideContributor(workspace, contributorId, true);

        jdbc.update(
                "UPDATE membership SET left_at = NULL WHERE workspace_id = ? AND account_id = ?",
                workspace.getId(),
                contributorId);
        assertThat(listedMembers(workspace)).contains(contributorId);
        jdbc.update(
                "UPDATE membership SET left_at = now(), role_source = 'PERSON' WHERE workspace_id = ? AND account_id = ?",
                workspace.getId(),
                contributorId);

        assertThat(roster.admitMembers(workspace.getId(), identityOf(contributor)))
                .isEmpty();
        listByATeam(workspace, contributorId);
        assertThat(workspaceMembershipRepository.isCurrentMember(workspace.getId(), contributorId))
                .isFalse();
        assertThat(listedMembers(workspace)).contains(contributorId);
    }

    @Test
    void shouldMakeAHiddenContributorAMemberWhenARosterListsThem() {
        User owner = persistUser("contributor-listed-owner");
        Workspace workspace = createWorkspace(
                "contributor-listed", "Contributor listed", "contributor-listed", AccountType.ORG, owner);
        User contributor = persistUser("contributor-listed-outside");
        long contributorId = accountId(contributor);
        hideContributor(workspace, contributorId, true);

        for (int listing = 0; listing < 2; listing++) {
            assertThat(roster.admitMembers(workspace.getId(), identityOf(contributor)))
                    .containsValue(contributorId);
        }

        assertThat(workspaceMembershipRepository.findByWorkspace_IdAndId_AccountId(workspace.getId(), contributorId))
                .hasValueSatisfying(row -> {
                    assertThat(row.getLeftAt()).isNull();
                    assertThat(row.isNeverJoined()).isFalse();
                    assertThat(row.isHidden()).isTrue();
                });
    }

    /** A team sync lists every person of the team, also those who are members or were. */
    @Test
    void shouldChangeNoMembershipWhenATeamListsAMemberOrAFormerMember() {
        User owner = persistUser("team-lists-owner");
        Workspace workspace = createWorkspace("team-lists", "Team lists", "team-lists", AccountType.ORG, owner);
        long former = accountId(persistUser("team-lists-former"));
        workspaceMembershipService.createMembership(workspace, former, WorkspaceRole.ADMIN);
        workspaceMembershipService.leave(workspace.getId(), former);

        listByATeam(workspace, former);
        listByATeam(workspace, accountId(owner));

        assertThat(workspaceMembershipRepository.findByWorkspace_IdAndId_AccountId(workspace.getId(), former))
                .hasValueSatisfying(row -> {
                    assertThat(row.getLeftAt()).isNotNull();
                    assertThat(row.getRole()).isEqualTo(WorkspaceRole.ADMIN);
                });
        assertThat(ownerOf(workspace)).isEqualTo(accountId(owner));
    }

    /** A person can be a former member with one account and a hidden contributor with the other. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldKeepAFormerMemberOutAfterAMergeWithTheAccountOfAHiddenContributor(boolean formerMemberRemains) {
        User owner = persistUser("merged-contributor-owner");
        Workspace workspace = createWorkspace(
                "merged-contributor", "Merged contributor", "merged-contributor", AccountType.ORG, owner);
        long former = accountId(persistUser("merged-contributor-former"));
        workspaceMembershipService.createMembership(workspace, former, WorkspaceRole.MEMBER);
        workspaceMembershipService.leave(workspace.getId(), former);
        long contributorId = accountId(persistUser("merged-contributor-outside"));
        hideContributor(workspace, contributorId, true);
        long remaining = formerMemberRemains ? former : contributorId;
        long absorbed = formerMemberRemains ? contributorId : former;

        transactionTemplate.executeWithoutResult(
                status -> workspaceMembershipRepository.absorbAccount(remaining, absorbed));
        listByATeam(workspace, remaining);

        assertThat(workspaceMembershipRepository.isCurrentMember(workspace.getId(), remaining))
                .isFalse();
        assertThat(listedMembers(workspace)).contains(remaining);
    }

    private void listByATeam(Workspace workspace, long accountId) {
        workspaceMembershipRepository.insertIfAbsent(workspace.getId(), accountId, WorkspaceRole.MEMBER.name(), false);
    }

    private static Map<PersonIdentity, String> identityOf(User user) {
        return Map.of(
                new PersonIdentity(user.getProviderId(), Long.toString(user.getNativeId()), null),
                Objects.requireNonNull(user.getName()));
    }

    private List<Long> listedMembers(Workspace workspace) {
        return workspaceMembershipService
                .listMembers(workspace.getId(), null, null, false, PageRequest.of(0, 50))
                .map(member -> Objects.requireNonNull(member.getAccountId()))
                .toList();
    }

    private void hideContributor(Workspace workspace, long accountId, boolean hidden) {
        transactionTemplate.executeWithoutResult(
                status -> members.setContributorHidden(workspace.getId(), accountId, hidden));
    }

    private ProblemDetail refusedRole(Workspace workspace, User caller, long accountId, WorkspaceRole role) {
        return Objects.requireNonNull(webTestClient
                .post()
                .uri("/workspaces/{slug}/members/assign", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + accountId(caller)))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new AssignRoleRequestDTO(Long.toString(accountId), role))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(ProblemDetail.class)
                .returnResult()
                .getResponseBody());
    }

    @Test
    @WithAdminUser
    void shouldRejectAMemberPageBeyondTheDatabaseOffsetLimit() {
        var owner = persistUser("invalid-offset-owner");
        var workspace = createWorkspace("invalid-member-offset", "Members", "members", AccountType.ORG, owner);
        ensureAdminMembership(workspace);
        webTestClient
                .get()
                .uri("/workspaces/{slug}/members?page=30000000&size=100", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isBadRequest()
                .expectBody(Void.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"missingField", "publicActivitySeen", "onboardingSeenRevision", "workspace.id"})
    @WithAdminUser
    void shouldRejectASortFieldThatTheListDoesNotShow(String field) {
        var owner = persistUser("invalid-sort-owner");
        var workspace = createWorkspace("invalid-member-sort", "Members", "members", AccountType.ORG, owner);
        ensureAdminMembership(workspace);
        webTestClient
                .get()
                .uri("/workspaces/{slug}/members?sort={field}", workspace.getWorkspaceSlug(), field)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isBadRequest();
    }

    @Test
    @WithAdminUser
    void listMembersReturnsAllWorkspaceMembersForAdmin() {
        User owner = persistUser("membership-owner");
        Workspace workspace =
                createWorkspace("membership-space", "Membership Space", "membership", AccountType.ORG, owner);

        var admin = ensureAdminMembership(workspace);

        User member = persistUser("membership-member");
        workspaceMembershipService.createMembership(workspace, accountId(member), WorkspaceRole.MEMBER);

        OffsetPageDTO<WorkspaceMembershipDTO> response = webTestClient
                .get()
                .uri("/workspaces/{slug}/members", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(new ParameterizedTypeReference<OffsetPageDTO<WorkspaceMembershipDTO>>() {})
                .returnResult()
                .getResponseBody();

        var page = Objects.requireNonNull(response);
        assertThat(page.totalElements()).isEqualTo(3);
        assertThat(page.content())
                .extracting(memberDto -> memberDto.account().id())
                .containsExactlyInAnyOrder(
                        Long.toString(accountId(owner)),
                        Long.toString(accountId(member)),
                        Objects.requireNonNull(admin.getAccountId()).toString());
    }

    @ParameterizedTest
    @ValueSource(strings = {"?page=-1", "?size=0", "?size=-1"})
    @WithAdminUser
    void shouldUseDefaultPaginationWhenParametersAreOutOfRange(String query) {
        Workspace workspace = createWorkspace(
                "pagination-space", "Pagination Space", "pagination", AccountType.ORG, persistUser("pagination-owner"));
        ensureAdminMembership(workspace);

        webTestClient
                .get()
                .uri("/workspaces/{slug}/members" + query, workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.page")
                .isEqualTo(0)
                .jsonPath("$.size")
                .isEqualTo(50);
    }

    @Test
    @WithAdminUser
    void shouldAcceptPageSizeAboveCap() {
        Workspace workspace = createWorkspace(
                "large-page-space", "Large Page Space", "large-page", AccountType.ORG, persistUser("large-page-owner"));
        ensureAdminMembership(workspace);

        webTestClient
                .get()
                .uri("/workspaces/{slug}/members?size=101", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.size")
                .isEqualTo(100);
    }

    @Test
    @WithMentorUser
    void adminCanAssignRoleToMember() {
        User owner = persistUser("membership-owner-2");
        Workspace workspace =
                createWorkspace("membership-space-2", "Membership Space 2", "membership2", AccountType.ORG, owner);

        User admin = persistUser("mentor");
        ensureMembership(workspace, admin, WorkspaceRole.ADMIN);

        User targetUser = persistUser("target-user");
        workspaceMembershipService.createMembership(workspace, accountId(targetUser), WorkspaceRole.MEMBER);

        AssignRoleRequestDTO request =
                new AssignRoleRequestDTO(Long.toString(accountId(targetUser)), WorkspaceRole.ADMIN);

        WorkspaceMembershipDTO response = webTestClient
                .post()
                .uri("/workspaces/{slug}/members/assign", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(request)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(WorkspaceMembershipDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(response).isNotNull();
        assertThat(response.role()).isEqualTo(WorkspaceRole.ADMIN);

        Membership updated = workspaceMembershipRepository
                .findByWorkspace_IdAndId_AccountId(workspace.getId(), accountId(targetUser))
                .orElseThrow();
        assertThat(updated.getRole()).isEqualTo(WorkspaceRole.ADMIN);
    }

    /** An instance admin manages every role below OWNER, and needs no membership for it. */
    @Test
    void shouldLetAnInstanceAdminWithoutAMembershipChangeAndRemoveAMember() {
        Workspace workspace = createWorkspace(
                "elevated-space", "Elevated space", "elevated", AccountType.ORG, persistUser("elevated-owner"));
        User target = persistUser("elevated-target");
        ensureMembership(workspace, target, WorkspaceRole.MEMBER);
        long targetId = accountId(target);
        String token = "mock-jwt-admin-"
                + Objects.requireNonNull(persistInstanceAdmin("Instance admin").getId());

        webTestClient
                .post()
                .uri("/workspaces/{slug}/members/assign", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth(token))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new AssignRoleRequestDTO(Long.toString(targetId), WorkspaceRole.ADMIN))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        assertThat(workspaceMembershipRepository.findStandingRole(workspace.getId(), targetId))
                .contains(WorkspaceRole.ADMIN);

        webTestClient
                .delete()
                .uri("/workspaces/{slug}/members/{accountId}", workspace.getWorkspaceSlug(), targetId)
                .headers(headers -> headers.setBearerAuth(token))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        assertThat(workspaceMembershipRepository.findStandingRole(workspace.getId(), targetId))
                .isEmpty();
    }

    @Test
    @WithMentorUser
    void shouldKeepAPersonsRoleThroughProviderSyncUntilItFollowsTheProviderAgain() {
        User owner = persistUser("role-source-owner");
        Workspace workspace = createWorkspace("role-source", "Role source", "role-source", AccountType.ORG, owner);
        ensureMembership(workspace, persistUser("mentor"), WorkspaceRole.ADMIN);
        User member = persistUser("role-source-member");
        ProviderSyncs.grant(
                transactionTemplate,
                providerSyncLocks,
                providerMembers,
                workspace,
                member.getId(),
                ProviderMembers.Role.MEMBER);
        long accountId = accountId(member);
        assertThat(roleSource(workspace, accountId)).isEqualTo(Membership.RoleSource.PROVIDER);

        WorkspaceMembershipDTO assigned = webTestClient
                .post()
                .uri("/workspaces/{slug}/members/assign", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new AssignRoleRequestDTO(Long.toString(accountId), WorkspaceRole.ADMIN))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(WorkspaceMembershipDTO.class)
                .returnResult()
                .getResponseBody();
        assertThat(Objects.requireNonNull(assigned).roleSource()).isEqualTo(Membership.RoleSource.PERSON);

        // The provider still lists a member: sync leaves the role that a person set.
        ProviderSyncs.grant(
                transactionTemplate,
                providerSyncLocks,
                providerMembers,
                workspace,
                member.getId(),
                ProviderMembers.Role.MEMBER);
        assertThat(workspaceMembershipService
                        .getMembership(workspace.getId(), accountId)
                        .getRole())
                .isEqualTo(WorkspaceRole.ADMIN);

        WorkspaceMembershipDTO reset = webTestClient
                .delete()
                .uri("/workspaces/{slug}/members/{accountId}/role-override", workspace.getWorkspaceSlug(), accountId)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(WorkspaceMembershipDTO.class)
                .returnResult()
                .getResponseBody();
        assertThat(Objects.requireNonNull(reset).roleSource()).isEqualTo(Membership.RoleSource.PROVIDER);
        assertThat(reset.role()).isEqualTo(WorkspaceRole.ADMIN);
        assertThat(jdbc.queryForObject("""
                        SELECT count(*) FROM config_audit_event
                         WHERE workspace_id = ? AND entity_type = 'WORKSPACE_ROLE' AND entity_id = ? AND action = 'UPDATED'
                           AND changed_keys @> ARRAY['roleSource']
                        """, Long.class, workspace.getId(), Long.toString(accountId)))
                .isPositive();

        // The next sync applies the provider's role again.
        ProviderSyncs.grant(
                transactionTemplate,
                providerSyncLocks,
                providerMembers,
                workspace,
                member.getId(),
                ProviderMembers.Role.MEMBER);
        assertThat(workspaceMembershipService
                        .getMembership(workspace.getId(), accountId)
                        .getRole())
                .isEqualTo(WorkspaceRole.MEMBER);
    }

    @Test
    @WithMentorUser
    void shouldRefuseToLetTheLastOwnersRoleFollowTheProvider() {
        User owner = persistUser("mentor");
        Workspace workspace = createWorkspace("owner-follows", "Owner follows", "owner", AccountType.ORG, owner);
        long accountId = accountId(owner);
        assertThat(roleSource(workspace, accountId)).isEqualTo(Membership.RoleSource.PERSON);

        webTestClient
                .delete()
                .uri("/workspaces/{slug}/members/{accountId}/role-override", workspace.getWorkspaceSlug(), accountId)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectBody(Void.class);

        Membership kept = workspaceMembershipService.getMembership(workspace.getId(), accountId);
        assertThat(kept.getRole()).isEqualTo(WorkspaceRole.OWNER);
        assertThat(kept.getRoleSource()).isEqualTo(Membership.RoleSource.PERSON);
    }

    private Membership.RoleSource roleSource(Workspace workspace, long accountId) {
        return workspaceMembershipService
                .getMembership(workspace.getId(), accountId)
                .getRoleSource();
    }

    @Test
    @WithMentorUser
    void shouldRejectDemotionAndRemovalOfOwnerWhenCallerIsWorkspaceAdmin() {
        User owner = persistUser("protected-owner");
        Workspace workspace = createWorkspace("protected-owner", "Owner", "owner", AccountType.ORG, owner);
        ensureMembership(workspace, persistUser("mentor"), WorkspaceRole.ADMIN);

        webTestClient
                .post()
                .uri("/workspaces/{slug}/members/assign", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new AssignRoleRequestDTO(Long.toString(accountId(owner)), WorkspaceRole.MEMBER))
                .exchange()
                .expectStatus()
                .isForbidden();
        assertThat(workspaceMembershipService
                        .getMembership(workspace.getId(), accountId(owner))
                        .getRole())
                .isEqualTo(WorkspaceRole.OWNER);

        webTestClient
                .delete()
                .uri("/workspaces/{slug}/members/{userId}", workspace.getWorkspaceSlug(), accountId(owner))
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isForbidden();
        assertThat(workspaceMembershipService
                        .getMembership(workspace.getId(), accountId(owner))
                        .getRole())
                .isEqualTo(WorkspaceRole.OWNER);
    }

    @Test
    @WithMentorUser
    void shouldRejectDemotionAndRemovalWhenCallerIsTheLastOwner() {
        User owner = persistUser("mentor");
        Workspace workspace = createWorkspace("last-owner", "Last owner", "owner", AccountType.ORG, owner);

        webTestClient
                .post()
                .uri("/workspaces/{slug}/members/assign", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new AssignRoleRequestDTO(Long.toString(accountId(owner)), WorkspaceRole.ADMIN))
                .exchange()
                .expectStatus()
                .isEqualTo(409);
        assertThat(workspaceMembershipService
                        .getMembership(workspace.getId(), accountId(owner))
                        .getRole())
                .isEqualTo(WorkspaceRole.OWNER);

        webTestClient
                .delete()
                .uri("/workspaces/{slug}/members/{userId}", workspace.getWorkspaceSlug(), accountId(owner))
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isEqualTo(409);
        assertThat(workspaceMembershipService
                        .getMembership(workspace.getId(), accountId(owner))
                        .getRole())
                .isEqualTo(WorkspaceRole.OWNER);
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    @WithMentorUser
    void shouldAllowOwnerToLeaveOwnershipWhenAnotherOwnerHasBeenAssigned(boolean remove) {
        User owner = persistUser("mentor");
        Workspace workspace = createWorkspace("owner-transfer", "Transfer", "owner", AccountType.ORG, owner);
        User successor = persistUser("successor");
        TestUserFactory.ensureAccountForUser(accounts, identities, successor);
        ensureMembership(workspace, successor, WorkspaceRole.MEMBER);

        webTestClient
                .post()
                .uri("/workspaces/{slug}/members/assign", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new AssignRoleRequestDTO(Long.toString(accountId(successor)), WorkspaceRole.OWNER))
                .exchange()
                .expectStatus()
                .isOk();

        if (remove) {
            webTestClient
                    .delete()
                    .uri("/workspaces/{slug}/members/{userId}", workspace.getWorkspaceSlug(), accountId(owner))
                    .headers(TestAuthUtils.withCurrentUser())
                    .exchange()
                    .expectStatus()
                    .isNoContent();
            assertThat(workspaceMembershipService.getMembership(workspace.getId(), accountId(owner)))
                    .extracting(Membership::getLeftAt)
                    .isNotNull();
        } else {
            webTestClient
                    .post()
                    .uri("/workspaces/{slug}/members/assign", workspace.getWorkspaceSlug())
                    .headers(TestAuthUtils.withCurrentUser())
                    .contentType(MediaType.APPLICATION_JSON)
                    .bodyValue(new AssignRoleRequestDTO(Long.toString(accountId(owner)), WorkspaceRole.ADMIN))
                    .exchange()
                    .expectStatus()
                    .isOk();
            assertThat(workspaceMembershipService
                            .getMembership(workspace.getId(), accountId(owner))
                            .getRole())
                    .isEqualTo(WorkspaceRole.ADMIN);
        }
        assertThat(workspaceMembershipService
                        .getMembership(workspace.getId(), accountId(successor))
                        .getRole())
                .isEqualTo(WorkspaceRole.OWNER);
    }

    @Test
    void shouldRetainOneOwnerWhenBothOwnersDemoteThemselvesConcurrently() throws Exception {
        User first = persistUser("concurrent-owner-one");
        User second = persistUser("concurrent-owner-two");
        for (User owner : List.of(first, second)) TestUserFactory.ensureAccountForUser(accounts, identities, owner);
        Workspace workspace = createWorkspace("concurrent-owners", "Owners", "owners", AccountType.ORG, first);
        ensureMembership(workspace, second, WorkspaceRole.OWNER);
        var barrier = new CyclicBarrier(2);
        var responses = new ArrayList<Future<Integer>>();

        try (var executor = Executors.newFixedThreadPool(2)) {
            for (User owner : List.of(first, second)) {
                var accountId = identities
                        .findActiveByProviderSubject(
                                owner.getProviderId(), owner.getNativeId().toString(), null)
                        .orElseThrow()
                        .getAccount()
                        .getId();
                String token = "mock-jwt-user-sub-" + Objects.requireNonNull(accountId);
                responses.add(executor.submit(() -> {
                    barrier.await(10, TimeUnit.SECONDS);
                    return webTestClient
                            .post()
                            .uri("/workspaces/{slug}/members/assign", workspace.getWorkspaceSlug())
                            .headers(headers -> headers.setBearerAuth(token))
                            .contentType(MediaType.APPLICATION_JSON)
                            .bodyValue(new AssignRoleRequestDTO(Long.toString(accountId(owner)), WorkspaceRole.ADMIN))
                            .exchange()
                            .returnResult(Void.class)
                            .getStatus()
                            .value();
                }));
            }
            assertThat(List.of(
                            responses.get(0).get(20, TimeUnit.SECONDS),
                            responses.get(1).get(20, TimeUnit.SECONDS)))
                    .containsExactlyInAnyOrder(200, 409);
        }
        assertThat(workspaceMembershipRepository.findOwnerAccountIds(workspace.getId()))
                .hasSize(1);
    }

    @Test
    @WithAdminUser
    void updateMemberVisibilityTogglesHiddenFlag() {
        User owner = persistUser("visibility-owner");
        Workspace workspace =
                createWorkspace("visibility-space", "Visibility Space", "visibility", AccountType.ORG, owner);

        ensureAdminMembership(workspace);

        User target = persistUser("visibility-target");
        workspaceMembershipService.createMembership(workspace, accountId(target), WorkspaceRole.MEMBER);

        WorkspaceMembershipDTO hidden = webTestClient
                .patch()
                .uri("/workspaces/{slug}/members/{accountId}/hidden", workspace.getWorkspaceSlug(), accountId(target))
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new SetMemberHiddenRequestDTO(true))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(WorkspaceMembershipDTO.class)
                .returnResult()
                .getResponseBody();

        assertThat(hidden).isNotNull();
        assertThat(hidden.hidden()).isTrue();
        assertThat(workspaceMembershipRepository.findByWorkspace_IdAndId_AccountId(
                        workspace.getId(), accountId(target)))
                .get()
                .extracting(Membership::isHidden)
                .isEqualTo(true);
    }

    @Test
    @WithAdminUser
    void hiddenMemberLeavesWhenOrgSyncOmitsThemAndIsHiddenAgainOnReturn() {

        User owner = persistUser("sync-owner");
        Workspace workspace = createWorkspace("sync-space", "Sync Space", "syncorg", AccountType.ORG, owner);

        User hiddenUser = persistUser("hidden-user");
        workspaceMembershipService.createMembership(workspace, accountId(hiddenUser), WorkspaceRole.MEMBER);
        workspaceMembershipService.updateMemberVisibility(workspace.getId(), accountId(hiddenUser), true);

        User visibleUser = persistUser("visible-user");
        workspaceMembershipService.createMembership(workspace, accountId(visibleUser), WorkspaceRole.MEMBER);

        Map<Long, ProviderMembers.Role> desiredRoles = new HashMap<>();
        desiredRoles.put(owner.getId(), ProviderMembers.Role.ADMIN);

        ProviderSyncs.sync(transactionTemplate, providerSyncLocks, providerMembers, workspace, desiredRoles);
        assertMembershipEnding(workspace.getId(), accountId(hiddenUser));

        assertThat(workspaceMembershipRepository.findByWorkspace_IdAndId_AccountId(
                        workspace.getId(), accountId(hiddenUser)))
                .get()
                .extracting(Membership::getLeftAt)
                .isNotNull();
        assertThat(workspaceMembershipRepository.findByWorkspace_IdAndId_AccountId(
                        workspace.getId(), accountId(visibleUser)))
                .get()
                .extracting(Membership::getLeftAt)
                .isNotNull();

        desiredRoles.put(hiddenUser.getId(), ProviderMembers.Role.MEMBER);
        ProviderSyncs.sync(transactionTemplate, providerSyncLocks, providerMembers, workspace, desiredRoles);

        assertThat(workspaceMembershipRepository.findByWorkspace_IdAndId_AccountId(
                        workspace.getId(), accountId(hiddenUser)))
                .get()
                .extracting(Membership::isHidden)
                .isEqualTo(true);
    }

    @Test
    @WithAdminUser
    void hiddenFlagIsPreservedWhenOrgSyncUpdatesUnrelatedMemberRole() {

        User owner = persistUser("rolechange-owner");
        Workspace workspace =
                createWorkspace("rolechange-space", "Role Change Space", "rolechange", AccountType.ORG, owner);

        User hiddenUser = persistUser("rolechange-hidden");
        workspaceMembershipService.createMembership(workspace, accountId(hiddenUser), WorkspaceRole.MEMBER);
        workspaceMembershipService.updateMemberVisibility(workspace.getId(), accountId(hiddenUser), true);

        User promoted = persistUser("rolechange-promoted");
        workspaceMembershipService.createMembership(workspace, accountId(promoted), WorkspaceRole.MEMBER);

        Map<Long, ProviderMembers.Role> desiredRoles = new HashMap<>();
        desiredRoles.put(owner.getId(), ProviderMembers.Role.ADMIN);
        desiredRoles.put(hiddenUser.getId(), ProviderMembers.Role.MEMBER);
        desiredRoles.put(promoted.getId(), ProviderMembers.Role.ADMIN);

        ProviderSyncs.sync(transactionTemplate, providerSyncLocks, providerMembers, workspace, desiredRoles);

        assertThat(workspaceMembershipRepository.findByWorkspace_IdAndId_AccountId(
                        workspace.getId(), accountId(hiddenUser)))
                .get()
                .extracting(Membership::isHidden)
                .isEqualTo(true);

        assertThat(workspaceMembershipRepository.findByWorkspace_IdAndId_AccountId(
                        workspace.getId(), accountId(promoted)))
                .get()
                .extracting(Membership::getRole)
                .isEqualTo(WorkspaceRole.ADMIN);
    }

    @Test
    @WithMentorUser
    void shouldAnswerNotFoundWhenNonMemberCallsMembershipEndpoints() {

        persistUser("mentor");

        User owner = persistUser("membership-owner-3");
        Workspace workspace =
                createWorkspace("membership-space-3", "Membership Space 3", "membership3", AccountType.ORG, owner);

        webTestClient
                .get()
                .uri("/workspaces/{slug}/members", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
    }

    @Test
    @WithMentorUser
    void shouldStayLeftThroughProviderSyncUntilAWorkspaceAdminGivesARoleAgain() {
        User owner = persistUser("leave-owner");
        Workspace workspace = createWorkspace("leave-space", "Leave", "leave", AccountType.ORG, owner);
        User mentor = persistUser("mentor");
        ProviderSyncs.grant(
                transactionTemplate,
                providerSyncLocks,
                providerMembers,
                workspace,
                mentor.getId(),
                ProviderMembers.Role.MEMBER);
        long accountId = accountId(mentor);

        webTestClient
                .delete()
                .uri("/workspaces/{slug}/members/me", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertMembershipEnding(workspace.getId(), accountId);
        Membership left = workspaceMembershipService.getMembership(workspace.getId(), accountId);
        assertThat(left.getLeftAt()).isNotNull();
        assertThat(left.getRoleSource()).isEqualTo(Membership.RoleSource.PERSON);

        // The provider still lists the person, but they chose to leave.
        ProviderSyncs.grant(
                transactionTemplate,
                providerSyncLocks,
                providerMembers,
                workspace,
                mentor.getId(),
                ProviderMembers.Role.MEMBER);
        ProviderSyncs.sync(
                transactionTemplate,
                providerSyncLocks,
                providerMembers,
                workspace,
                Map.of(mentor.getId(), ProviderMembers.Role.MEMBER));
        assertThat(workspaceMembershipService
                        .getMembership(workspace.getId(), accountId)
                        .getLeftAt())
                .isNotNull();
        webTestClient
                .get()
                .uri("/workspaces/{slug}/members/me", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);

        // An owner gives the person a role again, which brings them back.
        TestUserFactory.ensureAccountForUser(accounts, identities, owner);
        webTestClient
                .post()
                .uri("/workspaces/{slug}/members/assign", workspace.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth("mock-jwt-user-sub-" + accountId(owner)))
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new AssignRoleRequestDTO(Long.toString(accountId), WorkspaceRole.MEMBER))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        assertThat(workspaceMembershipService
                        .getMembership(workspace.getId(), accountId)
                        .getLeftAt())
                .isNull();
    }

    @Test
    @WithMentorUser
    void shouldRefuseToLetTheLastOwnerLeave() {
        User owner = persistUser("mentor");
        Workspace workspace = createWorkspace("leave-last-owner", "Course", "owner", AccountType.ORG, owner);

        webTestClient
                .delete()
                .uri("/workspaces/{slug}/members/me", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectBody()
                .jsonPath("$.type")
                .isEqualTo("https://docs.hephaestus.build/contributor/api-error-handling#workspace-owner-required")
                .jsonPath("$.detail")
                .isEqualTo(
                        "Course needs an owner who can sign in. Make another member who has signed in an owner first, or delete the workspace.");

        Membership kept = workspaceMembershipService.getMembership(workspace.getId(), accountId(owner));
        assertThat(kept.getLeftAt()).isNull();
        assertThat(kept.getRole()).isEqualTo(WorkspaceRole.OWNER);
    }

    @Test
    @WithMentorUser
    void shouldRefuseToLetAnOwnerLeaveWhenTheOtherOwnersAccountIsBlocked() {
        User owner = persistUser("mentor");
        Workspace workspace = createWorkspace("leave-blocked-owner", "Blocked", "owner", AccountType.ORG, owner);
        User blocked = persistUser("leave-blocked-other");
        TestUserFactory.ensureAccountForUser(accounts, identities, blocked);
        ensureMembership(workspace, blocked, WorkspaceRole.OWNER);
        jdbc.update("UPDATE account SET status = 'BLOCKED' WHERE id = ?", accountId(blocked));

        webTestClient
                .delete()
                .uri("/workspaces/{slug}/members/me", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isEqualTo(409)
                .expectBody(Void.class);

        assertThat(workspaceMembershipService
                        .getMembership(workspace.getId(), accountId(owner))
                        .getLeftAt())
                .isNull();
    }

    @Test
    @WithMentorUser
    void shouldLetAnOwnerLeaveWhileAnotherOwnerStays() {
        User owner = persistUser("mentor");
        Workspace workspace = createWorkspace("leave-co-owner", "Co-owners", "owner", AccountType.ORG, owner);
        User other = persistUser("leave-other-owner");
        TestUserFactory.ensureAccountForUser(accounts, identities, other);
        ensureMembership(workspace, other, WorkspaceRole.OWNER);

        webTestClient
                .delete()
                .uri("/workspaces/{slug}/members/me", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);

        assertThat(workspaceMembershipService
                        .getMembership(workspace.getId(), accountId(owner))
                        .getLeftAt())
                .isNotNull();
        assertThat(workspaceMembershipRepository.findOwnerAccountIds(workspace.getId()))
                .hasSize(1);
    }

    @Test
    @WithMentorUser
    void shouldBringBackAMemberWhoseRoleAPersonSetWhenTheProviderListsThemAgain() {
        User owner = persistUser("return-owner");
        Workspace workspace = createWorkspace("provider-return", "Return", "return", AccountType.ORG, owner);
        ensureMembership(workspace, persistUser("mentor"), WorkspaceRole.ADMIN);
        User member = persistUser("return-member");
        ProviderSyncs.grant(
                transactionTemplate,
                providerSyncLocks,
                providerMembers,
                workspace,
                member.getId(),
                ProviderMembers.Role.MEMBER);
        long accountId = accountId(member);
        webTestClient
                .post()
                .uri("/workspaces/{slug}/members/assign", workspace.getWorkspaceSlug())
                .headers(TestAuthUtils.withCurrentUser())
                .contentType(MediaType.APPLICATION_JSON)
                .bodyValue(new AssignRoleRequestDTO(Long.toString(accountId), WorkspaceRole.ADMIN))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);

        // The provider drops the person and lists them again: they did not choose to leave.
        ProviderSyncs.grant(transactionTemplate, providerSyncLocks, providerMembers, workspace, member.getId(), null);
        assertThat(roleSource(workspace, accountId)).isEqualTo(Membership.RoleSource.PROVIDER);
        ProviderSyncs.grant(
                transactionTemplate,
                providerSyncLocks,
                providerMembers,
                workspace,
                member.getId(),
                ProviderMembers.Role.MEMBER);

        Membership back = workspaceMembershipService.getMembership(workspace.getId(), accountId);
        assertThat(back.getLeftAt()).isNull();
        assertThat(back.getRole()).isEqualTo(WorkspaceRole.MEMBER);
    }

    @Test
    @WithMentorUser
    void shouldLetProviderSyncAddBackAMemberWhomAnAdminRemoved() {
        User owner = persistUser("removal-owner");
        Workspace workspace = createWorkspace("removal-sticks", "Removal", "removal", AccountType.ORG, owner);
        ensureMembership(workspace, persistUser("mentor"), WorkspaceRole.ADMIN);
        User member = persistUser("removal-member");
        ProviderSyncs.grant(
                transactionTemplate,
                providerSyncLocks,
                providerMembers,
                workspace,
                member.getId(),
                ProviderMembers.Role.MEMBER);
        long accountId = accountId(member);

        webTestClient
                .delete()
                .uri("/workspaces/{slug}/members/{accountId}", workspace.getWorkspaceSlug(), accountId)
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
        assertMembershipEnding(workspace.getId(), accountId);
        // Unlike leaving, a removal does not keep out a person whom the provider still lists.
        ProviderSyncs.sync(
                transactionTemplate,
                providerSyncLocks,
                providerMembers,
                workspace,
                Map.of(member.getId(), ProviderMembers.Role.MEMBER));

        assertThat(workspaceMembershipService
                        .getMembership(workspace.getId(), accountId)
                        .getLeftAt())
                .isNull();
    }

    private void assertMembershipEnding(long workspaceId, long accountId) {
        assertThat(jdbc.queryForList("""
                        SELECT kind FROM privacy_journal WHERE kind='MEMBERSHIP_ENDED'
                        AND refs->>'workspaceId'=? AND refs->>'accountId'=?
                        """, String.class, Long.toString(workspaceId), Long.toString(accountId)))
                .containsExactly("MEMBERSHIP_ENDED");
    }
}
