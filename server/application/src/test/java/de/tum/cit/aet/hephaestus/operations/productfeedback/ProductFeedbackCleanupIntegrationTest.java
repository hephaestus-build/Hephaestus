package de.tum.cit.aet.hephaestus.operations.productfeedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.domain.AccountRepository;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionTestSupport;
import de.tum.cit.aet.hephaestus.delivery.notification.email.CapturingJavaMailSender;
import de.tum.cit.aet.hephaestus.delivery.notification.preferences.NotificationSubscriptionService;
import de.tum.cit.aet.hephaestus.delivery.notification.preferences.UpdateNotificationPreferencesDTO;
import de.tum.cit.aet.hephaestus.delivery.spi.ProductFeedbackIssues;
import de.tum.cit.aet.hephaestus.operations.productfeedback.FeedbackDTOs.FeedbackRequestDTO;
import de.tum.cit.aet.hephaestus.operations.productfeedback.FilingDTOs.UpdateProductFeedbackDestinationsDTO;
import de.tum.cit.aet.hephaestus.platform.errors.MaintenanceInProgressException;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.testconfig.RunningMigration;
import de.tum.cit.aet.hephaestus.testconfig.ScheduledLocks;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import javax.sql.DataSource;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.node.JsonNodeFactory;

/**
 * An erased report's GitHub issue: the app scrubs what it can, then hands the rest to a maintainer with an email and a
 * Needs action entry that stays until an admin confirms the step. Only the GitHub transport is controlled.
 */
class ProductFeedbackCleanupIntegrationTest extends AbstractProductFeedbackFilingIntegrationTest {
    private static final ProductFeedbackIssues.Repository PRIVATE_REPOSITORY =
            new ProductFeedbackIssues.Repository(41, "", "acme/feedback-private", 7, true);
    private static final ProductFeedbackIssues.Repository PUBLIC_REPOSITORY =
            new ProductFeedbackIssues.Repository(40, "R_public", "acme/feedback", 7, false);

    @Autowired
    private CleanupService cleanup;

    @Autowired
    private ProductFeedbackCleanupRepository cleanups;

    @Autowired
    private ProductFeedbackFilingRepository filings;

    @Autowired
    private FeedbackService feedbackService;

    @Autowired
    private FeedbackAccountErasureAdapter erasure;

    @Autowired
    private FeedbackWorkspacePurgeAdapter workspacePurge;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private AccountRepository accounts;

    @Autowired
    private NotificationSubscriptionService subscriptions;

    @Autowired
    private CapturingJavaMailSender mail;

    @Autowired
    private WebTestClient webTestClient;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private DataSource dataSource;

    @Autowired
    private ActionExecutor executor;

    @Autowired
    private FileIssueQueue queue;

    @Autowired
    private MyReportsService myReports;

    @Autowired
    private DestinationService destinationService;

    @Autowired
    private ProductFeedbackDestinationRepository destinationRows;

    @Autowired
    private ProductFeedbackRepository reports;

    private final List<UUID> createdCleanups = new ArrayList<>();
    /** The markers of every record that a scrub can add, which the test removes again. */
    private final Set<UUID> createdMarkers = new HashSet<>();
    /** The issues of the private repository by the marker in their body, which an edit removes. */
    private final Map<String, ProductFeedbackIssues.Issue> privateIssues = Collections.synchronizedMap(new HashMap<>());

    private Account admin;

    @BeforeEach
    void setUp() {
        mail.failWith(null);
        mail.sent().clear();
        admin = account(Account.AppRole.APP_ADMIN);
        when(issues.findByMarker(eq(PRIVATE_REPOSITORY), anyString(), any()))
                .thenAnswer(read -> Optional.ofNullable(privateIssues.get(read.<String>getArgument(1))));
        doAnswer(edit -> {
                    long number = edit.getArgument(1);
                    privateIssues.values().removeIf(issue -> issue.number() == number);
                    return null;
                })
                .when(updates)
                .edit(eq(PRIVATE_REPOSITORY), anyLong(), anyString(), anyString());
    }

    @AfterEach
    void tearDown() {
        cleanups.findAll().stream()
                .filter(row -> createdMarkers.contains(row.getMarker()))
                .map(ProductFeedbackCleanup::getId)
                .forEach(createdCleanups::add);
        cleanups.deleteAllById(createdCleanups);
        for (UUID id : createdCleanups)
            jdbc.update("DELETE FROM agent_action WHERE idempotency_key = ?", "cleanup:" + id);
        subscribed(admin, false);
        mail.sent().clear();
    }

    /**
     * Runs every due scrub, then one announcement. The lock's 30-second floor would skip every announcement after the
     * first, so the sweep frees the lock first; the replica test covers the lock itself.
     */
    private void sweep() {
        ActionTestSupport.drain(executor, jdbc);
        ScheduledLocks.free(jdbc, CleanupService.class, "announceDue");
        cleanup.announceDue();
    }

    @Test
    void shouldLeaveTheEditHistoryToAMaintainerWhenAPrivateIssueIsScrubbed() throws Exception {
        ProductFeedbackCleanup record = record(false, 12L, "I_12", Instant.now());

        sweep();

        verify(updates).edit(eq(PRIVATE_REPOSITORY), eq(12L), eq(CleanupService.ERASED), anyString());
        verify(updates).close(PRIVATE_REPOSITORY, 12L, "not_planned");
        ProductFeedbackCleanup stored = cleanups.findById(record.getId()).orElseThrow();
        assertThat(stored.getManualStep()).isEqualTo(ProductFeedbackCleanup.ManualStep.EDIT_HISTORY);
        assertThat(stored.getManualSince()).isNotNull();
        assertThat(sentTo(admin)).singleElement().satisfies(message -> {
            assertThat(message.getSubject()).isEqualTo("Erased product feedback needs manual steps on GitHub");
            assertThat(body(message)).contains("/admin/feedback").contains("Needs action");
        });

        // A step that waits for a maintainer is never claimed again.
        sweep();
        verify(updates).close(PRIVATE_REPOSITORY, 12L, "not_planned");

        webTestClient
                .get()
                .uri("/admin/product-feedback/needs-action")
                .headers(as(admin))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.cleanups[?(@.id == '" + record.getId() + "')].step")
                .isEqualTo("EDIT_HISTORY")
                .jsonPath("$.cleanups[?(@.id == '" + record.getId() + "')].issueUrl")
                .isEqualTo("https://github.com/acme/feedback-private/issues/12");
    }

    @Test
    void shouldListEveryWaitingIssueInOneEmailWhenAnErasureHandsSeveralOver() throws Exception {
        ProductFeedbackCleanup first = record(false, 21L, "I_21", Instant.now());
        ProductFeedbackCleanup second = record(false, 22L, "I_22", Instant.now());

        sweep();

        assertThat(cleanups.findAllById(List.of(first.getId(), second.getId())))
                .extracting(ProductFeedbackCleanup::getManualStep)
                .containsOnly(ProductFeedbackCleanup.ManualStep.EDIT_HISTORY);
        MimeMessage message = sentTo(admin).getFirst();
        assertThat(sentTo(admin)).hasSize(1);
        assertThat(message.getSubject()).isEqualTo("Erased product feedback needs manual steps on GitHub");
        assertThat(body(message))
                .contains("https://github.com/acme/feedback-private/issues/21")
                .contains("https://github.com/acme/feedback-private/issues/22");

        // Announced once: the next sweep finds nothing new to tell.
        sweep();
        assertThat(sentTo(admin)).hasSize(1);
        assertThat(cleanups.findAllById(List.of(first.getId(), second.getId())))
                .extracting(ProductFeedbackCleanup::getNotifiedAt)
                .doesNotContainNull();
    }

