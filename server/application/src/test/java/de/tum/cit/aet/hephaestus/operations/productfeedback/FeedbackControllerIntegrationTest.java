package de.tum.cit.aet.hephaestus.operations.productfeedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertAll;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.accounts.privacy.PersonDataRequest;
import de.tum.cit.aet.hephaestus.accounts.privacy.TestErasure;
import de.tum.cit.aet.hephaestus.testconfig.TestAuthUtils;
import de.tum.cit.aet.hephaestus.testconfig.WithUser;
import de.tum.cit.aet.hephaestus.work.scm.domain.user.User;
import de.tum.cit.aet.hephaestus.work.scm.privacy.RestrictedSweeps;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.ResourceAccessMode;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.ApplicationContext;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.reactive.server.WebTestClient;

@Tag("integration")
@ResourceLock(value = AbstractProductFeedbackFilingIntegrationTest.DESTINATION, mode = ResourceAccessMode.READ)
class FeedbackControllerIntegrationTest extends AbstractWorkspaceIntegrationTest {
    private static final String BROWSER = "Synthetic browser";

    @BeforeEach
    void setUpAdminIdentity() {
        persistUser("admin");
    }

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private ProductFeedbackRepository feedback;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private ProductFeedbackFilingRepository filings;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private RoutingService routing;

    @Autowired
    private ApplicationContext beans;

    @Autowired
    private KnownIdentities knownIdentities;

    /** A member account signed in the way production does: a numeric JWT subject wired to a workspace member. */
    private record Member(long accountId, Account.AppRole role, Workspace workspace) {
        Consumer<HttpHeaders> headers() {
            String prefix = role == Account.AppRole.APP_ADMIN ? "mock-jwt-sub-" : "mock-jwt-member-";
            return headers -> headers.setBearerAuth(prefix + accountId);
        }

        String path(String suffix) {
            return "/workspaces/" + workspace.getWorkspaceSlug() + "/product-feedback" + suffix;
        }
    }

