package de.tum.cit.aet.hephaestus.operations.productfeedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.ProductFeedbackAudit;
import de.tum.cit.aet.hephaestus.delivery.action.ActionCheck;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.CheckResult;
import de.tum.cit.aet.hephaestus.work.scm.spi.ProductFeedbackIssueUpdates;
import de.tum.cit.aet.hephaestus.work.scm.spi.ProductFeedbackIssues;
import de.tum.cit.aet.hephaestus.work.scm.spi.ProductFeedbackIssues.Repository;
import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/** The restore check of each product-feedback kind reads GitHub back and writes nothing there. */
@Tag("unit")
class ProductFeedbackRestoreCheckTest {
    private static final Repository PUBLIC = new Repository(1, "R_pub", "org/public", 9, false);
    private static final Repository PRIVATE = new Repository(2, "R_priv", "org/private", 9, true);
    private static final ProductFeedbackIssues.Issue ISSUE =
            new ProductFeedbackIssues.Issue(7, "I_7", "https://github.com/org/public/issues/7");
    private static final Instant SINCE = Instant.parse("2026-12-01T10:00:00Z");

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final UUID reportId = UUID.randomUUID();
    private final ProductFeedbackIssues issues = mock(ProductFeedbackIssues.class);
    private final ProductFeedbackIssueUpdates updates = mock(ProductFeedbackIssueUpdates.class);
    private final DestinationSettings destinations = mock(DestinationSettings.class);
    private final ProductFeedbackFilingRepository filings = mock(ProductFeedbackFilingRepository.class);
    private final ProductFeedbackCleanupRepository cleanups = mock(ProductFeedbackCleanupRepository.class);
    private final TransactionTemplate transactions = new TransactionTemplate(mock(PlatformTransactionManager.class));
    private final ProductFeedbackDestination destination = new ProductFeedbackDestination();

    @BeforeEach
    void configureDestinations() {
        destination.setPublicRepository(PUBLIC.fullName());
        destination.setPrivateRepository(PRIVATE.fullName());
        when(destinations.current()).thenReturn(destination);
        when(issues.repository(PUBLIC.fullName())).thenReturn(Optional.of(PUBLIC));
        when(issues.repository(PRIVATE.fullName())).thenReturn(Optional.of(PRIVATE));
    }

    // FILE_ISSUE

    @Test
    void shouldFindTheFiledIssueWhenItIsInItsRoute() {
        when(issues.findByMarker(PUBLIC, reportId.toString(), SINCE)).thenReturn(Optional.of(ISSUE));

        assertThat(fileCheck()).isEqualTo(new CheckResult.Found(fileRef(null)));
    }

    @Test
    void shouldFindTheFiledIssueWithItsNewRepositoryWhenItMovedPrivate() {
        when(issues.findByMarker(PRIVATE, reportId.toString(), SINCE)).thenReturn(Optional.of(ISSUE));

        assertThat(fileCheck()).isEqualTo(new CheckResult.Found(fileRef(PRIVATE)));
    }

    @Test
    void shouldProveTheFiledIssueAbsentWhenNeitherRepositoryHoldsItsMarker() {
        assertThat(fileCheck()).isEqualTo(new CheckResult.Absent());
    }

    @Test
    void shouldProveNothingAboutTheFiledIssueWhenThePrivateRepositoryIsUnreachable() {
        when(issues.repository(PRIVATE.fullName())).thenReturn(Optional.empty());

        assertThat(fileCheck()).isEqualTo(new CheckResult.Unknown());
    }

    @Test
    void shouldNotClaimTheFiledIssueAbsentWhenTheReadFails() {
        when(issues.findByMarker(PUBLIC, reportId.toString(), SINCE))
                .thenThrow(new ProductFeedbackIssues.Unknown("timeout", null));

        // RestoreChecks records every exception as Unknown.
        assertThatThrownBy(this::fileCheck).isInstanceOf(ProductFeedbackIssues.Unknown.class);
    }

    // TRANSFER_ISSUE

    @Test
    void shouldFindTheMovedIssueWhenTheTargetHoldsItsMarker() {
        when(issues.findByMarker(PRIVATE, reportId.toString(), SINCE)).thenReturn(Optional.of(ISSUE));

        assertThat(transferCheck())
                .isEqualTo(new CheckResult.Found(mapper.writeValueAsString(
                        new TransferIssueAdapter.Ref(ISSUE.number(), ISSUE.nodeId(), ISSUE.url(), PRIVATE))));
    }

    @Test
    void shouldProveTheMoveAbsentWhenTheTargetHoldsNoMarker() {
        assertThat(transferCheck()).isEqualTo(new CheckResult.Absent());
    }