    @Test
    void shouldKeepThePrivateRepositoryWhenAPublicIssueCanStillMoveThere() {
        ProductFeedbackDestination before =
                destinationRows.findById(ProductFeedbackDestination.SINGLETON).orElse(null);
        @Nullable String previousPrivate = before == null ? null : before.getPrivateRepository();
        ProductFeedbackDestination destination = before == null ? new ProductFeedbackDestination() : before;
        destination.setPrivateRepository(PRIVATE_REPOSITORY.fullName(), PRIVATE_REPOSITORY.id());
        destinationRows.save(destination);
        record(true, 40L, "I_40", Instant.now());
        try {
            assertThatThrownBy(() -> destinationService.update(
                            new UpdateProductFeedbackDestinationsDTO(null, null, null, 50, false, false, false),
                            Objects.requireNonNull(admin.getId())))
                    .isInstanceOfSatisfying(ResponseStatusException.class, refused -> {
                        assertThat(refused.getStatusCode()).isEqualTo(HttpStatus.UNPROCESSABLE_CONTENT);
                        assertThat(refused.getReason()).startsWith("Keep a private repository");
                    });
            assertThat(destinationRows.findById(ProductFeedbackDestination.SINGLETON))
                    .get()
                    .extracting(ProductFeedbackDestination::getPrivateRepository)
                    .isEqualTo(PRIVATE_REPOSITORY.fullName());
        } finally {
            if (before == null) {
                destinationRows.deleteById(ProductFeedbackDestination.SINGLETON);
            } else {
                destination.setPrivateRepository(previousPrivate, null);
                destinationRows.save(destination);
            }
        }
    }

    @Test
    void shouldKeepThePrivateRepositoryWhenAFiledPublicIssueCanStillBeMadePrivate() {
        long existingPublic = filings.countByStateAndRoute(FilingState.FILED, FilingRoute.PUBLIC);
        Account reporter = account(Account.AppRole.USER);
        UUID report = filedPublicReport(reporter);
        var other = new ProductFeedbackIssues.Repository(42, "", "acme/feedback-private-2", 7, true);
        when(issues.repository(other.fullName())).thenReturn(Optional.of(other));
        ProductFeedbackDestination before =
                destinationRows.findById(ProductFeedbackDestination.SINGLETON).orElse(null);
        @Nullable String previousPrivate = before == null ? null : before.getPrivateRepository();
        ProductFeedbackDestination destination = before == null ? new ProductFeedbackDestination() : before;
        destination.setPrivateRepository(PRIVATE_REPOSITORY.fullName(), PRIVATE_REPOSITORY.id());
        destinationRows.save(destination);
        long adminId = Objects.requireNonNull(admin.getId());
        try {
            assertThatThrownBy(() -> destinationService.update(
                            new UpdateProductFeedbackDestinationsDTO(null, null, null, 50, false, false, false),
                            adminId))
                    .isInstanceOfSatisfying(
                            ResponseStatusException.class,
                            refused -> assertThat(refused.getReason())
                                    .contains((existingPublic + 1)
                                            + (existingPublic == 0 ? " public issue" : " public issues")
                                            + " can still be made private"));

            // Replacing it is allowed: Make private moves the issue into whichever private repository is set.
            destinationService.update(
                    new UpdateProductFeedbackDestinationsDTO(null, other.fullName(), null, 50, false, false, false),
                    adminId);
            assertThat(destinationRows.findById(ProductFeedbackDestination.SINGLETON))
                    .get()
                    .extracting(ProductFeedbackDestination::getPrivateRepository)
                    .isEqualTo(other.fullName());
        } finally {
            ProductFeedbackDestination row = destinationRows
                    .findById(ProductFeedbackDestination.SINGLETON)
                    .orElseThrow();
            if (before == null) {
                destinationRows.delete(row);
            } else {
                row.setPrivateRepository(previousPrivate, null);
                destinationRows.save(row);
            }
            reports.deleteById(report);
            subscribed(reporter, false);
        }
    }

    @Test
    void shouldHandTheCleanupToAMaintainerWhenItIsUnfinishedAfterThirtyDays() {
        ProductFeedbackCleanup record = record(true, null, null, Instant.now().minus(Duration.ofDays(31)));

        sweep();

        verifyNoInteractions(issues, updates);
        ProductFeedbackCleanup stored = cleanups.findById(record.getId()).orElseThrow();
        assertThat(stored.getManualStep()).isEqualTo(ProductFeedbackCleanup.ManualStep.UNFINISHED);
        assertThat(sentTo(admin)).hasSize(1);
        webTestClient
                .get()
                .uri("/admin/product-feedback/needs-action")
                .headers(as(admin))
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody()
                .jsonPath("$.cleanups[?(@.id == '" + record.getId() + "')].marker")
                .isEqualTo("hephaestus-product-feedback:" + record.getMarker())
                .jsonPath("$.cleanups[?(@.id == '" + record.getId() + "')].issueNumber")
                .isEmpty();
    }

    @ParameterizedTest(name = "an attempt runs after the thirty days: {0}")
    @ValueSource(booleans = {true, false})
    void shouldHandAScrubThatKeepsFailingAfterAWriteToAMaintainerAfterThirtyDays(boolean attemptRuns) {
        ProductFeedbackCleanup record = record(false, 12L, "I_12", Instant.now());
        doThrow(new ProductFeedbackIssues.Unknown("read timed out", null))
                .when(updates)
                .edit(eq(PRIVATE_REPOSITORY), eq(12L), anyString(), anyString());
        sweep();
        assertThat(cleanups.findById(record.getId()).orElseThrow().getManualStep())
                .isNull();

        jdbc.update(
                "UPDATE product_feedback_cleanup SET created_at = now() - interval '31 days' WHERE id = ?",
                record.getId());
        if (!attemptRuns)
            jdbc.update(
                    "UPDATE agent_action SET expires_at = now() - interval '1 day' WHERE idempotency_key = ?",
                    "cleanup:" + record.getId());
        ActionTestSupport.due(jdbc, "cleanup:" + record.getId());
        executor.runDue(); // a reread waits as an executing action, which a drain does not count
        sweep();

        assertThat(recordsOf(record.getMarker()))
                .singleElement()
                .extracting(ProductFeedbackCleanup::getManualStep)
                .isEqualTo(ProductFeedbackCleanup.ManualStep.UNFINISHED);
        assertThat(sentTo(admin)).hasSize(1);
    }