    @Test
    void shouldStoreWorkspaceFeedbackWithPageAndReleaseAndLetAdministratorsTriageIt() {
        Member member = member("feedback-triage");
        webTestClient
                .post()
                .uri(member.path(""))
                .headers(member.headers())
                .header(HttpHeaders.USER_AGENT, BROWSER)
                .bodyValue(Map.of(
                        "kind", "IDEA",
                        "message", "Let me pin a practice",
                        "userAgent", BROWSER,
                        "pagePath", "/w/$workspaceSlug/practices"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        ProductFeedback stored = feedback.findAllByAccountId(member.accountId()).getFirst();
        assertThat(stored.getKind()).isEqualTo(ProductFeedback.Kind.IDEA);
        assertThat(stored.getMessage()).isEqualTo("Let me pin a practice");
        assertThat(stored.getPagePath()).isEqualTo("/w/$workspaceSlug/practices");
        assertThat(stored.getWorkspaceId()).isEqualTo(member.workspace().getId());
        assertThat(stored.getAppVersion()).isNotBlank();
        assertThat(stored.isResolved()).isFalse();
        assertThat(jdbc.queryForMap("SELECT * FROM product_feedback WHERE id = ?", stored.getId()))
                .doesNotContainKey("user_agent")
                .doesNotContainValue(BROWSER);

        String row = "$.content[?(@.id == '" + stored.getId() + "')]";
        webTestClient
                .get()
                .uri("/admin/product-feedback?status=OPEN")
                .headers(member.headers())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath(row + ".account.displayName")
                .isEqualTo("Member feedback-triage")
                .jsonPath(row + ".workspace.slug")
                .isEqualTo(member.workspace().getWorkspaceSlug())
                .jsonPath(row + ".pagePath")
                .isEqualTo(stored.getPagePath())
                .jsonPath(row + ".appVersion")
                .isEqualTo(stored.getAppVersion())
                .jsonPath(row + ".userAgent")
                .doesNotHaveJsonPath()
                .jsonPath(row + ".allowPublic")
                .isEqualTo(false)
                .jsonPath(row + ".filedAfter")
                .doesNotExist()
                .jsonPath(row + ".draftTitle")
                .doesNotExist();
        webTestClient
                .patch()
                .uri("/admin/product-feedback/" + stored.getId())
                .headers(member.headers())
                .bodyValue(Map.of("resolved", true))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.resolvedBy.id")
                .isEqualTo(member.accountId())
                .jsonPath("$.userAgent")
                .doesNotHaveJsonPath();
        webTestClient
                .get()
                .uri("/admin/product-feedback?status=OPEN")
                .headers(member.headers())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.content[?(@.id == '" + stored.getId() + "')]")
                .isEmpty();
        assertThat(feedback.findById(stored.getId()).orElseThrow().getResolvedByAccountId())
                .isEqualTo(member.accountId());
    }

    /** The administrator's page hides a person who is being erased. A report that names them still loses the name. */
    @Test
    void shouldShowTheReporterOnlyWhileNoErasureNamesThemAndRedactTheirNameMeanwhile() {
        Member reporter = user("feedback-reporter");
        String email = "reporter@example.com";
        UUID reportId = submitReportWithReporterEmail(reporter, email);
        long adminId = feedbackAdminId();

        assertReporterRefs(
                "an active account",
                reportId,
                adminId,
                (body, row) -> body.jsonPath(row + ".account.displayName")
                        .isEqualTo("Member feedback-reporter")
                        .jsonPath(row + ".account.email")
                        .isEqualTo(email));

        UUID requestId;
        // The sweep would remove the profile of the restricted identity, also after the restriction is lifted.
        try (var _ = RestrictedSweeps.pause()) {
            assertThat(jdbc.update("""
                    INSERT INTO identity_restriction (id, provider_id, provider_user_key, provider_team_id, kind)
                    SELECT gen_random_uuid(), provider_id, provider_user_key, provider_team_id, 'ERASED'
                    FROM identity WHERE account_id = ?
                    """, reporter.accountId())).isPositive();
            assertThat(accounts.findById(reporter.accountId()).orElseThrow().getStatus())
                    .isEqualTo(Account.Status.ACTIVE);
            assertReporterRefs(
                    "an active account with an erased identity",
                    reportId,
                    adminId,
                    FeedbackControllerIntegrationTest::assertReporterAbsent);
            jdbc.update("""
                    DELETE FROM identity_restriction r USING identity i
                    WHERE i.account_id = ? AND r.provider_id = i.provider_id AND r.provider_user_key = i.provider_user_key
                    """, reporter.accountId());

            requestId = startErasure(reporter.accountId(), adminId);
        }
        assertReporterRefs(
                "an erasure that runs", reportId, adminId, FeedbackControllerIntegrationTest::assertReporterAbsent);
        assertThat(knownIdentities.of(reporter.accountId()).names())
                .contains("Member feedback-reporter", email.substring(0, email.indexOf('@')));

        fail(requestId);
        assertThat(accounts.findById(reporter.accountId()).orElseThrow().getStatus())
                .isEqualTo(Account.Status.DELETING);
        assertReporterRefs(
                "an erasure that failed", reportId, adminId, FeedbackControllerIntegrationTest::assertReporterAbsent);
    }

    private long feedbackAdminId() {
        return Objects.requireNonNull(
                persistInstanceAdmin("Feedback administrator").getId());
    }

    private UUID submitReportWithReporterEmail(Member reporter, String email) {
        var account = accounts.findById(reporter.accountId()).orElseThrow();
        account.setPrimaryEmail(email);
        accounts.saveAndFlush(account);
        send(reporter, "A report about the feedback page").expectStatus().isOk().expectBody(Void.class);
        return feedback.findAllByAccountId(reporter.accountId()).getFirst().getId();
    }

    /** Admits the erasure and runs none of its steps, so the one store of the account is enough to preview. */
    private UUID startErasure(long accountId, long adminId) {
        var erasure = TestErasure.of(beans).only("account").build();
        UUID requestId =
                erasure.preview(adminId, accountId, List.of()).request().getId();
        erasure.requestErasure(requestId, adminId, false, false);
        assertThat(accounts.findById(accountId).orElseThrow().getStatus()).isEqualTo(Account.Status.DELETING);
        assertThat(erasure.get(requestId).request().getState()).isEqualTo(PersonDataRequest.State.ERASING);
        return requestId;
    }

    private void fail(UUID requestId) {
        assertThat(jdbc.update(
                        "UPDATE person_data_request SET state='FAILED', failure_code='SELECTION_INCOMPLETE' WHERE id=?",
                        requestId))
                .isOne();
    }

    private void assertReporterRefs(
            String state,
            UUID reportId,
            long adminId,
            BiConsumer<WebTestClient.BodyContentSpec, String> assertReporter) {
        Consumer<HttpHeaders> headers = h -> h.setBearerAuth("mock-jwt-sub-" + adminId);
        String row = "$.content[?(@.id == '" + reportId + "')]";
        assertAll(
                state,
                () -> {
                    var list = webTestClient
                            .get()
                            .uri("/admin/product-feedback?status=OPEN")
                            .headers(headers)
                            .exchange()
                            .expectStatus()
                            .isOk()
                            .expectBody()
                            .jsonPath(row + ".id")
                            .isEqualTo(reportId.toString());
                    assertReporter.accept(list, row);
                },
                () -> {
                    var item = webTestClient
                            .patch()
                            .uri("/admin/product-feedback/{id}", reportId)
                            .headers(headers)
                            .bodyValue(Map.of("resolved", true))
                            .exchange()
                            .expectStatus()
                            .isOk()
                            .expectBody()
                            .jsonPath("$.id")
                            .isEqualTo(reportId.toString());
                    assertReporter.accept(item, "$");
                });
        // Open again for the next state.
        webTestClient
                .patch()
                .uri("/admin/product-feedback/{id}", reportId)
                .headers(headers)
                .bodyValue(Map.of("resolved", false))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    private static void assertReporterAbsent(WebTestClient.BodyContentSpec body, String row) {
        body.jsonPath(row + ".account").doesNotExist();
    }

    @Test
    void shouldShowAdministratorsWhatTheReporterSeesOfAHeldReport() {
        Member member = member("feedback-held");
        send(member, "Let me pin a practice to the top of my page.")
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        UUID id = feedback.findAllByAccountId(member.accountId()).getFirst().getId();
        Draft draft = Fallback.of(ProductFeedback.Kind.IDEA, "Let me pin a practice to the top of my page.");
        Instant filedAfter = Instant.now().plus(Duration.ofHours(1)).truncatedTo(ChronoUnit.SECONDS);
        jdbc.update(
                "UPDATE product_feedback_filing SET state = 'HELD', route = 'PUBLIC', reason = 'NONE',"
                        + " allow_public = true, draft = ?, drafted_at = now(), filed_after = ? WHERE feedback_id = ?",
                routing.write(draft),
                Timestamp.from(filedAfter),
                id);

        String row = "$.content[?(@.id == '" + id + "')]";
        webTestClient
                .get()
                .uri("/admin/product-feedback?status=IN_FLIGHT")
                .headers(member.headers())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath(row + ".state")
                .isEqualTo("HELD")
                .jsonPath(row + ".route")
                .isEqualTo("PUBLIC")
                .jsonPath(row + ".allowPublic")
                .isEqualTo(true)
                .jsonPath(row + ".filedAfter")
                .isEqualTo(filedAfter.toString())
                .jsonPath(row + ".draftTitle")
                .isEqualTo(draft.title())
                .jsonPath(row + ".draftDescription")
                .isEqualTo(draft.problem())
                .jsonPath(row + ".draftingSince")
                .doesNotExist()
                .jsonPath(row + ".waitingForModel")
                .isEqualTo(false);
    }

    @Test
    void shouldKeepReportPrivateWhenItNamesAColleagueWhoseErasureRunsOrFailed() {
        Member reporter = user("feedback-about-erasing-colleague");
        long colleagueId = addColleague(reporter, "Avery Cedar", "avery-cedar");
        UUID requestId = startErasure(colleagueId, feedbackAdminId());
        assertThat(knownIdentities.of(reporter.accountId()).names()).contains("Avery Cedar", "avery-cedar");
        send(reporter, "Avery Cedar noticed that dark mode resets after sign-out.")
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        var report = feedback.findAllByAccountId(reporter.accountId()).getFirst();

        var outcome = RoutingGate.evaluate(
                true,
                true,
                true,
                report.getMessage(),
                knownIdentities.of(report.getAccountId()),
                "",
                darkModeDraft(),
                false);

        assertThat(outcome.decision().route()).isEqualTo(FilingRoute.PRIVATE);
        assertThat(outcome.decision().reason()).isEqualTo(FilingReason.REDACTION);
        assertThat(outcome.original().text()).isEqualTo("[name removed] noticed that dark mode resets after sign-out.");

        fail(requestId);

        assertThat(knownIdentities.of(reporter.accountId()).names())
                .as("after the erasure failed")
                .contains("Avery Cedar", "avery-cedar");
    }

    @Test
    void shouldKeepReportPrivateWhenItNamesAColleagueWhoseNameSortsAfterTheFirstThousandMembers() {
        Member reporter = user("feedback-large-workspace");
        jdbc.update("""
                WITH others AS (
                    INSERT INTO account (display_name)
                    SELECT 'Ash Member ' || to_char(n, 'FM0000') FROM generate_series(0, 999) n RETURNING id)
                INSERT INTO membership (workspace_id, account_id) SELECT ?, id FROM others
                """, reporter.workspace().getId());
        addColleague(reporter, "Zuri Quill", "zuri-quill");
        send(reporter, "Zuri Quill noticed that dark mode resets after sign-out.")
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        var report = feedback.findAllByAccountId(reporter.accountId()).getFirst();
        var known = knownIdentities.of(report.getAccountId());

        var outcome = RoutingGate.evaluate(true, true, true, report.getMessage(), known, "", darkModeDraft(), false);

        assertThat(known.names()).contains("Ash Member 0000", "Ash Member 0999", "Zuri Quill", "zuri-quill");
        assertThat(outcome.decision().route()).isEqualTo(FilingRoute.PRIVATE);
        assertThat(outcome.decision().reason()).isEqualTo(FilingReason.REDACTION);
        assertThat(outcome.original().text()).isEqualTo("[name removed] noticed that dark mode resets after sign-out.");
    }

    @Test
    void shouldExcludeNamesAndEmailLocalPartsWhenMembersLeftOrTheirAccountsWereDeleted() {
        Member reporter = user("feedback-former-and-deleted-colleagues");
        addColleague(reporter, "Riley Rowan", "riley-rowan");
        long formerId = addColleague(reporter, "Avery Cedar", "avery-cedar");
        var former = workspaceMembershipRepository
                .findByWorkspace_IdAndId_AccountId(reporter.workspace().getId(), formerId)
                .orElseThrow();
        former.setLeftAt(Instant.now());
        workspaceMembershipRepository.saveAndFlush(former);
        long deletedId = addColleague(reporter, "Morgan Birch", "morgan-birch");
        var deleted = accounts.findById(deletedId).orElseThrow();
        deleted.startDeletion(Instant.now());
        deleted.markDeleted();
        accounts.saveAndFlush(deleted);

        assertThat(knownIdentities.of(reporter.accountId()).names())
                .contains("Riley Rowan", "riley-rowan")
                .doesNotContain("Avery Cedar", "avery-cedar", "Morgan Birch", "morgan-birch");
    }

    @Test
    @WithUser
    void shouldDenyAdministrationToRegularUsers() {
        webTestClient
                .get()
                .uri("/admin/product-feedback")
                .headers(TestAuthUtils.withCurrentUser())
                .exchange()
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
    }

    @Test
    void shouldRequireAuthenticationForInstanceEndpoints() {
        webTestClient
                .get()
                .uri("/admin/product-feedback")
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
        String csrf = TestAuthUtils.fetchCsrfToken(webTestClient);
        webTestClient
                .post()
                .uri("/product-feedback")
                .headers(TestAuthUtils.withCsrf(csrf))
                .exchange()
                .expectStatus()
                .isUnauthorized()
                .expectBody(Void.class);
    }

    @Test
    void shouldStoreAnInstanceReportWithoutAWorkspaceWhenItIsSentOutsideOne() {
        Member member = member("feedback-instance");
        webTestClient
                .post()
                .uri("/product-feedback")
                .headers(member.headers())
                .header(HttpHeaders.USER_AGENT, BROWSER)
                .bodyValue(Map.of(
                        "kind", "IDEA",
                        "message", "An idea from the account menu",
                        "userAgent", BROWSER,
                        "pagePath", "/settings"))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
        ProductFeedback stored = feedback.findAllByAccountId(member.accountId()).getFirst();
        assertThat(stored.getWorkspaceId()).isNull();
        assertThat(stored.getMessage()).isEqualTo("An idea from the account menu");
        assertThat(stored.getPagePath()).isEqualTo("/settings");
        assertThat(stored.getAppVersion()).isNotBlank();
        assertThat(jdbc.queryForMap("SELECT * FROM product_feedback WHERE id = ?", stored.getId()))
                .doesNotContainKey("user_agent")
                .doesNotContainValue(BROWSER);
    }

    @Test
    void shouldRefuseASecondReportWhenTheAccountSentOneThisMinute() {
        Member member = member("feedback-rate");
        send(member, "First").expectStatus().isOk().expectBody(Void.class);
        // The limit counts calendar minutes. The minute after this one is used too, so the second report meets a used
        // one.
        jdbc.update("""
                INSERT INTO product_feedback
                    (id, account_id, workspace_id, kind, message, app_version, created_at, submission_minute)
                SELECT ?, account_id, workspace_id, kind, 'The next minute', app_version, created_at,
                    submission_minute + interval '1 minute'
                FROM product_feedback WHERE account_id = ?
                """, UUID.randomUUID(), member.accountId());
        send(member, "Second")
                .expectStatus()
                .isEqualTo(HttpStatus.TOO_MANY_REQUESTS)
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("You can send feedback only once per minute.");
        assertThat(feedback.findAllByAccountId(member.accountId()))
                .extracting(ProductFeedback::getMessage)
                .containsExactlyInAnyOrder("First", "The next minute");
    }

    @Test
    void shouldAnswerNotFoundWhenTheSenderOfAWorkspaceReportIsNotAMember() {
        Member owner = member("feedback-owner");
        Member outsider = user("feedback-outsider");
        webTestClient
                .post()
                .uri(owner.path(""))
                .headers(outsider.headers())
                .bodyValue(Map.of("kind", "BUG", "message", "Sent into a foreign workspace"))
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        assertThat(feedback.findAllByAccountId(outsider.accountId())).isEmpty();
    }

    @Test
    void shouldHideAReportWhenAnotherAccountAsksForIt() {
        Member author = member("feedback-author");
        Member other = user("feedback-other");
        send(author, "Only mine").expectStatus().isOk().expectBody(Void.class);
        UUID id = feedback.findAllByAccountId(author.accountId()).getFirst().getId();
        webTestClient
                .post()
                .uri("/product-feedback/" + id + "/keep-private")
                .headers(other.headers())
                .exchange()
                .expectStatus()
                .isNotFound()
                .expectBody(Void.class);
        webTestClient
                .get()
                .uri("/product-feedback/mine")
                .headers(other.headers())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$[?(@.id == '" + id + "')]")
                .doesNotExist();
        webTestClient
                .get()
                .uri("/product-feedback/mine")
                .headers(author.headers())
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$[?(@.id == '" + id + "')]")
                .exists();
    }

    @Test
    void shouldRefuseTriageWhenTheReportGoesToGitHub() {
        Member member = member("feedback-on-github");
        send(member, "Filed on GitHub").expectStatus().isOk().expectBody(Void.class);
        ProductFeedback report = feedback.findAllByAccountId(member.accountId()).getFirst();
        ProductFeedbackFiling filing = filings.findById(report.getId()).orElseThrow();
        ReflectionTestUtils.setField(filing, "state", FilingState.FILED);
        filings.save(filing);

        webTestClient
                .patch()
                .uri("/admin/product-feedback/" + report.getId())
                .headers(member.headers())
                .bodyValue(Map.of("resolved", true))
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.CONFLICT)
                .expectBody(Void.class);
        assertThat(feedback.findById(report.getId()).orElseThrow().isResolved()).isFalse();
    }

    @Test
    void shouldLimitOrdinaryAccountsAcrossInstanceAndWorkspaceSubmissions() {
        Member member = user("feedback-daily-limit");
        seedDailyReports(member);
        send(member, "A sixth report")
                .expectStatus()
                .isEqualTo(HttpStatus.TOO_MANY_REQUESTS)
                .expectBody()
                .jsonPath("$.detail")
                .isEqualTo("You can send up to 5 reports per day. Try again tomorrow (UTC).");
        webTestClient
                .post()
                .uri("/product-feedback")
                .headers(member.headers())
                .bodyValue(Map.of("kind", "BUG", "message", "Try without a workspace"))
                .exchange()
                .expectStatus()
                .isEqualTo(HttpStatus.TOO_MANY_REQUESTS)
                .expectBody(Void.class);
        assertThat(feedback.findAllByAccountId(member.accountId())).hasSize(5);
    }

    @Test
    void shouldAllowInstanceAdminsBeyondTheDailyMemberLimit() {
        Member member = member("feedback-daily-admin");
        seedDailyReports(member);
        send(member, "An admin report").expectStatus().isOk().expectBody(Void.class);
        assertThat(feedback.findAllByAccountId(member.accountId())).hasSize(6);
    }

    private void seedDailyReports(Member member) {
        // Distinct calendar minutes today, excluding the current one even across midnight.
        for (int minute = 1; minute <= FeedbackService.ACCOUNT_DAILY_REPORTS; minute++) {
            jdbc.update(
                    """
                    INSERT INTO product_feedback
                        (id, account_id, workspace_id, kind, message, app_version, created_at, submission_minute)
                    VALUES (?, ?, ?, 'BUG', 'An earlier report', 'test', now(),
                        date_trunc('day', now()) + (mod(extract(hour FROM now())::int * 60 +
                            extract(minute FROM now())::int + ?, 1440)) * interval '1 minute')
                    """,
                    UUID.randomUUID(),
                    member.accountId(),
                    minute % 2 == 0 ? member.workspace().getId() : null,
                    minute);
        }
    }

    private WebTestClient.ResponseSpec send(Member member, String message) {
        return webTestClient
                .post()
                .uri(member.path(""))
                .headers(member.headers())
                .bodyValue(Map.of("kind", "IDEA", "message", message))
                .exchange();
    }

    private static Draft darkModeDraft() {
        return new Draft(
                Draft.Disposition.ISSUE,
                Draft.Type.BUG,
                "Dark mode resets",
                "Dark mode resets after sign-out.",
                "Dark mode should persist.",
                List.of("Choose dark mode", "Sign out"),
                "",
                "",
                List.of(),
                "",
                null,
                false,
                false,
                true,
                Draft.Confidence.HIGH);
    }

    private long addColleague(Member reporter, String displayName, String emailLocalPart) {
        var account = new Account(displayName);
        account.setPrimaryEmail(emailLocalPart + "@example.com");
        long accountId = Objects.requireNonNull(accounts.saveAndFlush(account).getId());
        workspaceMembershipService.createMembership(reporter.workspace(), accountId, Membership.WorkspaceRole.MEMBER);
        return accountId;
    }

    /** One workspace whose admin member is a real account, so the same token can author and answer. */
    private Member member(String slug) {
        User actor = persistUser(slug + "-member");
        Workspace workspace = createWorkspace(slug, "Workspace " + slug, slug, AccountType.ORG, actor);
        ensureMembership(workspace, actor, Membership.WorkspaceRole.ADMIN);
        return member(slug, Account.AppRole.APP_ADMIN, workspace, actor);
    }

    /** A plain account that is a member of its own workspace only, so no instance-admin elevation applies. */
    private Member user(String slug) {
        User actor = persistUser(slug + "-member");
        Workspace workspace = createWorkspace(slug, "Workspace " + slug, slug, AccountType.ORG, actor);
        ensureMembership(workspace, actor, Membership.WorkspaceRole.ADMIN);
        return member(slug, Account.AppRole.USER, workspace, actor);
    }

    private Member member(String slug, Account.AppRole role, Workspace workspace, User actor) {
        var account = accounts.findById(accountId(actor)).orElseThrow();
        account.setDisplayName("Member " + slug);
        account.setAppRole(role);
        if (account.getStatus() == Account.Status.UNCLAIMED) account.claim();
        account = accounts.save(account);
        return new Member(Objects.requireNonNull(account.getId()), role, workspace);
    }
}