    @Test
    void shouldNotClaimTheMoveAbsentWhenTheReadFails() {
        when(issues.findByMarker(PRIVATE, reportId.toString(), SINCE))
                .thenThrow(new ProductFeedbackIssues.Unknown("timeout", null));

        assertThatThrownBy(this::transferCheck).isInstanceOf(ProductFeedbackIssues.Unknown.class);
    }

    // PUBLISH_REPORT

    @Test
    void shouldLocateThePublishedIssueAndFreezeItsRecipientWhenTheFreezeWasLost() {
        var filing = filing();
        when(issues.findByMarker(eq(PUBLIC), eq(promotionMarker()), any())).thenReturn(Optional.of(ISSUE));

        var result = publishCheck();
        assertThat(result)
                .isEqualTo(new CheckResult.WithFollowUp(
                        new CheckResult.Located(), new FollowService.FoundRecipient(PUBLIC)));
        publishAdapter().apply(publishAction(), ((CheckResult.WithFollowUp) result).data());
        assertThat(filing.getPromotionRepositoryId()).isEqualTo(PUBLIC.id());
    }

    @Test
    void shouldLocateThePublishedIssueInTheFrozenRecipient() {
        var filing = filing();
        filing.setPromotionRepository(PUBLIC.fullName());
        filing.setPromotionRepositoryId(PUBLIC.id());
        filing.setPromotionInstallationId(PUBLIC.installationId());
        filing.setPromotionRepositoryNodeId(PUBLIC.nodeId());
        when(issues.findByMarker(eq(PUBLIC), eq(promotionMarker()), any())).thenReturn(Optional.of(ISSUE));

        assertThat(publishCheck()).isEqualTo(new CheckResult.Located());
    }

    @Test
    void shouldProveThePublicationAbsentWhenThePublicRepositoryHoldsNoMarker() {
        filing();

        assertThat(publishCheck()).isEqualTo(new CheckResult.Absent());
    }

    @Test
    void shouldProveNothingAboutThePublicationWhenThePublicRepositoryIsUnreachable() {
        filing();
        when(issues.repository(PUBLIC.fullName())).thenReturn(Optional.empty());

        assertThat(publishCheck()).isEqualTo(new CheckResult.Unknown());
    }

    // CLEANUP_ISSUE

    @Test
    void shouldLocateTheScrubbedIssueInThePrivateRepositoryWhenItMovedThere() {
        var row = cleanup(ISSUE.number());
        when(issues.findByMarker(PRIVATE, reportId.toString(), SINCE))
                .thenReturn(Optional.of(new ProductFeedbackIssues.Issue(3, "I_3", "u")));

        var result = cleanupCheck(row);
        assertThat(result)
                .isEqualTo(new CheckResult.WithFollowUp(
                        new CheckResult.Located(), new CleanupService.FoundIssue(PRIVATE, 3, "I_3", false)));
        cleanupAdapter().apply(cleanupAction(row), ((CheckResult.WithFollowUp) result).data());
        assertThat(row.getRepositoryId()).isEqualTo(PRIVATE.id());
        assertThat(row.getIssueNumber()).isEqualTo(3);
        assertThat(row.isPublicIssue()).isFalse();
    }

    @Test
    void shouldLocateTheIssueWhereTheRecordSaysWhenItHasNotMoved() {
        var row = cleanup(ISSUE.number());
        when(issues.findByMarker(any(), eq(reportId.toString()), eq(SINCE))).thenAnswer(read -> {
            Repository repository = read.getArgument(0);
            return repository.id() == PUBLIC.id() ? Optional.of(ISSUE) : Optional.empty();
        });

        assertThat(cleanupCheck(row))
                .isEqualTo(new CheckResult.WithFollowUp(
                        new CheckResult.Located(),
                        new CleanupService.FoundIssue(
                                new Repository(PUBLIC.id(), "", PUBLIC.fullName(), PUBLIC.installationId(), false),
                                ISSUE.number(),
                                ISSUE.nodeId(),
                                true)));
    }

    @Test
    void shouldProveTheScrubAbsentWhenNoIssueWasEverLocated() {
        assertThat(cleanupCheck(cleanup(null))).isEqualTo(new CheckResult.Absent());
    }

    @Test
    void shouldHandAKnownIssueToAMaintainerWhenItsMarkerIsGoneEverywhere() {
        assertThat(cleanupCheck(cleanup(ISSUE.number())))
                .isEqualTo(new CheckResult.Unprovable(CleanupService.MARKER_REMOVED));
    }