    @Test
    void shouldHandAScrubThatGitHubRefusesToAMaintainerAsOneStep() {
        ProductFeedbackCleanup record = record(false, 12L, "I_12", Instant.now());
        doThrow(new ProductFeedbackIssues.Refused("The issue is locked."))
                .when(updates)
                .edit(eq(PRIVATE_REPOSITORY), eq(12L), anyString(), anyString());

        sweep();

        assertThat(recordsOf(record.getMarker()))
                .singleElement()
                .extracting(ProductFeedbackCleanup::getManualStep)
                .isEqualTo(ProductFeedbackCleanup.ManualStep.UNFINISHED);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 3, 4})
    void shouldScrubEveryPrivateIssueOfAReportHoweverOftenItWasPublished(int publications) {
        Account reporter = account(Account.AppRole.USER);
        UUID report = published(reporter, null, publications);

        erasure.eraseAccount(Objects.requireNonNull(reporter.getId()));
        sweep();

        assertEveryIssueScrubbedOnce(report, publications);
        assertThat(sentTo(admin)).hasSize(1);
    }

    @Test
    void shouldScrubEveryPrivateIssueOfAReportWhenItsWorkspaceIsErased() {
        long workspace = workspaces
                .save(WorkspaceTestFixtures.activeWorkspace("erased-" + UUID.randomUUID()))
                .getId();
        UUID report = published(account(Account.AppRole.USER), workspace, 2);

        workspacePurge.deleteWorkspaceData(workspace);
        sweep();

        assertEveryIssueScrubbedOnce(report, 2);
        workspaces.deleteById(workspace);
    }

    @Test
    void shouldKeepOneRecordForAReportThatWasNeverPublished() {
        Account reporter = account(Account.AppRole.USER);
        UUID report = filedPrivateReport(reporter);
        createdMarkers.add(report);

        erasure.eraseAccount(Objects.requireNonNull(reporter.getId()));
        sweep();

        assertThat(recordsOf(report)).singleElement().satisfies(row -> {
            assertThat(row.getIssueNumber()).isEqualTo(12L);
            assertThat(row.getManualStep()).isEqualTo(ProductFeedbackCleanup.ManualStep.EDIT_HISTORY);
        });
    }

    @Test
    void shouldFindThePrivateIssueOfAPublicationThatCarriesTheEarlierMarker() {
        Account reporter = account(Account.AppRole.USER);
        UUID report = published(reporter, null, 3);
        // The first publication ran before each publication got its own marker.
        privateIssues.remove(promotionOf(report, 101));
        onGitHub(IssueRenderer.earlierPromotionMarker(report), 102);

        erasure.eraseAccount(Objects.requireNonNull(reporter.getId()));
        sweep();

        assertEveryIssueScrubbedOnce(report, 3);
    }

    @Test
    void shouldSearchWhenARecordOfAnEarlierReleaseNamesThePublicIssueByTheReportsMarker() {
        Account reporter = account(Account.AppRole.USER);
        UUID report = published(reporter, null, 2);
        erasure.eraseAccount(Objects.requireNonNull(reporter.getId()));
        UUID own = recordOf(report, 102);
        cleanups.save(new ProductFeedbackCleanup(
                PUBLIC_REPOSITORY.fullName(),
                PUBLIC_REPOSITORY.id(),
                PUBLIC_REPOSITORY.installationId(),
                report,
                202L,
                true,
                Instant.now(),
                Instant.now()));

        cleanup.clean(attemptWithoutLease(own), own);

        assertThat(recordsOf(report))
                .extracting(ProductFeedbackCleanup::getIssueNumber)
                .contains(101L);
    }

    @ParameterizedTest
    @ValueSource(longs = {101, 102})
    void shouldAskAMaintainerForTheFirstIssueThatNoReadFinds(long gone) {
        Account reporter = account(Account.AppRole.USER);
        UUID report = published(reporter, null, 3);
        UUID missing = gone == 101 ? report : IssueRenderer.promotionMarker(report, "I_101");
        privateIssues.remove(missing.toString());

        erasure.eraseAccount(Objects.requireNonNull(reporter.getId()));
        sweep();

        assertThat(recordsOf(report))
                .filteredOn(row -> row.getManualStep() == ProductFeedbackCleanup.ManualStep.UNFINISHED)
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.getMarker()).isEqualTo(missing);
                    assertThat(row.getIssueNumber()).isNull();
                    assertThat(row.getRepository()).isEqualTo(PRIVATE_REPOSITORY.fullName());
                    assertThat(row.isPublicIssue()).isFalse();
                });
        // Every issue that the app knows is scrubbed all the same.
        verify(updates).edit(PRIVATE_REPOSITORY, 103L, CleanupService.ERASED, CleanupService.ERASED + ".");
        verify(updates, times(gone == 101 ? 0 : 1)).edit(eq(PRIVATE_REPOSITORY), eq(101L), anyString(), anyString());
        assertThat(sentTo(admin)).hasSize(1);
    }

    @Test
    void shouldEndTheSearchWhenAnIssueComesBack() {
        Account reporter = account(Account.AppRole.USER);
        UUID report = published(reporter, null, 3);
        onGitHub(IssueRenderer.promotionMarker(report, "I_101"), 101);

        erasure.eraseAccount(Objects.requireNonNull(reporter.getId()));
        sweep();

        verify(updates).edit(PRIVATE_REPOSITORY, 101L, CleanupService.ERASED, CleanupService.ERASED + ".");
        assertThat(recordsOf(report))
                .filteredOn(row -> row.getManualStep() == ProductFeedbackCleanup.ManualStep.UNFINISHED)
                .extracting(ProductFeedbackCleanup::getMarker)
                .containsExactly(IssueRenderer.promotionMarker(report, "I_101"));
    }

    @Test
    void shouldSearchOnceWhenTheAttemptEndsBeforeItsFirstWriteAndRunsAgain() {
        Account reporter = account(Account.AppRole.USER);
        UUID report = published(reporter, null, 2);
        erasure.eraseAccount(Objects.requireNonNull(reporter.getId()));
        UUID own = recordOf(report, 102);

        assertThat(cleanup.clean(attemptWithoutLease(own), own)).isEqualTo(new ActionResult.Abandoned());

        verify(updates, never()).edit(any(), anyLong(), anyString(), anyString());
        assertThat(recordsOf(report))
                .extracting(ProductFeedbackCleanup::getIssueNumber)
                .containsExactlyInAnyOrder(101L, 102L, 202L);
        // The scrub of the first issue can run before the next attempt, and removes the marker of that issue.
        privateIssues.remove(report.toString());

        sweep();

        assertEveryIssueScrubbedOnce(report, 2);
    }

    @Test
    void shouldKeepTheEarlierIssuesOnceWhenAnotherAttemptRunsDuringTheSearch() {
        Account reporter = account(Account.AppRole.USER);
        UUID report = published(reporter, null, 2);
        erasure.eraseAccount(Objects.requireNonNull(reporter.getId()));
        UUID own = recordOf(report, 102);
        var first = Objects.requireNonNull(privateIssues.get(report.toString()));
        when(issues.findByMarker(eq(PRIVATE_REPOSITORY), eq(report.toString()), any()))
                .thenAnswer(read -> {
                    cleanup.clean(attemptWithoutLease(own), own);
                    return Optional.empty();
                })
                .thenReturn(Optional.of(first));

        cleanup.clean(attemptWithoutLease(own), own);

        assertThat(recordsOf(report))
                .extracting(ProductFeedbackCleanup::getIssueNumber)
                .containsExactlyInAnyOrder(101L, 102L, 202L);
    }

    @Test
    void shouldAskForNothingWhenAnotherAttemptFinishedTheScrubDuringTheSearch() {
        ProductFeedbackCleanup record = record(false, 12L, "I_12", Instant.now());
        when(issues.findByMarker(eq(PRIVATE_REPOSITORY), eq(record.getMarker().toString()), any()))
                .thenAnswer(read -> {
                    jdbc.update(
                            "UPDATE product_feedback_cleanup SET manual_since = now(), manual_step = 'EDIT_HISTORY'"
                                    + " WHERE id = ?",
                            record.getId());
                    return Optional.empty();
                });

        cleanup.clean(attemptWithoutLease(record.getId()), record.getId());

        assertThat(recordsOf(record.getMarker())).hasSize(1);
    }

    @Test
    void shouldNotSearchAgainAfterTheEditRemovedTheMarker() {
        Account reporter = account(Account.AppRole.USER);
        UUID report = published(reporter, null, 1);
        doThrow(new ProductFeedbackIssues.Unknown("read timed out", null))
                .doNothing()
                .when(updates)
                .close(PRIVATE_REPOSITORY, 101L, "not_planned");
        erasure.eraseAccount(Objects.requireNonNull(reporter.getId()));
        UUID own = recordOf(report, 101);
        sweep();
        assertThat(privateIssues).doesNotContainKey(report.toString());
        assertThat(cleanups.findById(own).orElseThrow().getManualStep()).isNull();

        ActionTestSupport.due(jdbc, "cleanup:" + own);
        executor.runDue(); // a reread waits as an executing action, which a drain does not count
        sweep();

        verify(updates, times(2)).close(PRIVATE_REPOSITORY, 101L, "not_planned");
        assertThat(recordsOf(report))
                .hasSize(2)
                .extracting(ProductFeedbackCleanup::getManualStep)
                .containsOnly(ProductFeedbackCleanup.ManualStep.EDIT_HISTORY);
    }

    @Test
    void shouldWriteNothingUntilTheSearchReadsEveryIssue() {
        Account reporter = account(Account.AppRole.USER);
        UUID report = published(reporter, null, 3);
        // The first read of the search answers; the second one does not.
        when(issues.findByMarker(eq(PRIVATE_REPOSITORY), eq(promotionOf(report, 101)), any()))
                .thenThrow(new ProductFeedbackIssues.Unknown("read timed out", null));
        erasure.eraseAccount(Objects.requireNonNull(reporter.getId()));
        UUID own = recordOf(report, 103);

        sweep();

        verify(updates, never()).edit(eq(PRIVATE_REPOSITORY), anyLong(), anyString(), anyString());
        assertThat(recordsOf(report))
                .filteredOn(row -> !row.isPublicIssue())
                .singleElement()
                .satisfies(row -> {
                    assertThat(row.getId()).isEqualTo(own);
                    assertThat(row.getManualStep()).isNull();
                });

        // Without a complete read for thirty days, a maintainer gets the issue and the marker of the first one.
        jdbc.update("UPDATE product_feedback_cleanup SET created_at = now() - interval '31 days' WHERE id = ?", own);
        sweep();

        assertThat(recordsOf(report))
                .filteredOn(row -> !row.isPublicIssue())
                .hasSize(2)
                .allSatisfy(row -> {
                    assertThat(row.getMarker()).isEqualTo(report);
                    assertThat(row.getManualStep()).isEqualTo(ProductFeedbackCleanup.ManualStep.UNFINISHED);
                })
                .extracting(ProductFeedbackCleanup::getIssueNumber)
                .containsExactlyInAnyOrder(103L, null);
    }

    /**
     * A report that is public now, after {@code publications} of them. The private issues are #101 and up: a move to
     * private after a publication created each next one, and it keeps the marker of that publication. The filing names
     * the last of them and the public issue.
     */
    private UUID published(Account reporter, @Nullable Long workspace, int publications) {
        var receipt = feedbackService.add(
                new FeedbackRequestDTO(ProductFeedback.Kind.BUG, "published-report-content", null, null),
                Objects.requireNonNull(reporter.getId()),
                workspace,
                false);
        UUID report = receipt.id();
        onGitHub(report, 101);
        for (int number = 102; number <= 100 + publications; number++)
            onGitHub(IssueRenderer.promotionMarker(report, "I_" + (number - 1)), number);
        ProductFeedbackFiling filing = filings.findById(report).orElseThrow();
        ReflectionTestUtils.setField(filing, "state", FilingState.FILED);
        filing.setRepository(PRIVATE_REPOSITORY.fullName());
        filing.setRepositoryId(PRIVATE_REPOSITORY.id());
        filing.setInstallationId(PRIVATE_REPOSITORY.installationId());
        filing.setIssueNumber(100L + publications);
        filing.setIssueNodeId("I_" + (100 + publications));
        filing.keepPredecessor();
        filing.setRoute(FilingRoute.PUBLIC);
        filing.setRepository(PUBLIC_REPOSITORY.fullName());
        filing.setRepositoryId(PUBLIC_REPOSITORY.id());
        filing.setIssueNumber(200L + publications);
        filing.setIssueNodeId("I_" + (200 + publications));
        filing.setFirstAttemptAt(Instant.now().minusSeconds(600));
        filings.save(filing);
        createdMarkers.add(filing.issueMarker());
        return report;
    }

    /** Puts an issue with the marker in the private repository. */
    private void onGitHub(UUID marker, long number) {
        privateIssues.put(
                marker.toString(),
                new ProductFeedbackIssues.Issue(
                        number, "I_" + number, "https://github.com/acme/feedback-private/issues/" + number));
        createdMarkers.add(marker);
    }

    private static String promotionOf(UUID report, long privateIssue) {
        return IssueRenderer.promotionMarker(report, "I_" + privateIssue).toString();
    }

    /** The cleanup records of the report's issues, which carry the report's marker or that of a publication. */
    private List<ProductFeedbackCleanup> recordsOf(UUID report) {
        assertThat(createdMarkers).contains(report);
        return cleanups.findAll().stream()
                .filter(row -> createdMarkers.contains(row.getMarker()))
                .toList();
    }

    private UUID recordOf(UUID report, long number) {
        return recordsOf(report).stream()
                .filter(row -> Objects.equals(row.getIssueNumber(), number))
                .map(ProductFeedbackCleanup::getId)
                .findFirst()
                .orElseThrow();
    }

    /** Each issue has one record, was edited once, and waits only for its edit history. */
    private void assertEveryIssueScrubbedOnce(UUID report, int publications) {
        var numbers = new ArrayList<Long>(List.of(200L + publications));
        for (long number = 101; number <= 100 + publications; number++) {
            numbers.add(number);
            verify(updates).edit(PRIVATE_REPOSITORY, number, CleanupService.ERASED, CleanupService.ERASED + ".");
            verify(updates).close(PRIVATE_REPOSITORY, number, "not_planned");
        }
        verify(updates, times(numbers.size())).edit(any(), anyLong(), anyString(), anyString());
        assertThat(recordsOf(report))
                .allSatisfy(row ->
                        assertThat(row.getManualStep()).isEqualTo(ProductFeedbackCleanup.ManualStep.EDIT_HISTORY))
                .extracting(ProductFeedbackCleanup::getIssueNumber)
                .containsExactlyInAnyOrderElementsOf(numbers);
    }

    /** An attempt that loses its lease just before its first write. */
    private static ActionAttempt attemptWithoutLease(UUID recordId) {
        return new ActionAttempt(
                UUID.randomUUID(),
                null,
                ActionKind.CLEANUP_ISSUE,
                "cleanup:" + recordId,
                "cleanup:" + recordId,
                JsonNodeFactory.instance.objectNode(),
                1,
                1,
                false,
                false,
                null,
                proof -> false,
                null);
    }

    @Test
    void shouldFindAMovedIssueInsteadOfMovingItAgainWhenGitHubsAnswerWasLost() {
        ProductFeedbackDestination before =
                destinationRows.findById(ProductFeedbackDestination.SINGLETON).orElse(null);
        @Nullable String previousPrivate = before == null ? null : before.getPrivateRepository();
        ProductFeedbackDestination destination = before == null ? new ProductFeedbackDestination() : before;
        destination.setPrivateRepository(PRIVATE_REPOSITORY.fullName(), PRIVATE_REPOSITORY.id());
        destinationRows.save(destination);
        try {
            when(issues.repository(PRIVATE_REPOSITORY.fullName())).thenReturn(Optional.of(PRIVATE_REPOSITORY));
            ProductFeedbackCleanup record = record(true, 40L, "I_40", Instant.now());
            when(updates.transfer(any(), eq(PRIVATE_REPOSITORY)))
                    .thenThrow(new ProductFeedbackIssues.Unknown("read timed out", null));
            sweep();

            when(issues.findByMarker(
                            eq(PRIVATE_REPOSITORY), eq(record.getMarker().toString()), any()))
                    .thenReturn(Optional.of(new ProductFeedbackIssues.Issue(
                            77, "I_77", "https://github.com/acme/feedback-private/issues/77")));
            ActionTestSupport.due(jdbc, "cleanup:" + record.getId());
            executor.runDue(); // a reread waits as an executing action, which a drain does not count
            sweep();

            verify(updates, times(1)).transfer(any(), eq(PRIVATE_REPOSITORY));
            verify(updates).edit(eq(PRIVATE_REPOSITORY), eq(77L), eq(CleanupService.ERASED), anyString());
            assertThat(cleanups.findById(record.getId()).orElseThrow().getManualStep())
                    .isEqualTo(ProductFeedbackCleanup.ManualStep.EDIT_HISTORY);
        } finally {
            if (before == null) {
                destinationRows.deleteById(ProductFeedbackDestination.SINGLETON);
            } else {
                destination.setPrivateRepository(previousPrivate, null);
                destinationRows.save(destination);
            }
        }
    }

    @Test
    void shouldMoveAPublicIssueToThePrivateRepositoryWhenTheReporterMakesItPrivate() {
        Account reporter = account(Account.AppRole.USER);
        UUID report = makePrivateSetUp(reporter);
        when(updates.transfer(any(), eq(PRIVATE_REPOSITORY)))
                .thenReturn(new ProductFeedbackIssues.Issue(
                        88, "I_88", "https://github.com/acme/feedback-private/issues/88"));
        try {
            myReports.makePrivate(Objects.requireNonNull(reporter.getId()), report);

            var moved = filings.findById(report).orElseThrow();
            assertThat(moved.getRoute()).isEqualTo(FilingRoute.PRIVATE);
            assertThat(moved.getRepository()).isEqualTo(PRIVATE_REPOSITORY.fullName());
            assertThat(moved.getIssueNumber()).isEqualTo(88L);
        } finally {
            privateRepository(null);
        }
    }

    @Test
    void shouldAnswerThatHephaestusIsUpdatingBeforeAMoveReadsTheFilingThatAMigrationHolds() throws Exception {
        Account reporter = account(Account.AppRole.USER);
        UUID report = makePrivateSetUp(reporter);
        long actionsBefore = actionsOf(report);
        try (var _ = RunningMigration.start(dataSource);
                Connection ddl = dataSource.getConnection();
                var statement = ddl.createStatement()) {
            // A change set that rewrites the filings holds their table: the refusal must not wait for it.
            ddl.setAutoCommit(false);
            statement.execute("LOCK TABLE product_feedback_filing IN ACCESS EXCLUSIVE MODE");
            try {
                assertThatThrownBy(() -> myReports.makePrivate(Objects.requireNonNull(reporter.getId()), report))
                        .isInstanceOf(MaintenanceInProgressException.class);
            } finally {
                ddl.rollback();
            }
        } finally {
            privateRepository(null);
        }
        verify(updates, never()).transfer(any(), any());
        assertThat(actionsOf(report)).as("the move adds no action").isEqualTo(actionsBefore);
        assertThat(filings.findById(report).orElseThrow().getRoute()).isEqualTo(FilingRoute.PUBLIC);
    }

    @Test
    void shouldSendAMoveAgainUntilTheMovedIssueIsFound() {
        Account reporter = account(Account.AppRole.USER);
        UUID report = makePrivateSetUp(reporter);
        when(updates.transfer(any(), eq(PRIVATE_REPOSITORY)))
                .thenThrow(new ProductFeedbackIssues.Unknown("read timed out", null));
        try {
            assertThatThrownBy(() -> myReports.makePrivate(Objects.requireNonNull(reporter.getId()), report))
                    .isInstanceOfSatisfying(
                            ResponseStatusException.class,
                            unclear -> assertThat(unclear.getReason()).contains("did not confirm the move"));
            assertThat(filings.findById(report).orElseThrow().getRoute()).isEqualTo(FilingRoute.PUBLIC);
            // GitHub did not move it, or the moved issue does not show up yet.
            ActionTestSupport.due(jdbc, "file_issue:" + report);
            executor.runDue();
            executor.awaitIdle(ActionExecutor.LEASE);
            verify(updates, times(2)).transfer(any(), eq(PRIVATE_REPOSITORY));

            when(issues.findByMarker(eq(PRIVATE_REPOSITORY), eq(report.toString()), any()))
                    .thenReturn(Optional.of(new ProductFeedbackIssues.Issue(
                            88, "I_88", "https://github.com/acme/feedback-private/issues/88")));
            ActionTestSupport.due(jdbc, "file_issue:" + report);
            executor.runDue();

            verify(updates, times(2)).transfer(any(), eq(PRIVATE_REPOSITORY));
            var moved = filings.findById(report).orElseThrow();
            assertThat(moved.getRoute()).isEqualTo(FilingRoute.PRIVATE);
            assertThat(moved.getIssueNumber()).isEqualTo(88L);
        } finally {
            privateRepository(null);
        }
    }

    @Test
    void shouldTakeTheIssueOfAnEarlierMoveWhenTheReporterAsksAgain() {
        Account reporter = account(Account.AppRole.USER);
        UUID report = makePrivateSetUp(reporter);
        // The earlier move landed long ago, so the search starts at the report's first attempt.
        jdbc.update(
                "UPDATE product_feedback_filing SET first_attempt_at = now() - interval '30 days' WHERE feedback_id = ?",
                report);
        Instant first =
                Objects.requireNonNull(filings.findById(report).orElseThrow().getFirstAttemptAt());
        when(issues.findByMarker(PRIVATE_REPOSITORY, report.toString(), first))
                .thenReturn(Optional.of(new ProductFeedbackIssues.Issue(
                        88, "I_88", "https://github.com/acme/feedback-private/issues/88")));
        try {
            myReports.makePrivate(Objects.requireNonNull(reporter.getId()), report);

            verify(updates, never()).transfer(any(), any());
            var moved = filings.findById(report).orElseThrow();
            assertThat(moved.getRoute()).isEqualTo(FilingRoute.PRIVATE);
            assertThat(moved.getIssueNumber()).isEqualTo(88L);
        } finally {
            privateRepository(null);
        }
    }

    @Test
    void shouldFinishAMoveThatSilentModeHeldOnceItEnds() {
        Account reporter = account(Account.AppRole.USER);
        UUID report = makePrivateSetUp(reporter);
        when(updates.transfer(any(), eq(PRIVATE_REPOSITORY)))
                .thenThrow(new ProductFeedbackIssues.Held("Silent Mode holds product feedback writes."))
                .thenReturn(new ProductFeedbackIssues.Issue(
                        88, "I_88", "https://github.com/acme/feedback-private/issues/88"));
        setSilentMode(true);
        try {
            assertThatThrownBy(() -> myReports.makePrivate(Objects.requireNonNull(reporter.getId()), report))
                    .isInstanceOfSatisfying(
                            ResponseStatusException.class,
                            held -> assertThat(held.getReason()).contains("Silent mode is on"));
            assertThat(filings.findById(report).orElseThrow().getRoute()).isEqualTo(FilingRoute.PUBLIC);

            setSilentMode(false);
            ActionTestSupport.drain(executor, jdbc);

            assertThat(filings.findById(report).orElseThrow().getRoute()).isEqualTo(FilingRoute.PRIVATE);
        } finally {
            privateRepository(null);
        }
    }

    @Test
    void shouldFindAPublishedReportsMovedIssueByItsPromotionMarkerNotItsClosedPrivateOne() {
        Account reporter = account(Account.AppRole.USER);
        UUID report = makePrivateSetUp(reporter);
        // Published from a private issue (#5), which stays closed in the private repository with the report's marker.
        jdbc.update(
                "UPDATE product_feedback_filing SET predecessor_issue_number = 5, predecessor_issue_node_id = 'I_5'"
                        + " WHERE feedback_id = ?",
                report);
        when(updates.transfer(any(), eq(PRIVATE_REPOSITORY)))
                .thenThrow(new ProductFeedbackIssues.Unknown("read timed out", null));
        try {
            assertThatThrownBy(() -> myReports.makePrivate(Objects.requireNonNull(reporter.getId()), report))
                    .isInstanceOf(ResponseStatusException.class);
            when(issues.findByMarker(eq(PRIVATE_REPOSITORY), eq(report.toString()), any()))
                    .thenReturn(Optional.of(new ProductFeedbackIssues.Issue(
                            5, "I_5", "https://github.com/acme/feedback-private/issues/5")));
            when(issues.findByMarker(
                            eq(PRIVATE_REPOSITORY),
                            eq(IssueRenderer.promotionMarker(report, "I_5").toString()),
                            any()))
                    .thenReturn(Optional.of(new ProductFeedbackIssues.Issue(
                            88, "I_88", "https://github.com/acme/feedback-private/issues/88")));
            ActionTestSupport.due(jdbc, "file_issue:" + report);
            executor.runDue();

            assertThat(filings.findById(report).orElseThrow().getIssueNumber())
                    .as("the moved public issue, never the closed private one")
                    .isEqualTo(88L);
        } finally {
            privateRepository(null);
        }
    }

    /** A reporter's filed public issue, with a private repository to move it to. */
    private UUID makePrivateSetUp(Account reporter) {
        UUID report = filedPublicReport(reporter);
        jdbc.update(
                "UPDATE product_feedback_filing SET issue_url = 'https://github.com/acme/feedback/issues/77'"
                        + " WHERE feedback_id = ?",
                report);
        when(issues.repository("acme/feedback"))
                .thenReturn(
                        Optional.of(new ProductFeedbackIssues.Repository(40, "R_public", "acme/feedback", 7, false)));
        when(issues.repository(PRIVATE_REPOSITORY.fullName())).thenReturn(Optional.of(PRIVATE_REPOSITORY));
        privateRepository(PRIVATE_REPOSITORY.fullName());
        return report;
    }

    private long actionsOf(UUID report) {
        return Objects.requireNonNull(jdbc.queryForObject(
                "SELECT count(*) FROM agent_action WHERE idempotency_key LIKE ?", Long.class, "%" + report + "%"));
    }

    private void privateRepository(@Nullable String name) {
        ProductFeedbackDestination destination = destinationRows
                .findById(ProductFeedbackDestination.SINGLETON)
                .orElseGet(ProductFeedbackDestination::new);
        destination.setPrivateRepository(name, null);
        destinationRows.save(destination);
    }

    @Test
    void shouldForgetTheCleanupWhenTheCreateNeverReachedGitHub() {
        ProductFeedbackCleanup record = record(false, null, null, Instant.now());
        when(issues.findByMarker(any(), anyString(), any())).thenReturn(Optional.empty());

        sweep();

        assertThat(cleanups.findById(record.getId())).isEmpty();
        verify(updates, never()).edit(any(), anyLong(), anyString(), anyString());
        assertThat(sentTo(admin)).isEmpty();
    }

    @Test
    void shouldHandThePublicHistoryToAMaintainerWhenNoPrivateRepositoryCanTakeTheIssue() {
        ProductFeedbackCleanup record = record(true, 30L, "I_30", Instant.now());

        sweep();

        // Scrubbed at once; its edit history stays public, so a maintainer gets it now, not after 30 days.
        verify(updates).edit(any(), eq(30L), eq(CleanupService.ERASED), anyString());
        verify(updates, never()).transfer(any(), any());
        ProductFeedbackCleanup stored = cleanups.findById(record.getId()).orElseThrow();
        assertThat(stored.getManualStep()).isEqualTo(ProductFeedbackCleanup.ManualStep.EDIT_HISTORY);
        assertThat(sentTo(admin)).hasSize(1);
    }

    @Test
    void shouldDeleteTheLocatorWhenAnAdminConfirmsAWaitingStep() {
        ProductFeedbackCleanup waiting = record(false, 5L, "I_5", Instant.now());
        waiting.setManualStep(ProductFeedbackCleanup.ManualStep.EDIT_HISTORY);
        waiting.setManualSince(Instant.now());
        cleanups.save(waiting);
        ProductFeedbackCleanup automatic = record(false, 6L, "I_6", Instant.now());
        Account member = account(Account.AppRole.USER);

        confirm(waiting.getId(), member).expectStatus().isForbidden().expectBody(Void.class);
        assertThat(cleanups.findById(waiting.getId())).isPresent();

        confirm(automatic.getId(), admin).expectStatus().isNotFound().expectBody(Void.class);
        assertThat(cleanups.findById(automatic.getId())).isPresent();

        confirm(waiting.getId(), admin).expectStatus().isNoContent().expectBody(Void.class);
        assertThat(cleanups.findById(waiting.getId())).isEmpty();
        assertThat(jdbc.queryForList(
                        "SELECT acting_account_id FROM auth_event WHERE event_type = 'PRODUCT_FEEDBACK_CLEANUP_CONFIRMED'"
                                + " AND CAST(details AS text) LIKE ?",
                        Long.class,
                        "%" + waiting.getId() + "%"))
                .containsExactly(admin.getId());
        subscribed(member, false);
    }

    @Test
    void shouldKeepTheIssueLocatorWhenTheReporterIsErased() {
        Account reporter = account(Account.AppRole.USER);
        long reporterId = Objects.requireNonNull(reporter.getId());
        UUID reportId = filedPublicReport(reporter);

        erasure.eraseAccount(reporterId);

        assertThat(filings.findById(reportId)).isEmpty();
        ProductFeedbackCleanup kept = cleanups.findAll().stream()
                .filter(row -> row.getMarker().equals(reportId))
                .findFirst()
                .orElseThrow();
        createdCleanups.add(kept.getId());
        assertThat(kept.getRepository()).isEqualTo("acme/feedback");
        assertThat(kept.getIssueNumber()).isEqualTo(77L);
        assertThat(kept.isPublicIssue()).isTrue();
        assertThat(kept.getManualStep()).isNull();
        subscribed(reporter, false);
    }

    @Test
    void shouldScrubAPublicationThatARestoreLostWhenTheReporterIsErased() {
        Account reporter = account(Account.AppRole.USER);
        UUID report = filedPrivateReport(reporter);
        String marker = IssueRenderer.promotionMarker(report, "I_12").toString();
        when(issues.repository(PUBLIC_REPOSITORY.fullName())).thenReturn(Optional.of(PUBLIC_REPOSITORY));
        when(issues.repository(PRIVATE_REPOSITORY.fullName())).thenReturn(Optional.of(PRIVATE_REPOSITORY));
        // After the backup, /publish created the public issue #301 from the private issue #12.
        when(issues.findByMarker(eq(PUBLIC_REPOSITORY), eq(marker), any()))
                .thenReturn(Optional.of(
                        new ProductFeedbackIssues.Issue(301, "I_301", "https://github.com/acme/feedback/issues/301")));
        when(updates.transfer(new ProductFeedbackIssues.Issue(301, "I_301", ""), PRIVATE_REPOSITORY))
                .thenReturn(new ProductFeedbackIssues.Issue(
                        302, "I_302", "https://github.com/acme/feedback-private/issues/302"));
        String previousPublic = publicRepository(PUBLIC_REPOSITORY.fullName());
        privateRepository(PRIVATE_REPOSITORY.fullName());
        try {
            erasure.eraseAccount(Objects.requireNonNull(reporter.getId()));

            ProductFeedbackCleanup kept = keptFor(UUID.fromString(marker));
            assertThat(kept.getRepository()).isEqualTo(PUBLIC_REPOSITORY.fullName());
            assertThat(kept.getRepositoryId()).isNull();
            assertThat(kept.getInstallationId()).isNull();
            assertThat(kept.isPublicIssue()).isTrue();
            ProductFeedbackCleanup earlier = keptFor(IssueRenderer.earlierPromotionMarker(report));
            keptFor(report);
            verifyNoInteractions(issues, updates);

            sweep();

            verify(updates).edit(PRIVATE_REPOSITORY, 302L, CleanupService.ERASED, CleanupService.ERASED + ".");
            verify(updates).close(PRIVATE_REPOSITORY, 302L, "not_planned");
            ProductFeedbackCleanup scrubbed = cleanups.findById(kept.getId()).orElseThrow();
            assertThat(scrubbed.getRepositoryId()).isEqualTo(PRIVATE_REPOSITORY.id());
            assertThat(scrubbed.getInstallationId()).isEqualTo(PRIVATE_REPOSITORY.installationId());
            assertThat(scrubbed.getIssueNumber()).isEqualTo(302L);
            assertThat(scrubbed.isPublicIssue()).isFalse();
            assertThat(scrubbed.getManualStep()).isEqualTo(ProductFeedbackCleanup.ManualStep.EDIT_HISTORY);
            // No issue carries the earlier marker: a complete read of the resolved repository proved it absent.
            verify(issues)
                    .findByMarker(
                            eq(PUBLIC_REPOSITORY),
                            eq(IssueRenderer.earlierPromotionMarker(report).toString()),
                            any());
            assertThat(cleanups.findById(earlier.getId())).isEmpty();
        } finally {
            publicRepository(previousPublic);
            privateRepository(null);
        }
    }

    @Test
    void shouldHandAPublicationThatARestoreLostToAMaintainerWhenItsRepositoryDoesNotResolve() {
        Account reporter = account(Account.AppRole.USER);
        UUID report = filedPrivateReport(reporter);
        String previousPublic = publicRepository(PUBLIC_REPOSITORY.fullName());
        try {
            erasure.eraseAccount(Objects.requireNonNull(reporter.getId()));
            ProductFeedbackCleanup kept = keptFor(IssueRenderer.promotionMarker(report, "I_12"));
            keptFor(IssueRenderer.earlierPromotionMarker(report));
            keptFor(report);

            sweep();

            // Without the repository, no read can prove the issue absent, so the record stays.
            verify(issues, never()).findByMarker(any(), eq(kept.getMarker().toString()), any());
            ProductFeedbackCleanup waiting = cleanups.findById(kept.getId()).orElseThrow();
            assertThat(waiting.getRepositoryId()).isNull();
            assertThat(waiting.getManualStep()).isNull();

            jdbc.update(
                    "UPDATE product_feedback_cleanup SET created_at = now() - interval '31 days' WHERE id = ?",
                    kept.getId());
            ActionTestSupport.due(jdbc, "cleanup:" + kept.getId());
            sweep();

            assertThat(cleanups.findById(kept.getId()).orElseThrow().getManualStep())
                    .isEqualTo(ProductFeedbackCleanup.ManualStep.UNFINISHED);
            webTestClient
                    .get()
                    .uri("/admin/product-feedback/needs-action")
                    .headers(as(admin))
                    .exchange()
                    .expectStatus()
                    .isOk()
                    .expectBody()
                    .jsonPath("$.cleanups[?(@.id == '" + kept.getId() + "')].repository")
                    .isEqualTo(PUBLIC_REPOSITORY.fullName())
                    .jsonPath("$.cleanups[?(@.id == '" + kept.getId() + "')].marker")
                    .isEqualTo(IssueRenderer.markerText(kept.getMarker()));
        } finally {
            publicRepository(previousPublic);
        }
    }

    @Test
    void shouldScrubAPublicationOfAPrivateIssueThatTheBackupHeldBeforeItWasFiled() {
        Account reporter = account(Account.AppRole.USER);
        UUID report = beingFiledPrivately(reporter);
        UUID promotion = IssueRenderer.promotionMarker(report, "I_12");
        when(issues.repository(PUBLIC_REPOSITORY.fullName())).thenReturn(Optional.of(PUBLIC_REPOSITORY));
        when(issues.repository(PRIVATE_REPOSITORY.fullName())).thenReturn(Optional.of(PRIVATE_REPOSITORY));
        // After the backup, filing created the private issue #12, and /publish created the public issue #301 from it.
        when(issues.findByMarker(eq(PRIVATE_REPOSITORY), eq(report.toString()), any()))
                .thenReturn(Optional.of(new ProductFeedbackIssues.Issue(
                        12, "I_12", "https://github.com/acme/feedback-private/issues/12")));
        when(issues.findByMarker(eq(PUBLIC_REPOSITORY), eq(promotion.toString()), any()))
                .thenReturn(Optional.of(
                        new ProductFeedbackIssues.Issue(301, "I_301", "https://github.com/acme/feedback/issues/301")));
        when(updates.transfer(new ProductFeedbackIssues.Issue(301, "I_301", ""), PRIVATE_REPOSITORY))
                .thenReturn(new ProductFeedbackIssues.Issue(
                        302, "I_302", "https://github.com/acme/feedback-private/issues/302"));
        String previousPublic = publicRepository(PUBLIC_REPOSITORY.fullName());
        privateRepository(PRIVATE_REPOSITORY.fullName());
        try {
            erasure.eraseAccount(Objects.requireNonNull(reporter.getId()));

            ProductFeedbackCleanup own = keptFor(report);
            assertThat(own.getIssueNumber()).isNull();
            assertThat(cleanups.findAll()).noneMatch(row -> row.getMarker().equals(promotion));
            verifyNoInteractions(issues, updates);

            sweep();
            sweep();

            verify(updates).edit(PRIVATE_REPOSITORY, 12L, CleanupService.ERASED, CleanupService.ERASED + ".");
            ProductFeedbackCleanup publication = keptFor(promotion);
            assertThat(publication.getRepository()).isEqualTo(PRIVATE_REPOSITORY.fullName());
            assertThat(publication.getRepositoryId()).isEqualTo(PRIVATE_REPOSITORY.id());
            assertThat(publication.getIssueNumber()).isEqualTo(302L);
            assertThat(publication.getManualStep()).isEqualTo(ProductFeedbackCleanup.ManualStep.EDIT_HISTORY);
            verify(updates).edit(PRIVATE_REPOSITORY, 302L, CleanupService.ERASED, CleanupService.ERASED + ".");
            // No issue carries the earlier marker, in the public repository or the private one.
            UUID earlier = IssueRenderer.earlierPromotionMarker(report);
            verify(issues).findByMarker(eq(PRIVATE_REPOSITORY), eq(earlier.toString()), any());
            assertThat(cleanups.findAll()).noneMatch(row -> row.getMarker().equals(earlier));
        } finally {
            publicRepository(previousPublic);
            privateRepository(null);
        }
    }

    /**
     * A report that the restored database shows as being filed: its private repository is frozen, and it names no
     * issue. Filing it may have finished after the backup.
     */
    private UUID beingFiledPrivately(Account reporter) {
        var receipt = feedbackService.add(
                new FeedbackRequestDTO(ProductFeedback.Kind.BUG, "restored-report-content", null, null),
                Objects.requireNonNull(reporter.getId()),
                null,
                false);
        ProductFeedbackFiling filing = filings.findById(receipt.id()).orElseThrow();
        ReflectionTestUtils.setField(filing, "state", FilingState.FILING);
        filing.setRoute(FilingRoute.PRIVATE);
        filing.setRepository(PRIVATE_REPOSITORY.fullName());
        filing.setRepositoryId(PRIVATE_REPOSITORY.id());
        filing.setInstallationId(PRIVATE_REPOSITORY.installationId());
        filing.setFirstAttemptAt(Instant.now().minusSeconds(600));
        filings.save(filing);
        return receipt.id();
    }

    /** The cleanup record that erasure kept under the marker, which this test removes again. */
    private ProductFeedbackCleanup keptFor(UUID marker) {
        ProductFeedbackCleanup kept = cleanups.findAll().stream()
                .filter(row -> row.getMarker().equals(marker))
                .findFirst()
                .orElseThrow();
        createdCleanups.add(kept.getId());
        return kept;
    }

    /**
     * A report filed as the private issue #12, as the restored database shows it: the /publish after the backup is
     * lost, so the filing names no promotion.
     */
    private UUID filedPrivateReport(Account reporter) {
        var receipt = feedbackService.add(
                new FeedbackRequestDTO(ProductFeedback.Kind.BUG, "restored-report-content", null, null),
                Objects.requireNonNull(reporter.getId()),
                null,
                false);
        ProductFeedbackFiling filing = filings.findById(receipt.id()).orElseThrow();
        ReflectionTestUtils.setField(filing, "state", FilingState.FILED);
        filing.setRoute(FilingRoute.PRIVATE);
        filing.setRepository(PRIVATE_REPOSITORY.fullName());
        filing.setRepositoryId(PRIVATE_REPOSITORY.id());
        filing.setInstallationId(PRIVATE_REPOSITORY.installationId());
        filing.setIssueNumber(12L);
        filing.setIssueNodeId("I_12");
        filing.setFirstAttemptAt(Instant.now().minusSeconds(600));
        filings.save(filing);
        onGitHub(receipt.id(), 12);
        return receipt.id();
    }

    /** Sets the public destination and answers the one it replaces. */
    private @Nullable String publicRepository(@Nullable String name) {
        ProductFeedbackDestination destination = destinationRows
                .findById(ProductFeedbackDestination.SINGLETON)
                .orElseGet(ProductFeedbackDestination::new);
        String previous = destination.getPublicRepository();
        destination.setPublicRepository(name);
        destinationRows.save(destination);
        return previous;
    }

    /** A report filed as a public issue in acme/feedback, as GitHub filing leaves it. */
    private UUID filedPublicReport(Account reporter) {
        var receipt = feedbackService.add(
                new FeedbackRequestDTO(ProductFeedback.Kind.BUG, "public-report-content", null, null),
                Objects.requireNonNull(reporter.getId()),
                null,
                false);
        ProductFeedbackFiling filing = filings.findById(receipt.id()).orElseThrow();
        ReflectionTestUtils.setField(filing, "state", FilingState.FILED);
        filing.setRoute(FilingRoute.PUBLIC);
        filing.setRepository("acme/feedback");
        filing.setRepositoryId(40L);
        filing.setInstallationId(7L);
        filing.setIssueNumber(77L);
        filing.setIssueNodeId("I_77");
        filing.setFirstAttemptAt(Instant.now().minusSeconds(600));
        filings.save(filing);
        return receipt.id();
    }

    @Test
    void shouldAnswerARetryOfAStoppedReportWithNoContent() {
        var receipt = feedbackService.add(
                new FeedbackRequestDTO(ProductFeedback.Kind.BUG, "stopped-report-content", null, null),
                Objects.requireNonNull(account(Account.AppRole.USER).getId()),
                null,
                false);
        ProductFeedbackFiling filing = filings.findById(receipt.id()).orElseThrow();
        ReflectionTestUtils.setField(filing, "state", FilingState.STOPPED);
        filings.save(filing);

        retry(receipt.id(), account(Account.AppRole.USER))
                .expectStatus()
                .isForbidden()
                .expectBody(Void.class);
        retry(UUID.randomUUID(), admin).expectStatus().isNotFound().expectBody(Void.class);
        retry(receipt.id(), admin).expectStatus().isNoContent().expectBody().isEmpty();

        assertThat(filings.findById(receipt.id()).orElseThrow().getState()).isNotEqualTo(FilingState.STOPPED);
    }

    private WebTestClient.ResponseSpec retry(UUID id, Account actor) {
        return webTestClient
                .post()
                .uri("/admin/product-feedback/" + id + "/retry")
                .headers(as(actor))
                .exchange();
    }

    private WebTestClient.ResponseSpec confirm(UUID id, Account actor) {
        return webTestClient
                .post()
                .uri("/admin/product-feedback/cleanups/" + id + "/confirm")
                .headers(as(actor))
                .exchange();
    }

    /** A due record, first in the claim order, that this test removes again. */
    private ProductFeedbackCleanup record(
            boolean publicIssue, @Nullable Long issueNumber, @Nullable String nodeId, Instant createdAt) {
        var record = new ProductFeedbackCleanup(
                PRIVATE_REPOSITORY.fullName(),
                PRIVATE_REPOSITORY.id(),
                PRIVATE_REPOSITORY.installationId(),
                UUID.randomUUID(),
                issueNumber,
                publicIssue,
                createdAt.minusSeconds(60),
                createdAt);
        record.setIssueNodeId(nodeId);
        if (!publicIssue && issueNumber != null) onGitHub(record.getMarker(), issueNumber);
        record = cleanups.save(record);
        queue.cleanup(record.getId(), Duration.ZERO, createdAt.plus(CleanupService.MANUAL_AFTER));
        createdCleanups.add(record.getId());
        return record;
    }

    private Account account(Account.AppRole role) {
        Account account = new Account("Cleanup test");
        account.setPrimaryEmail(UUID.randomUUID() + "@hephaestus.test");
        account.setPrimaryEmailVerifiedAt(Instant.now());
        account.setAppRole(role);
        account = accounts.save(account);
        subscribed(account, true);
        return account;
    }

    private void subscribed(Account account, boolean enabled) {
        long id = Objects.requireNonNull(account.getId());
        var current = subscriptions.get(id);
        subscriptions.update(
                id,
                new UpdateNotificationPreferencesDTO(enabled, false, null),
                EntityTagPrecondition.parse(current.etag()),
                true);
    }

    private static Consumer<HttpHeaders> as(Account account) {
        String prefix = account.getAppRole() == Account.AppRole.APP_ADMIN ? "mock-jwt-sub-" : "mock-jwt-member-";
        return headers -> headers.setBearerAuth(prefix + account.getId());
    }

    /** The messages sent to the account once the outbox has carried out every due email. */
    private List<MimeMessage> sentTo(Account account) {
        ActionTestSupport.drain(executor, jdbc);
        return mail.sent().stream()
                .filter(message -> Objects.equals(account.getPrimaryEmail(), recipient(message)))
                .toList();
    }

    private static String recipient(MimeMessage message) {
        try {
            return ((InternetAddress) message.getRecipients(Message.RecipientType.TO)[0]).getAddress();
        } catch (MessagingException exception) {
            throw new IllegalStateException(exception);
        }
    }

    private static String body(MimeMessage message) throws IOException, MessagingException {
        var bytes = new ByteArrayOutputStream();
        message.writeTo(bytes);
        return bytes.toString(StandardCharsets.UTF_8);
    }
}