    @Test
    void shouldProveNothingAboutTheScrubWhenThePrivateRepositoryIsUnreachable() {
        when(issues.repository(PRIVATE.fullName())).thenReturn(Optional.empty());

        assertThat(cleanupCheck(cleanup(ISSUE.number()))).isEqualTo(new CheckResult.Unknown());
    }

    @Test
    void shouldRepeatAPrivateScrubWithoutAReadWhenItsIssueIsKnown() {
        var row = cleanup(ISSUE.number());
        row.setPublicIssue(false);

        assertThat(cleanupCheck(row)).isEqualTo(new CheckResult.Located());
        verifyNoInteractions(issues);
    }

    private CheckResult fileCheck() {
        var adapter = new FileIssueAdapter(issues, mock(FilingService.class), destinations, mapper);
        var payload = new FileIssueAdapter.Payload(reportId, 1, PUBLIC, SINCE, null);
        return adapter.check(action(ActionKind.FILE_ISSUE, "file_issue:" + reportId + ":1", payload));
    }

    private String fileRef(@Nullable Repository movedTo) {
        return mapper.writeValueAsString(
                new FileIssueAdapter.Ref(ISSUE.number(), ISSUE.nodeId(), ISSUE.url(), movedTo));
    }

    private CheckResult transferCheck() {
        var adapter = new TransferIssueAdapter(
                issues,
                updates,
                filings,
                mock(ProductFeedbackRepository.class),
                mock(ApplicationEventPublisher.class),
                mapper,
                Clock.systemUTC());
        var payload = new TransferIssueAdapter.Payload(
                reportId, 5, reportId.toString(), SINCE, PRIVATE, ISSUE.number(), ISSUE.nodeId(), ISSUE.url(), SINCE);
        return adapter.check(action(ActionKind.TRANSFER_ISSUE, "transfer_issue:" + reportId + ":I_7:1", payload));
    }

    private ProductFeedbackFiling filing() {
        var filing = new ProductFeedbackFiling(reportId, FilingState.FILED, true, SINCE);
        filing.setPublishRequestedAt(SINCE);
        when(filings.findById(reportId)).thenReturn(Optional.of(filing));
        when(filings.lock(reportId)).thenReturn(Optional.of(filing));
        return filing;
    }

    private String promotionMarker() {
        return IssueRenderer.promotionMarker(reportId).toString();
    }

    private PublishReportAdapter publishAdapter() {
        var follow = new FollowService(
                filings,
                mock(ProductFeedbackRepository.class),
                destinations,
                issues,
                updates,
                mock(RoutingService.class),
                mock(ProductFeedbackConsentRepository.class),
                mock(ApplicationEventPublisher.class),
                transactions,
                mock(ProductFeedbackMeters.class),
                mock(FileIssueQueue.class),
                Clock.systemUTC());
        return new PublishReportAdapter(follow, mapper);
    }

    private ActionCheck publishAction() {
        return action(
                ActionKind.PUBLISH_REPORT,
                "publish_report:" + reportId + ":" + SINCE.toEpochMilli(),
                new PublishReportAdapter.Payload(reportId));
    }

    private CheckResult publishCheck() {
        return publishAdapter().check(publishAction());
    }

    private ProductFeedbackCleanup cleanup(@Nullable Long number) {
        var row = new ProductFeedbackCleanup(
                PUBLIC.fullName(), PUBLIC.id(), PUBLIC.installationId(), reportId, number, true, SINCE, Instant.now());
        when(cleanups.findById(row.getId())).thenReturn(Optional.of(row));
        return row;
    }

    private CleanupIssueAdapter cleanupAdapter() {
        var service = new CleanupService(
                cleanups,
                destinations,
                issues,
                updates,
                transactions,
                mock(ProductFeedbackMeters.class),
                mock(ApplicationEventPublisher.class),
                mock(ProductFeedbackAudit.class),
                Clock.systemUTC());
        return new CleanupIssueAdapter(service, mapper);
    }

    private ActionCheck cleanupAction(ProductFeedbackCleanup row) {
        return action(ActionKind.CLEANUP_ISSUE, "cleanup:" + row.getId(), new CleanupIssueAdapter.Payload(row.getId()));
    }

    private CheckResult cleanupCheck(ProductFeedbackCleanup row) {
        return cleanupAdapter().check(cleanupAction(row));
    }

    private ActionCheck action(ActionKind kind, String key, Object payload) {
        return new ActionCheck(
                UUID.randomUUID(), null, kind, key, key, mapper.valueToTree(payload), null, null, Instant.now());
    }
}
