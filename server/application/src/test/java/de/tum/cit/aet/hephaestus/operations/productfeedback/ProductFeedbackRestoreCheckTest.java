package de.tum.cit.aet.hephaestus.operations.productfeedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionCheck;
import de.tum.cit.aet.hephaestus.delivery.action.ActionEnded;
import de.tum.cit.aet.hephaestus.delivery.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.action.ActionState;
import de.tum.cit.aet.hephaestus.delivery.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.delivery.action.CheckResult;
import de.tum.cit.aet.hephaestus.delivery.action.Wanted;
import de.tum.cit.aet.hephaestus.delivery.spi.ProductFeedbackIssueUpdates;
import de.tum.cit.aet.hephaestus.delivery.spi.ProductFeedbackIssues;
import de.tum.cit.aet.hephaestus.delivery.spi.ProductFeedbackIssues.Repository;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.ArgumentMatcher;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/** The restore check of each product-feedback kind reads GitHub back and writes nothing there. */
@Tag("unit")
class ProductFeedbackRestoreCheckTest {
    private static final Repository PUBLIC = new Repository(1, "R_pub", "org/public", 9, false);
    private static final Repository PRIVATE = new Repository(2, "R_priv", "org/private", 9, true);

    /** Another private repository that took the name of the private destination. */
    private static final Repository NAME_TAKEN = new Repository(77, "R_other", "org/private", 9, true);

    private static final ProductFeedbackIssues.Issue ISSUE =
            new ProductFeedbackIssues.Issue(7, "I_7", "https://github.com/org/public/issues/7");
    private static final Instant SINCE = Instant.parse("2026-12-01T10:00:00Z");
    /** A {@code /publish} that the follow-up reads again after a restore, long after the report was filed. */
    private static final Instant COMMAND = SINCE.plus(Duration.ofDays(3));

    /** An issue in the private destination that the filing does not know: a restore lost its move there. */
    private static final ProductFeedbackIssues.Issue MOVED_ISSUE =
            new ProductFeedbackIssues.Issue(9, "I_9", "https://github.com/org/private/issues/9");

    private static final ProductFeedbackIssues.Issue PRIVATE_ISSUE =
            new ProductFeedbackIssues.Issue(4, "I_4", "https://github.com/org/private/issues/4");

    /** The report's first private issue, which a publication closes and leaves with the report's marker. */
    private static final ProductFeedbackIssues.Issue ORIGINAL_ISSUE =
            new ProductFeedbackIssues.Issue(3, "I_3", "https://github.com/org/private/issues/3");

    /** A second publication's issue after its move to the private repository. */
    private static final ProductFeedbackIssues.Issue MOVED_AGAIN =
            new ProductFeedbackIssues.Issue(11, "I_11", "https://github.com/org/private/issues/11");

    private static final CheckResult UNCONFIRMED =
            new CheckResult.Unprovable(ActionStopReason.WRITE_UNCONFIRMED.name());

    /** The second attempt found nothing: the third looks again, and none writes. */
    private static final ActionResult LOOKS_AGAIN = new ActionResult.Reread(ActionExecutor.backoff(2));

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final UUID reportId = UUID.randomUUID();
    private final ProductFeedbackIssues issues = mock(ProductFeedbackIssues.class);
    private final ProductFeedbackIssueUpdates updates = mock(ProductFeedbackIssueUpdates.class);
    private final DestinationSettings destinations = mock(DestinationSettings.class);
    private final ProductFeedbackFilingRepository filings = mock(ProductFeedbackFilingRepository.class);
    private final ProductFeedbackCleanupRepository cleanups = mock(ProductFeedbackCleanupRepository.class);
    private final ProductFeedbackRepository feedback = mock(ProductFeedbackRepository.class);
    private final RoutingService routing = mock(RoutingService.class);
    private final ProductFeedbackConsentRepository consents = mock(ProductFeedbackConsentRepository.class);
    private final TransactionTemplate transactions = new TransactionTemplate(mock(PlatformTransactionManager.class));
    private final ProductFeedbackDestination destination = new ProductFeedbackDestination();
    private final CleanupRecords records =
            new CleanupRecords(filings, cleanups, destinations, mock(FileIssueQueue.class), Clock.systemUTC());

    @BeforeEach
    void configureDestinations() {
        destination.setPublicRepository(PUBLIC.fullName());
        destination.setPrivateRepository(PRIVATE.fullName(), PRIVATE.id());
        when(destinations.current()).thenReturn(destination);
        when(issues.repository(PUBLIC.fullName())).thenReturn(Optional.of(PUBLIC));
        when(issues.repository(PRIVATE.fullName())).thenReturn(Optional.of(PRIVATE));
    }

    /** The app cannot reach the private repository, or its name leads to one with another ID. */
    static Stream<Optional<Repository>> answersWithoutThePrivateRepository() {
        return Stream.of(Optional.empty(), Optional.of(NAME_TAKEN));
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
    void shouldNotClaimTheFiledIssueAbsentWhenAnAttemptMayHaveCreatedIt() {
        var adapter = new FileIssueAdapter(issues, mock(FilingService.class), destinations, mapper);

        assertThat(adapter.check(mayHaveWritten(fileAction()))).isEqualTo(UNCONFIRMED);
    }

    @Test
    void shouldNotFileAgainWhileTheIssueOfALostAnswerIsNotFound() {
        assertThat(file(true)).isEqualTo(LOOKS_AGAIN);
        verify(issues, never()).create(any(), anyString(), anyString(), any());
    }

    @Test
    void shouldTakeTheFiledIssueWhenALaterAttemptHasNoMark() {
        when(issues.findByMarker(PUBLIC, reportId.toString(), SINCE)).thenReturn(Optional.of(ISSUE));

        assertThat(file(false)).isEqualTo(new ActionResult.Done(fileRef(null)));
        verify(issues, never()).create(any(), anyString(), anyString(), any());
    }

    /** An earlier attempt, or an earlier request of the reporter, moved the issue and did not learn of it. */
    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void shouldTakeTheMovedIssueInsteadOfMovingIt(int attempt) {
        when(issues.findByMarker(PRIVATE, reportId.toString(), SINCE)).thenReturn(Optional.of(MOVED_ISSUE));

        assertThat(transferAdapter().execute(attempt(ActionKind.TRANSFER_ISSUE, transferPayload(), attempt, false)))
                .isEqualTo(new ActionResult.Done(moveRef(MOVED_ISSUE)));
        verify(updates, never()).transfer(any(), any());
    }

    /** After an unclear move, GitHub refuses the next one also because the issue already left. */
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldLookAgainForTheMovedIssueWhenGitHubRefusesAMoveAfterAnUnclearOne(boolean writeStarted) {
        when(updates.transfer(any(), any())).thenThrow(new ProductFeedbackIssues.Refused("no"));

        assertThat(transferAdapter().execute(attempt(ActionKind.TRANSFER_ISSUE, transferPayload(), writeStarted)))
                .isEqualTo(writeStarted ? LOOKS_AGAIN : new ActionResult.Failed(ActionStopReason.REJECTED));
    }

    @ParameterizedTest
    @MethodSource("answersWithoutThePrivateRepository")
    void shouldProveNothingAboutTheFiledIssueWhenThePrivateRepositoryIsUnreachable(Optional<Repository> answer) {
        when(issues.repository(PRIVATE.fullName())).thenReturn(answer);

        assertThat(fileCheck()).isEqualTo(new CheckResult.Unknown());
        verify(issues, never()).findByMarker(eq(NAME_TAKEN), anyString(), any());
    }

    @Test
    void shouldNotClaimTheFiledIssueAbsentWhenTheReadFails() {
        when(issues.findByMarker(PUBLIC, reportId.toString(), SINCE))
                .thenThrow(new ProductFeedbackIssues.Unknown("timeout", null));

        // RestoreChecks records every exception as Unknown.
        assertThatThrownBy(this::fileCheck).isInstanceOf(ProductFeedbackIssues.Unknown.class);
    }

    @Test
    void shouldFileTheReportPrivateWhereAFoundIssueMovedTo() {
        var filing = new ProductFeedbackFiling(reportId, FilingState.FILING, true, SINCE);
        filing.setRoute(FilingRoute.PUBLIC);
        filing.setRepository(PUBLIC.fullName());
        filing.setRepositoryId(PUBLIC.id());
        filing.setRepositoryNodeId(PUBLIC.nodeId());
        filing.setInstallationId(PUBLIC.installationId());
        when(filings.lock(reportId)).thenReturn(Optional.of(filing));
        report();
        var filingService = new FilingService(
                filings,
                feedback,
                destinations,
                issues,
                routing,
                consents,
                mock(ApplicationEventPublisher.class),
                transactions,
                mock(ProductFeedbackMeters.class),
                mock(AuditLog.class),
                mock(FileIssueQueue.class),
                Clock.systemUTC());
        var adapter = new FileIssueAdapter(issues, filingService, destinations, mapper);

        adapter.ended(new ActionEnded(
                UUID.randomUUID(),
                null,
                ActionKind.FILE_ISSUE,
                "file_issue:" + reportId + ":" + filing.getAttempt(),
                Wanted.PRESENT,
                ActionState.DONE,
                ActionStopReason.COMPLETED,
                fileRef(PRIVATE),
                null,
                true));

        assertThat(filing.getState()).isEqualTo(FilingState.FILED);
        assertThat(filing.getRoute()).isEqualTo(FilingRoute.PRIVATE);
        assertThat(filing.getReason()).isEqualTo(FilingReason.OPTED_OUT);
        assertThat(filing.isAllowPublic()).isFalse();
        assertThat(filing.getRepository()).isEqualTo(PRIVATE.fullName());
        assertThat(filing.getRepositoryId()).isEqualTo(PRIVATE.id());
        assertThat(filing.getRepositoryNodeId()).isEqualTo(PRIVATE.nodeId());
        assertThat(filing.getIssueNumber()).isEqualTo(ISSUE.number());
    }

    // TRANSFER_ISSUE

    @Test
    void shouldFindTheMovedIssueWhenTheTargetHoldsItsMarker() {
        when(issues.findByMarker(PRIVATE, reportId.toString(), SINCE)).thenReturn(Optional.of(ISSUE));

        assertThat(transferCheck()).isEqualTo(new CheckResult.Found(moveRef(ISSUE)));
    }

    @Test
    void shouldReadAPublishedIssuesMoveBackByTheMarkerOfItsOwnPublication() {
        var filing = publishedTwice();
        // Every other marker of the report finds a stale issue: the closed private one or the first publication's copy.
        staleIssuesInThePrivateRepository(filing);
        var payload = movePayload(filing);
        assertThat(payload.marker()).isEqualTo(promotionMarker(MOVED_ISSUE));
        when(issues.findByMarker(PRIVATE, promotionMarker(MOVED_ISSUE), SINCE)).thenReturn(Optional.of(MOVED_AGAIN));

        assertThat(transferAdapter().check(transferAction(payload)))
                .isEqualTo(new CheckResult.Found(moveRef(MOVED_AGAIN)));
    }

    @Test
    void shouldNotTakeTheFirstPublicationsMovedCopyForTheMoveOfASecondPublication() {
        var filing = publishedTwice();
        staleIssuesInThePrivateRepository(filing);
        var payload = movePayload(filing);

        assertThat(transferAdapter().check(transferAction(payload))).isEqualTo(new CheckResult.Absent());
    }

    @Test
    void shouldMoveASecondPublicationWhenALookFindsOnlyTheFirstPublicationsMovedCopy() {
        var filing = publishedTwice();
        staleIssuesInThePrivateRepository(filing);
        var payload = movePayload(filing);
        when(updates.transfer(any(), eq(PRIVATE))).thenReturn(MOVED_AGAIN);

        // The first attempt's answer was unclear, and one issue cannot become two by a move.
        assertThat(transferAdapter().execute(attempt(ActionKind.TRANSFER_ISSUE, payload, true)))
                .isEqualTo(new ActionResult.Done(moveRef(MOVED_AGAIN)));
        verify(updates).transfer(argThat(issue -> issue.nodeId().equals(ISSUE.nodeId())), eq(PRIVATE));
    }

    @Test
    void shouldNotTakeAnEarlierPublicationWhenAMoveAskedBeforeThisReleaseRetries() {
        // An earlier publication that the reporter made private carries the earlier marker too.
        when(issues.findByMarker(PRIVATE, earlierMarker(), SINCE)).thenReturn(Optional.of(MOVED_ISSUE));
        var payload = new TransferIssueAdapter.Payload(
                reportId, 5, earlierMarker(), SINCE, PRIVATE, ISSUE.number(), ISSUE.nodeId(), ISSUE.url(), SINCE);
        when(updates.transfer(any(), eq(PRIVATE))).thenReturn(MOVED_AGAIN);

        assertThat(transferAdapter().execute(attempt(ActionKind.TRANSFER_ISSUE, payload, true)))
                .isEqualTo(new ActionResult.Done(moveRef(MOVED_AGAIN)));
        assertThat(transferAdapter().check(transferAction(payload))).isEqualTo(UNCONFIRMED);
        verify(issues, never()).findByMarker(any(), anyString(), any());
    }

    /** The attempt after the lift sends the move, which cannot make a second issue. */
    @Test
    void shouldProveTheMoveAbsentWhenTheTargetHoldsNoMarker() {
        assertThat(transferCheck()).isEqualTo(new CheckResult.Absent());
        assertThat(transferAdapter().check(mayHaveWritten(transferAction(transferPayload()))))
                .as("an attempt before the restore may have moved it")
                .isEqualTo(new CheckResult.Absent());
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
        when(issues.findByMarker(eq(PUBLIC), eq(promotionMarker(PRIVATE_ISSUE)), any()))
                .thenReturn(Optional.of(ISSUE));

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
        when(issues.findByMarker(eq(PUBLIC), eq(promotionMarker(PRIVATE_ISSUE)), any()))
                .thenReturn(Optional.of(ISSUE));

        assertThat(publishCheck()).isEqualTo(new CheckResult.Located());
    }

    @Test
    void shouldProveThePublicationAbsentWhenThePublicRepositoryHoldsNoMarker() {
        filing();

        assertThat(publishCheck()).isEqualTo(new CheckResult.Absent());
    }

    @Test
    void shouldNotClaimThePublicationAbsentWhenAnAttemptMayHaveCreatedItInTheFrozenRecipient() {
        frozen(filing());

        assertThat(publishAdapter().check(mayHaveWritten(publishAction()))).isEqualTo(UNCONFIRMED);
    }

    @Test
    void shouldProveThePublicationAbsentWhenOnlyARefusalsCommentMayHaveBeenWritten() {
        filing();

        assertThat(publishAdapter().check(mayHaveWritten(publishAction()))).isEqualTo(new CheckResult.Absent());
    }

    @Test
    void shouldLocateAPublicReportWhoseCommandIsStillOpenWithoutARead() {
        publicWithOpenCommand();

        assertThat(publishCheck()).isEqualTo(new CheckResult.Located());
        verify(issues, never()).findByMarker(any(), anyString(), any());
    }

    @Test
    void shouldProveNothingAboutThePublicationWhenThePublicRepositoryIsUnreachable() {
        filing();
        when(issues.repository(PUBLIC.fullName())).thenReturn(Optional.empty());

        assertThat(publishCheck()).isEqualTo(new CheckResult.Unknown());
    }

    @Test
    void shouldLocateAPublicationThatTheReporterMadePrivateAgain() {
        filing();
        when(issues.findByMarker(eq(PRIVATE), eq(promotionMarker(PRIVATE_ISSUE)), any()))
                .thenReturn(Optional.of(PRIVATE_ISSUE));

        assertThat(publishCheck()).isEqualTo(new CheckResult.Located());
    }

    @Test
    void shouldLookForAPublicationFromTheFirstAttemptWhenTheCommandCameLater() {
        var filing = filing();
        filing.setFirstAttemptAt(SINCE);
        when(issues.findByMarker(PUBLIC, promotionMarker(PRIVATE_ISSUE), SINCE)).thenReturn(Optional.of(ISSUE));

        assertThat(publishCheck(COMMAND))
                .isEqualTo(new CheckResult.WithFollowUp(
                        new CheckResult.Located(), new FollowService.FoundRecipient(PUBLIC)));
    }

    @Test
    void shouldNotTakeTheFilingsOwnIssueForAPublicationMadePrivate() {
        var filing = filing();
        publishedBefore(filing);
        when(issues.findByMarker(eq(PRIVATE), eq(promotionMarker(ORIGINAL_ISSUE)), any()))
                .thenReturn(Optional.of(PRIVATE_ISSUE));

        assertThat(publishCheck()).isEqualTo(new CheckResult.Absent());
        verify(issues).findByMarker(eq(PRIVATE), eq(promotionMarker(PRIVATE_ISSUE)), any());
    }

    @Test
    void shouldNotClaimThePublicationAbsentWhenTheReadFails() {
        filing();
        when(issues.findByMarker(eq(PRIVATE), eq(promotionMarker(PRIVATE_ISSUE)), any()))
                .thenThrow(new ProductFeedbackIssues.Unknown("timeout", null));

        assertThatThrownBy(this::publishCheck).isInstanceOf(ProductFeedbackIssues.Unknown.class);
    }

    @Test
    void shouldLeaveACommandWithoutAReportToItsAttempt() {
        assertThat(publishCheck()).isEqualTo(new CheckResult.Absent());
    }

    // PUBLISH_REPORT attempts after a restore

    @Test
    void shouldRecordTheEarlierPublicIssueWhenARepeatedCommandFindsIt() {
        var filing = publishable();
        // Found only from the filing's first attempt on, not from the repeated command's date.
        when(issues.findByMarker(PUBLIC, promotionMarker(PRIVATE_ISSUE), SINCE)).thenReturn(Optional.of(ISSUE));

        assertThat(publish()).isEqualTo(new ActionResult.Done(ISSUE.url()));
        verify(issues, never()).create(any(), anyString(), anyString(), any());
        assertThat(filing.getRoute()).isEqualTo(FilingRoute.PUBLIC);
        assertThat(filing.getRepositoryId()).isEqualTo(PUBLIC.id());
        assertThat(filing.getIssueNumber()).isEqualTo(ISSUE.number());
        assertThat(filing.getPredecessorIssueNumber()).isEqualTo(PRIVATE_ISSUE.number());
    }

    @Test
    void shouldLinkALostMoveToPrivateAndRefuseWhenTheReporterDoesNotAllowPublic() {
        var filing = publishable();
        filing.setAllowPublic(false);
        when(issues.findByMarker(PRIVATE, promotionMarker(PRIVATE_ISSUE), SINCE))
                .thenReturn(Optional.of(MOVED_ISSUE));

        assertThat(publish()).isEqualTo(new ActionResult.Done(null));
        verify(issues, never()).create(any(), anyString(), anyString(), any());
        // On the issue that the command was given on.
        verify(updates).comment(eq(PRIVATE), eq(PRIVATE_ISSUE.number()), contains("did not allow public"));
        assertThat(filing.getRoute()).isEqualTo(FilingRoute.PRIVATE);
        assertThat(filing.getIssueNodeId()).isEqualTo(MOVED_ISSUE.nodeId());
        assertThat(filing.getIssueNumber()).isEqualTo(MOVED_ISSUE.number());
        assertThat(filing.getPredecessorIssueNodeId()).isEqualTo(PRIVATE_ISSUE.nodeId());
        assertThat(filing.getPublishRequestedBy()).isNull();
    }

    @Test
    void shouldKeepAReportPrivateWhenARestoreLostItsPublicationAndTheReportersMoveToPrivate() {
        // The restored filing allows public. In the lost interval, a /publish created a public issue from the private
        // issue, and the reporter then made it private, which withdrew public.
        var filing = publishable();
        filing.setLastCommentId(500L);
        filing.setIssueTitle("The private issue's title");
        filing.setIssueText("The private issue's text");
        when(issues.findByMarker(PRIVATE, promotionMarker(PRIVATE_ISSUE), SINCE))
                .thenReturn(Optional.of(MOVED_ISSUE));

        assertThat(publish()).isEqualTo(new ActionResult.Done(null));
        // A publication of the linked issue that the restore also lost would be recorded.
        verify(issues).findByMarker(PUBLIC, promotionMarker(MOVED_ISSUE), SINCE);
        verify(issues, never()).create(any(), anyString(), anyString(), any());
        verify(updates).comment(eq(PRIVATE), eq(MOVED_ISSUE.number()), contains("did not allow public"));
        assertThat(filing.getRoute()).isEqualTo(FilingRoute.PRIVATE);
        assertThat(filing.isAllowPublic()).isFalse();
        assertThat(filing.getReason()).isEqualTo(FilingReason.OPTED_OUT);
        assertThat(filing.getIssueNodeId()).isEqualTo(MOVED_ISSUE.nodeId());
        assertThat(filing.getPredecessorIssueNodeId()).isEqualTo(PRIVATE_ISSUE.nodeId());
        assertThat(filing.getLastCommentId())
                .as("the follow-up reads the linked issue from its start")
                .isNull();
        assertThat(filing.getIssueTitle()).isNull();
        assertThat(filing.getIssueText()).isNull();

        // The follow-up reads the old command again: it still publishes nothing.
        filing.setPublishRequestedBy("maintainer");
        filing.setPublishRequestedAt(COMMAND);
        assertThat(publish()).isEqualTo(new ActionResult.Done(null));
        verify(issues, never()).create(any(), anyString(), anyString(), any());
        assertThat(filing.getRoute()).isEqualTo(FilingRoute.PRIVATE);
    }

    @Test
    void shouldRecordAPublicationOfTheLinkedIssueThatTheRestoreAlsoLost() {
        var filing = publishable();
        when(issues.findByMarker(PRIVATE, promotionMarker(PRIVATE_ISSUE), SINCE))
                .thenReturn(Optional.of(MOVED_ISSUE));
        // The reporter allowed public again, and a second /publish published the moved issue.
        when(issues.findByMarker(PUBLIC, promotionMarker(MOVED_ISSUE), SINCE)).thenReturn(Optional.of(ISSUE));

        assertThat(publish()).isEqualTo(new ActionResult.Done(ISSUE.url()));
        verify(issues, never()).create(any(), anyString(), anyString(), any());
        assertThat(filing.getRoute()).isEqualTo(FilingRoute.PUBLIC);
        assertThat(filing.getIssueNumber()).isEqualTo(ISSUE.number());
        assertThat(filing.getPredecessorIssueNodeId()).isEqualTo(MOVED_ISSUE.nodeId());
    }

    // PUBLISH_REPORT attempts across the upgrade

    @Test
    void shouldRecordThePublicIssueThatACommandCreatedBeforeThisReleaseUnderTheEarlierMarker() {
        var filing = publishable();
        frozen(filing);
        when(issues.findByMarker(PUBLIC, earlierMarker(), SINCE)).thenReturn(Optional.of(ISSUE));

        assertThat(publish()).isEqualTo(new ActionResult.Done(ISSUE.url()));
        verify(issues, never()).create(any(), anyString(), anyString(), any());
        verify(updates).comment(eq(PRIVATE), eq(PRIVATE_ISSUE.number()), contains("Published as org/public#7"));
        verify(updates).close(PRIVATE, PRIVATE_ISSUE.number(), "completed");
        assertThat(filing.getRoute()).isEqualTo(FilingRoute.PUBLIC);
        assertThat(filing.getIssueNumber()).isEqualTo(ISSUE.number());
        assertThat(filing.getPredecessorIssueNodeId()).isEqualTo(PRIVATE_ISSUE.nodeId());
    }

    @Test
    void shouldNeverReadTheEarlierMarkerInThePrivateDestination() {
        var filing = publishable();
        // An earlier publication that the reporter made private keeps the earlier marker there.
        when(issues.findByMarker(PRIVATE, earlierMarker(), SINCE)).thenReturn(Optional.of(MOVED_ISSUE));
        when(issues.create(eq(PUBLIC), anyString(), anyString(), any())).thenReturn(ISSUE);

        assertThat(publish()).isEqualTo(new ActionResult.Done(ISSUE.url()));
        verify(issues, never()).findByMarker(eq(PRIVATE), eq(earlierMarker()), any());
        assertThat(filing.getPredecessorIssueNodeId()).isEqualTo(PRIVATE_ISSUE.nodeId());
    }

    @Test
    void shouldLocateAPublicationUnderTheEarlierMarkerInTheFrozenRecipient() {
        frozen(filing());
        when(issues.findByMarker(eq(PUBLIC), eq(earlierMarker()), any())).thenReturn(Optional.of(ISSUE));

        assertThat(publishCheck()).isEqualTo(new CheckResult.Located());
    }

    @Test
    void shouldPublishAnIssueThatTheReporterMadePrivateAndAllowedPublicAgainUnderAFreshMarker() {
        var filing = publishable();
        publishedBefore(filing);
        // The filing's own issue still carries the marker of its first publication.
        when(issues.findByMarker(PRIVATE, promotionMarker(ORIGINAL_ISSUE), SINCE))
                .thenReturn(Optional.of(PRIVATE_ISSUE));
        when(issues.create(eq(PUBLIC), anyString(), anyString(), any())).thenReturn(ISSUE);

        assertThat(publish()).isEqualTo(new ActionResult.Done(ISSUE.url()));
        verify(issues).findByMarker(PRIVATE, promotionMarker(PRIVATE_ISSUE), SINCE);
        verify(issues).create(eq(PUBLIC), anyString(), contains(promotionMarker(PRIVATE_ISSUE)), any());
        verify(issues, never()).findByMarker(any(), eq(promotionMarker(ORIGINAL_ISSUE)), any());
        verify(updates, never()).comment(any(), anyLong(), contains("did not allow public"));
        assertThat(filing.getRoute()).isEqualTo(FilingRoute.PUBLIC);
        assertThat(filing.getPredecessorIssueNodeId()).isEqualTo(PRIVATE_ISSUE.nodeId());
    }

    @Test
    void shouldCreateThePublicIssueOnlyAfterBothRepositoriesShowNone() {
        publishable();
        when(issues.create(eq(PUBLIC), anyString(), anyString(), any())).thenReturn(ISSUE);

        assertThat(publish()).isEqualTo(new ActionResult.Done(ISSUE.url()));
        var order = inOrder(issues);
        order.verify(issues).findByMarker(PUBLIC, promotionMarker(PRIVATE_ISSUE), SINCE);
        order.verify(issues).findByMarker(PRIVATE, promotionMarker(PRIVATE_ISSUE), SINCE);
        order.verify(issues).create(eq(PUBLIC), anyString(), anyString(), any());
    }

    @Test
    void shouldNotCreateThePublicIssueWhenTheReadFails() {
        publishable();
        when(issues.findByMarker(PUBLIC, promotionMarker(PRIVATE_ISSUE), SINCE))
                .thenThrow(new ProductFeedbackIssues.Unknown("timeout", null));

        assertThat(publish()).isInstanceOf(ActionResult.Retry.class);
        verify(issues, never()).create(any(), anyString(), anyString(), any());
    }

    @Test
    void shouldPlanAgainWhenAnAdminChangesThePublicDestinationDuringItsRead() {
        var filing = publishable();
        when(issues.repository(PUBLIC.fullName())).thenAnswer(read -> {
            destination.setPublicRepository("org/other");
            return Optional.of(PUBLIC);
        });

        assertThat(publish()).isInstanceOf(ActionResult.Retry.class);
        verify(issues, never()).create(any(), anyString(), anyString(), any());
        verify(updates, never()).comment(any(), anyLong(), anyString());
        assertThat(filing.promotionRecipient()).isNull();
        assertThat(filing.getPublishRequestedBy()).isEqualTo("maintainer");
    }

    @ParameterizedTest
    @MethodSource("answersWithoutThePrivateRepository")
    void shouldNotCreateThePublicIssueWhenThePrivateRepositoryIsUnreachable(Optional<Repository> answer) {
        publishable();
        when(issues.repository(PRIVATE.fullName())).thenReturn(answer);

        assertThat(publish()).isInstanceOf(ActionResult.Retry.class);
        verify(issues, never()).create(any(), anyString(), anyString(), any());
        verify(updates, never()).comment(any(), anyLong(), anyString());
        verify(issues, never()).findByMarker(eq(NAME_TAKEN), anyString(), any());
    }

    @Test
    void shouldSayThatTheReportCannotBePublishedNowWhenThePrivateRepositoryStaysUnreachable() {
        var filing = publishable();
        when(issues.repository(PRIVATE.fullName())).thenReturn(Optional.empty());

        assertThat(publish(PublishReportAdapter.MAX_ATTEMPTS)).isEqualTo(new ActionResult.Done(null));
        verify(issues, never()).create(any(), anyString(), anyString(), any());
        verify(updates)
                .comment(
                        eq(PRIVATE),
                        eq(PRIVATE_ISSUE.number()),
                        contains("cannot be published now: the private repository is unreachable"));
        assertThat(filing.getPublishRequestedBy()).isNull();
    }

    @Test
    void shouldPostARefusalAtOnceWhenThePrivateRepositoryIsUnreachable() {
        var filing = publishable();
        filing.setAllowPublic(false);
        when(issues.repository(PRIVATE.fullName())).thenReturn(Optional.empty());

        assertThat(publish()).isEqualTo(new ActionResult.Done(null));
        verify(updates).comment(eq(PRIVATE), eq(PRIVATE_ISSUE.number()), contains("did not allow public"));
    }

    // PUBLISH_REPORT attempts after an unclear one

    @Test
    void shouldNotPublishAgainWhileTheIssueOfALostAnswerIsNotFound() {
        var filing = publishable();
        frozen(filing);

        assertThat(publish(2, true)).isEqualTo(LOOKS_AGAIN);
        verify(issues).findByMarker(PUBLIC, promotionMarker(PRIVATE_ISSUE), SINCE);
        verify(issues, never()).create(any(), anyString(), anyString(), any());
        verify(updates, never()).comment(any(), anyLong(), anyString());
        assertThat(filing.getPublishRequestedBy()).isEqualTo("maintainer");
    }

    @Test
    void shouldNotRefuseACommandWhileItsPublicIssueMayExist() {
        var filing = publishable();
        frozen(filing);
        filing.setAllowPublic(false);

        assertThat(publish(2, true)).isEqualTo(LOOKS_AGAIN);
        verify(updates, never()).comment(any(), anyLong(), anyString());
    }

    @Test
    void shouldFinishARefusalWhoseCommentWasUnclear() {
        var filing = publishable();
        filing.setAllowPublic(false);

        assertThat(publish(2, true)).isEqualTo(new ActionResult.Done(null));
        verify(updates).comment(eq(PRIVATE), eq(PRIVATE_ISSUE.number()), contains("did not allow public"));
        assertThat(filing.getPublishRequestedBy()).isNull();
    }

    @Test
    void shouldForgetTheRecipientBeforeItCommentsARefusal() {
        var filing = publishable();
        frozen(filing);
        filing.setAllowPublic(false);
        doThrow(new ProductFeedbackIssues.Unknown("timeout", null))
                .when(updates)
                .comment(any(), anyLong(), anyString());

        assertThat(publish()).isInstanceOf(ActionResult.Reread.class);
        assertThat(filing.getPromotionRepositoryId())
                .as("the comment's mark is no sign of a public issue")
                .isNull();
    }

    @Test
    void shouldKeepTheRecipientOfARefusalWhenTheAttemptLostItsLease() {
        var filing = publishable();
        frozen(filing);
        filing.setAllowPublic(false);

        assertThat(publish(1, false, proof -> false)).isEqualTo(new ActionResult.Abandoned());
        assertThat(filing.getPromotionRepositoryId()).isEqualTo(PUBLIC.id());
        verify(updates, never()).comment(any(), anyLong(), anyString());
    }

    @Test
    void shouldOnlyCommentAndCloseWhenTheReportIsAlreadyPublic() {
        var filing = publicWithOpenCommand();

        assertThat(publish(2, true)).isEqualTo(new ActionResult.Done(ISSUE.url()));
        verify(issues, never()).findByMarker(any(), anyString(), any());
        verify(issues, never()).create(any(), anyString(), anyString(), any());
        verify(updates)
                .comment(
                        argThat(repository -> repository.id() == PRIVATE.id()),
                        eq(ORIGINAL_ISSUE.number()),
                        contains("Published as org/public#7"));
        verify(updates)
                .close(
                        argThat(repository -> repository.id() == PRIVATE.id()),
                        eq(ORIGINAL_ISSUE.number()),
                        eq("completed"));
        assertThat(filing.getPublishRequestedBy()).isNull();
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
    void shouldHandARecordWithoutANumberToAMaintainerWhenNoRepositoryShowsItsIssue() {
        // The scrub may have run in the lost interval: it remembered the number, moved and edited the issue, and the
        // restore lost the number. No read can tell that from an issue that was never created.
        assertThat(cleanupCheck(cleanup(null))).isEqualTo(new CheckResult.Unprovable(CleanupService.MARKER_REMOVED));
    }

    @Test
    void shouldHandAPrivateRecordWithoutANumberToAMaintainerWhenItsRepositoryShowsNoIssue() {
        var row = cleanup(null);
        row.setPublicIssue(false);

        assertThat(cleanupCheck(row)).isEqualTo(new CheckResult.Unprovable(CleanupService.MARKER_REMOVED));
    }

    @Test
    void shouldNotClaimAnythingAboutTheScrubWhenTheReadFails() {
        when(issues.findByMarker(PRIVATE, reportId.toString(), SINCE))
                .thenThrow(new ProductFeedbackIssues.Unknown("timeout", null));

        assertThatThrownBy(() -> cleanupCheck(cleanup(null))).isInstanceOf(ProductFeedbackIssues.Unknown.class);
    }

    @Test
    void shouldNotLookForAMoveToARepositoryThatIsNotPrivate() {
        when(issues.repository(PRIVATE.fullName()))
                .thenReturn(Optional.of(new Repository(2, "R_priv", "org/private", 9, false)));

        assertThat(cleanupCheck(cleanup(ISSUE.number()))).isEqualTo(new CheckResult.Located());
        verify(issues, never()).findByMarker(any(), anyString(), any());
    }

    @Test
    void shouldLeaveAGoneRecordToItsAttempt() {
        var row = cleanup(null);
        when(cleanups.findById(row.getId())).thenReturn(Optional.empty());

        assertThat(cleanupCheck(row)).isEqualTo(new CheckResult.Absent());
    }

    @Test
    void shouldHandAKnownIssueToAMaintainerWhenItsMarkerIsGoneEverywhere() {
        assertThat(cleanupCheck(cleanup(ISSUE.number())))
                .isEqualTo(new CheckResult.Unprovable(CleanupService.MARKER_REMOVED));
    }

    @ParameterizedTest
    @MethodSource("answersWithoutThePrivateRepository")
    void shouldProveNothingAboutTheScrubWhenThePrivateRepositoryIsUnreachable(Optional<Repository> answer) {
        when(issues.repository(PRIVATE.fullName())).thenReturn(answer);

        assertThat(cleanupCheck(cleanup(ISSUE.number()))).isEqualTo(new CheckResult.Unknown());
        verify(issues, never()).findByMarker(eq(NAME_TAKEN), anyString(), any());
    }

    @Test
    void shouldLocateTheLivePublicIssueAfterARestoreNotTheReportsClosedPrivateIssue() {
        var filing = publishedOnce();
        staleIssuesInThePrivateRepository(filing);
        when(issues.findByMarker(argThat(public_()), eq(promotionMarker(ORIGINAL_ISSUE)), eq(SINCE)))
                .thenReturn(Optional.of(ISSUE));

        assertThat(cleanupCheck(publicRecord(erased(filing))))
                .isEqualTo(new CheckResult.WithFollowUp(new CheckResult.Located(), foundInPublic(ISSUE)));
    }

    @Test
    void shouldLocateTheSecondPublicationAfterARestoreNotTheFirstPublicationsMovedCopy() {
        var filing = publishedTwice();
        staleIssuesInThePrivateRepository(filing);
        when(issues.findByMarker(argThat(public_()), eq(promotionMarker(MOVED_ISSUE)), eq(SINCE)))
                .thenReturn(Optional.of(ISSUE));

        var records = erased(filing);
        assertThat(cleanupCheck(publicRecord(records)))
                .isEqualTo(new CheckResult.WithFollowUp(new CheckResult.Located(), foundInPublic(ISSUE)));
        // The first publication's moved copy has its own record, with its number: it needs no read.
        var copy =
                records.stream().filter(row -> !row.isPublicIssue()).findFirst().orElseThrow();
        assertThat(copy.getIssueNumber()).isEqualTo(MOVED_ISSUE.number());
        assertThat(cleanupCheck(copy)).isEqualTo(new CheckResult.Located());
    }

    @Test
    void shouldHandASecondPublicationToAMaintainerWhenOnlyTheReportsOtherIssuesCarryItsMarkers() {
        var filing = publishedTwice();
        staleIssuesInThePrivateRepository(filing);

        assertThat(cleanupCheck(publicRecord(erased(filing))))
                .isEqualTo(new CheckResult.Unprovable(CleanupService.MARKER_REMOVED));
    }

    @Test
    void shouldMoveAndScrubTheSecondPublicationWhenARetryFindsOnlyTheFirstPublicationsMovedCopy() {
        var filing = publishedTwice();
        staleIssuesInThePrivateRepository(filing);
        when(updates.transfer(new ProductFeedbackIssues.Issue(ISSUE.number(), ISSUE.nodeId(), ""), PRIVATE))
                .thenReturn(MOVED_AGAIN);
        var row = publicRecord(erased(filing));

        // The first attempt's move answered unclearly, so this one reads back before it writes.
        assertThat(cleanupService()
                        .clean(
                                attempt(ActionKind.CLEANUP_ISSUE, new CleanupIssueAdapter.Payload(row.getId()), true),
                                row.getId()))
                .isEqualTo(new ActionResult.Done(null));
        verify(updates).edit(PRIVATE, MOVED_AGAIN.number(), CleanupService.ERASED, CleanupService.ERASED + ".");
        verify(updates, never()).edit(any(), eq(MOVED_ISSUE.number()), anyString(), anyString());
        verify(updates, never()).edit(any(), eq(ORIGINAL_ISSUE.number()), anyString(), anyString());
        assertThat(row.getIssueNumber()).isEqualTo(MOVED_AGAIN.number());
    }

    @Test
    void shouldLocateThePublicIssueOfARecordKeptBeforeThisReleaseNotTheClosedPrivateIssue() {
        var row = keptBeforeThisRelease();
        // The report's closed private issue carries the report's marker, which the record kept.
        when(issues.findByMarker(PRIVATE, reportId.toString(), SINCE)).thenReturn(Optional.of(ORIGINAL_ISSUE));
        when(issues.findByMarker(argThat(public_()), eq(earlierMarker()), eq(SINCE)))
                .thenReturn(Optional.of(ISSUE));

        assertThat(cleanupCheck(row))
                .isEqualTo(new CheckResult.WithFollowUp(new CheckResult.Located(), foundInPublic(ISSUE)));
        verify(issues, never()).findByMarker(eq(PRIVATE), eq(earlierMarker()), any());
    }

    @Test
    void shouldHandAMovedIssueOfARecordKeptBeforeThisReleaseToAMaintainer() {
        var row = keptBeforeThisRelease();
        when(issues.findByMarker(PRIVATE, reportId.toString(), SINCE)).thenReturn(Optional.of(ORIGINAL_ISSUE));
        // The scrub moved the issue, which keeps the earlier marker in the private destination.
        when(issues.findByMarker(PRIVATE, earlierMarker(), SINCE)).thenReturn(Optional.of(MOVED_AGAIN));

        assertThat(cleanupCheck(row)).isEqualTo(new CheckResult.Unprovable(CleanupService.MARKER_REMOVED));
    }

    @Test
    void shouldMoveTheIssueOfARecordKeptBeforeThisReleaseAgainNotScrubTheClosedPrivateIssue() {
        var row = keptBeforeThisRelease();
        when(issues.findByMarker(PRIVATE, reportId.toString(), SINCE)).thenReturn(Optional.of(ORIGINAL_ISSUE));
        when(updates.transfer(new ProductFeedbackIssues.Issue(ISSUE.number(), ISSUE.nodeId(), ""), PRIVATE))
                .thenReturn(MOVED_AGAIN);

        // The first attempt's move answered unclearly, so this one reads back before it writes.
        assertThat(cleanupService()
                        .clean(
                                attempt(ActionKind.CLEANUP_ISSUE, new CleanupIssueAdapter.Payload(row.getId()), true),
                                row.getId()))
                .isEqualTo(new ActionResult.Done(null));
        verify(updates).edit(PRIVATE, MOVED_AGAIN.number(), CleanupService.ERASED, CleanupService.ERASED + ".");
        verify(updates, never()).edit(any(), eq(ORIGINAL_ISSUE.number()), anyString(), anyString());
    }

    @Test
    void shouldScrubAPublicIssueThatACommandCreatedBeforeThisReleaseWhenTheReporterIsErased() {
        // A /publish created the issue before the upgrade, and its action waited for a retry across it.
        var filing = publishable();
        frozen(filing);
        filing.setPublishRequestedAt(SINCE.plusSeconds(60));
        when(issues.findByMarker(argThat(public_()), eq(earlierMarker()), eq(SINCE)))
                .thenReturn(Optional.of(ISSUE));
        when(updates.transfer(new ProductFeedbackIssues.Issue(ISSUE.number(), ISSUE.nodeId(), ""), PRIVATE))
                .thenReturn(MOVED_AGAIN);

        var promotions = erased(filing).stream()
                .filter(ProductFeedbackCleanup::isPublicIssue)
                .toList();
        assertThat(promotions)
                .extracting(ProductFeedbackCleanup::getMarker)
                .containsExactlyInAnyOrder(
                        UUID.fromString(promotionMarker(PRIVATE_ISSUE)), UUID.fromString(earlierMarker()));
        for (var row : promotions)
            assertThat(cleanupService()
                            .clean(
                                    attempt(
                                            ActionKind.CLEANUP_ISSUE,
                                            new CleanupIssueAdapter.Payload(row.getId()),
                                            false),
                                    row.getId()))
                    .isEqualTo(new ActionResult.Done(null));

        verify(updates).edit(PRIVATE, MOVED_AGAIN.number(), CleanupService.ERASED, CleanupService.ERASED + ".");
        var scrubbed = promotions.stream()
                .filter(row -> row.getMarker().toString().equals(earlierMarker()))
                .findFirst()
                .orElseThrow();
        verify(cleanups, never()).deleteById(scrubbed.getId());
        assertThat(scrubbed.getManualStep()).isEqualTo(ProductFeedbackCleanup.ManualStep.EDIT_HISTORY);
        assertThat(scrubbed.getIssueNumber()).isEqualTo(MOVED_AGAIN.number());
    }

    @Test
    void shouldRepeatAPrivateScrubWithoutAReadWhenItsIssueIsKnown() {
        var row = cleanup(ISSUE.number());
        row.setPublicIssue(false);

        assertThat(cleanupCheck(row)).isEqualTo(new CheckResult.Located());
        verifyNoInteractions(issues);
    }

    // A publication that a restore lost

    @Test
    void shouldKeepPromotionRecordsInThePublicDestinationWhenARestoreLostThePublication() {
        var promotions = erased(filedPrivately()).stream()
                .filter(ProductFeedbackCleanup::isPublicIssue)
                .toList();

        assertThat(promotions)
                .extracting(ProductFeedbackCleanup::getMarker)
                .containsExactlyInAnyOrder(
                        UUID.fromString(promotionMarker(PRIVATE_ISSUE)), UUID.fromString(earlierMarker()));
        assertThat(promotions).allSatisfy(row -> {
            assertThat(row.getRepository()).isEqualTo(PUBLIC.fullName());
            assertThat(row.getRepositoryId()).isNull();
            assertThat(row.getInstallationId()).isNull();
            assertThat(row.getIssueNumber()).isNull();
            assertThat(row.getSince()).isEqualTo(SINCE);
        });
        // Erasure never reads GitHub.
        verifyNoInteractions(issues);
    }

    @Test
    void shouldKeepNoPromotionRecordForAPrivateIssueWithoutAPublicDestination() {
        destination.setPublicRepository(null);

        assertThat(erased(filedPrivately())).noneMatch(ProductFeedbackCleanup::isPublicIssue);
    }

    @Test
    void shouldResolveTheRepositoryThenMoveAndScrubAPublicationThatARestoreLost() {
        when(issues.findByMarker(PUBLIC, promotionMarker(PRIVATE_ISSUE), SINCE)).thenReturn(Optional.of(ISSUE));
        when(updates.transfer(new ProductFeedbackIssues.Issue(ISSUE.number(), ISSUE.nodeId(), ""), PRIVATE))
                .thenReturn(MOVED_AGAIN);
        var row = promotion(erased(filedPrivately()), promotionMarker(PRIVATE_ISSUE));

        assertThat(scrub(row)).isEqualTo(new ActionResult.Done(null));

        verify(updates).edit(PRIVATE, MOVED_AGAIN.number(), CleanupService.ERASED, CleanupService.ERASED + ".");
        verify(updates).close(PRIVATE, MOVED_AGAIN.number(), "not_planned");
        assertThat(row.getRepositoryId()).isEqualTo(PRIVATE.id());
        assertThat(row.getIssueNumber()).isEqualTo(MOVED_AGAIN.number());
        assertThat(row.getManualStep()).isEqualTo(ProductFeedbackCleanup.ManualStep.EDIT_HISTORY);
    }

    @Test
    void shouldEndAPromotionRecordWithoutAStepOnlyAfterItsResolvedRepositoryShowsNoIssue() {
        var row = promotion(erased(filedPrivately()), promotionMarker(PRIVATE_ISSUE));

        assertThat(scrub(row)).isEqualTo(new ActionResult.Done(null));

        verify(issues).findByMarker(PUBLIC, promotionMarker(PRIVATE_ISSUE), SINCE);
        verify(cleanups).deleteById(row.getId());
        verify(updates, never()).edit(any(), anyLong(), anyString(), anyString());
        assertThat(row.getRepositoryId()).isEqualTo(PUBLIC.id());
        assertThat(row.getInstallationId()).isEqualTo(PUBLIC.installationId());
    }

    @Test
    void shouldKeepAPromotionRecordForAMaintainerWhenItsRepositoryDoesNotResolve() {
        when(issues.repository(PUBLIC.fullName())).thenReturn(Optional.empty());
        var row = promotion(erased(filedPrivately()), promotionMarker(PRIVATE_ISSUE));

        assertThat(scrub(row)).isInstanceOf(ActionResult.Retry.class);

        verify(issues, never()).findByMarker(any(), anyString(), any());
        verify(cleanups, never()).deleteById(any());
        assertThat(row.getRepositoryId()).isNull();
        assertThat(row.getManualStep()).isNull();
        // The action ends unfinished after MANUAL_AFTER; a maintainer then finds the issue by the repository's name.
        cleanupService().ended(row.getId(), ActionState.CANCELLED);
        assertThat(row.getManualStep()).isEqualTo(ProductFeedbackCleanup.ManualStep.UNFINISHED);
        assertThat(row.getRepository()).isEqualTo(PUBLIC.fullName());
    }

    @Test
    void shouldLocateAPublicationThatARestoreLostByTheRecordsRepositoryName() {
        when(issues.findByMarker(PUBLIC, promotionMarker(PRIVATE_ISSUE), SINCE)).thenReturn(Optional.of(ISSUE));
        var row = promotion(erased(filedPrivately()), promotionMarker(PRIVATE_ISSUE));

        var result = cleanupCheck(row);
        assertThat(result)
                .isEqualTo(new CheckResult.WithFollowUp(
                        new CheckResult.Located(),
                        new CleanupService.FoundIssue(PUBLIC, ISSUE.number(), ISSUE.nodeId(), true)));
        cleanupAdapter().apply(cleanupAction(row), ((CheckResult.WithFollowUp) result).data());
        assertThat(row.getRepositoryId()).isEqualTo(PUBLIC.id());
        assertThat(row.getIssueNumber()).isEqualTo(ISSUE.number());
    }

    @Test
    void shouldProveNothingAboutAPromotionRecordWhoseRepositoryDoesNotResolve() {
        when(issues.repository(PUBLIC.fullName())).thenReturn(Optional.empty());

        assertThat(cleanupCheck(promotion(erased(filedPrivately()), promotionMarker(PRIVATE_ISSUE))))
                .isEqualTo(new CheckResult.Unknown());
    }

    @Test
    void shouldKeepPromotionRecordsWhenTheScrubFindsAPrivateIssueThatTheBackupLacked() {
        // The backup holds the filing before its private issue existed, so erasure cannot derive a promotion marker.
        var own = erased(beingFiled(FilingRoute.PRIVATE, PRIVATE));
        assertThat(own)
                .singleElement()
                .satisfies(row -> assertThat(row.isPublicIssue()).isFalse());
        when(issues.findByMarker(argThat(private_()), eq(reportId.toString()), eq(SINCE)))
                .thenReturn(Optional.of(PRIVATE_ISSUE));

        assertThat(scrub(own.getFirst())).isEqualTo(new ActionResult.Done(null));

        verify(updates).edit(argThat(private_()), eq(PRIVATE_ISSUE.number()), anyString(), anyString());
        var promotions =
                saved().stream().filter(ProductFeedbackCleanup::isPublicIssue).toList();
        assertThat(promotions)
                .extracting(ProductFeedbackCleanup::getMarker)
                .containsExactlyInAnyOrder(
                        UUID.fromString(promotionMarker(PRIVATE_ISSUE)), UUID.fromString(earlierMarker()));
        assertThat(promotions).allSatisfy(row -> {
            assertThat(row.getRepository()).isEqualTo(PUBLIC.fullName());
            assertThat(row.getRepositoryId()).isNull();
            assertThat(row.getSince()).isEqualTo(SINCE);
        });

        // The publication after the backup is then found and scrubbed.
        kept(saved());
        when(issues.findByMarker(PUBLIC, promotionMarker(PRIVATE_ISSUE), SINCE)).thenReturn(Optional.of(ISSUE));
        when(updates.transfer(new ProductFeedbackIssues.Issue(ISSUE.number(), ISSUE.nodeId(), ""), PRIVATE))
                .thenReturn(MOVED_AGAIN);
        var publication = promotion(promotions, promotionMarker(PRIVATE_ISSUE));
        assertThat(scrub(publication)).isEqualTo(new ActionResult.Done(null));
        verify(updates).edit(PRIVATE, MOVED_AGAIN.number(), CleanupService.ERASED, CleanupService.ERASED + ".");
        assertThat(publication.getManualStep()).isEqualTo(ProductFeedbackCleanup.ManualStep.EDIT_HISTORY);
    }

    @Test
    void shouldKeepNoSecondPromotionRecordForAMarkerThatARecordNames() {
        var own = erased(beingFiled(FilingRoute.PRIVATE, PRIVATE)).getFirst();
        when(issues.findByMarker(argThat(private_()), eq(reportId.toString()), eq(SINCE)))
                .thenReturn(Optional.of(PRIVATE_ISSUE));
        when(cleanups.existsByMarker(any())).thenReturn(true);

        scrub(own);

        assertThat(saved()).noneMatch(ProductFeedbackCleanup::isPublicIssue);
    }

    @Test
    void shouldKeepNoRecordByNameForAReportFiledOnThePublicRoute() {
        assertThat(erased(publicFiled()))
                .allSatisfy(row -> assertThat(row.getRepositoryId()).isEqualTo(PUBLIC.id()));

        var own = erased(beingFiled(FilingRoute.PUBLIC, PUBLIC)).getLast();
        when(issues.findByMarker(argThat(public_()), eq(reportId.toString()), eq(SINCE)))
                .thenReturn(Optional.of(ISSUE));
        when(updates.transfer(new ProductFeedbackIssues.Issue(ISSUE.number(), ISSUE.nodeId(), ""), PRIVATE))
                .thenReturn(MOVED_AGAIN);
        assertThat(scrub(own)).isEqualTo(new ActionResult.Done(null));

        assertThat(saved()).allSatisfy(row -> assertThat(row.getRepositoryId()).isNotNull());
    }

    @Test
    void shouldScrubTheMovedCopyOfAPublicationThatARestoreLostWhenTheReporterMadeItPrivate() {
        // The public repository no longer shows the publication: Make private moved it, and the move kept its marker.
        when(issues.findByMarker(PRIVATE, promotionMarker(PRIVATE_ISSUE), SINCE))
                .thenReturn(Optional.of(MOVED_ISSUE));
        var row = promotion(erased(filedPrivately()), promotionMarker(PRIVATE_ISSUE));

        assertThat(scrub(row)).isEqualTo(new ActionResult.Done(null));

        verify(updates, never()).transfer(any(), any());
        verify(updates).edit(PRIVATE, MOVED_ISSUE.number(), CleanupService.ERASED, CleanupService.ERASED + ".");
        verify(cleanups, never()).deleteById(row.getId());
        assertThat(row.getRepositoryId()).isEqualTo(PRIVATE.id());
        assertThat(row.getIssueNumber()).isEqualTo(MOVED_ISSUE.number());
        assertThat(row.isPublicIssue()).isFalse();
        assertThat(row.getManualStep()).isEqualTo(ProductFeedbackCleanup.ManualStep.EDIT_HISTORY);
    }

    @ParameterizedTest
    @MethodSource("answersWithoutThePrivateRepository")
    void shouldRetryAPromotionRecordWhenThePrivateDestinationThatMayHoldItsMoveIsUnreachable(
            Optional<Repository> answer) {
        when(issues.repository(PRIVATE.fullName())).thenReturn(answer);
        var row = promotion(erased(filedPrivately()), promotionMarker(PRIVATE_ISSUE));

        assertThat(scrub(row)).isInstanceOf(ActionResult.Retry.class);

        verify(issues).findByMarker(PUBLIC, promotionMarker(PRIVATE_ISSUE), SINCE);
        verify(cleanups, never()).deleteById(any());
        assertThat(row.getManualStep()).isNull();
        verify(issues, never()).findByMarker(eq(NAME_TAKEN), anyString(), any());
    }

    @Test
    void shouldReadAFrozenRecipientByItsIdsWhenItsNameNowResolvesToAnotherRepository() {
        var filing = filedPrivately();
        frozen(filing);
        filing.setPublishRequestedAt(COMMAND);
        var renamedAway = new Repository(77, "R_other", PUBLIC.fullName(), 9, false);
        when(issues.repository(PUBLIC.fullName())).thenReturn(Optional.of(renamedAway));
        when(issues.findByMarker(argThat(public_()), eq(promotionMarker(PRIVATE_ISSUE)), any()))
                .thenReturn(Optional.of(ISSUE));
        when(updates.transfer(new ProductFeedbackIssues.Issue(ISSUE.number(), ISSUE.nodeId(), ""), PRIVATE))
                .thenReturn(MOVED_AGAIN);
        var row = promotion(erased(filing), promotionMarker(PRIVATE_ISSUE));
        assertThat(row.getRepositoryId()).isEqualTo(PUBLIC.id());

        assertThat(scrub(row)).isEqualTo(new ActionResult.Done(null));

        verify(issues, never()).findByMarker(eq(renamedAway), anyString(), any());
        verify(updates).edit(PRIVATE, MOVED_AGAIN.number(), CleanupService.ERASED, CleanupService.ERASED + ".");
    }

    @Test
    void shouldScrubAPublicIssueWhereItIsWhenThePrivateNameLeadsToAnotherRepository() {
        when(issues.repository(PRIVATE.fullName())).thenReturn(Optional.of(NAME_TAKEN));
        var row = publicRecord(erased(publicFiled()));

        assertThat(scrub(row)).isEqualTo(new ActionResult.Done(null));

        verify(updates, never()).transfer(any(), any());
        verify(updates)
                .edit(
                        argThat(public_()),
                        eq(ISSUE.number()),
                        eq(CleanupService.ERASED),
                        eq(CleanupService.ERASED + "."));
        assertThat(row.getRepositoryId()).isEqualTo(PUBLIC.id());
    }

    @Test
    void shouldNotScrubARecordKeptByThePrivateNameInAnotherRepository() {
        when(issues.repository(PRIVATE.fullName())).thenReturn(Optional.of(NAME_TAKEN));
        when(issues.findByMarker(NAME_TAKEN, reportId.toString(), SINCE)).thenReturn(Optional.of(ISSUE));
        var row =
                new ProductFeedbackCleanup(PRIVATE.fullName(), null, null, reportId, null, true, SINCE, Instant.now());
        when(cleanups.findById(row.getId())).thenReturn(Optional.of(row));

        assertThat(cleanupCheck(row)).isEqualTo(new CheckResult.Unknown());
        assertThat(scrub(row)).isInstanceOf(ActionResult.Retry.class);

        assertThat(row.getRepositoryId()).isNull();
        verifyNoInteractions(updates);
    }

    // MAKE PRIVATE

    @Test
    void shouldMoveNoIssueWhenThePrivateNameLeadsToAnotherRepository() {
        when(issues.repository(PRIVATE.fullName())).thenReturn(Optional.of(NAME_TAKEN));
        var transfers = mock(IssueTransfers.class);
        var filing = publicFiled();
        filing.setIssueUrl(ISSUE.url());

        assertThatThrownBy(() -> myReports(filing, transfers).makePrivate(1L, reportId))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getReason())
                                .isEqualTo("The private repository is unreachable or not private."));

        verifyNoInteractions(transfers);
    }

    @Test
    void shouldHandAPromotionRecordToAMaintainerWhenGitHubRefusesItsRepositoryName() {
        when(issues.repository(PUBLIC.fullName()))
                .thenThrow(new ProductFeedbackIssues.Refused("A GitHub repository must have an owner and a name."));
        var row = promotion(erased(filedPrivately()), promotionMarker(PRIVATE_ISSUE));

        assertThat(scrub(row)).isEqualTo(new ActionResult.Failed(ActionStopReason.REJECTED));

        verify(cleanups, never()).deleteById(any());
        cleanupService().ended(row.getId(), ActionState.FAILED);
        assertThat(row.getManualStep()).isEqualTo(ProductFeedbackCleanup.ManualStep.UNFINISHED);
        assertThat(row.getRepository()).isEqualTo(PUBLIC.fullName());
    }

    /** A report that the backup holds while it is filed: its repository is frozen, and its issue is not known yet. */
    private ProductFeedbackFiling beingFiled(FilingRoute route, Repository repository) {
        var filing = new ProductFeedbackFiling(reportId, FilingState.FILING, true, SINCE);
        filing.setRoute(route);
        filing.setFirstAttemptAt(SINCE);
        filing.setRepository(repository.fullName());
        filing.setRepositoryId(repository.id());
        filing.setInstallationId(repository.installationId());
        return filing;
    }

    /** A report filed as a public issue. */
    private ProductFeedbackFiling publicFiled() {
        var filing = new ProductFeedbackFiling(reportId, FilingState.FILED, true, SINCE);
        filing.setRoute(FilingRoute.PUBLIC);
        filing.setFirstAttemptAt(SINCE);
        filing.setRepository(PUBLIC.fullName());
        filing.setRepositoryId(PUBLIC.id());
        filing.setInstallationId(PUBLIC.installationId());
        filing.setIssueNumber(ISSUE.number());
        filing.setIssueNodeId(ISSUE.nodeId());
        return filing;
    }

    /** Every cleanup record kept so far. */
    private List<ProductFeedbackCleanup> saved() {
        var saved = ArgumentCaptor.forClass(ProductFeedbackCleanup.class);
        verify(cleanups, atLeastOnce()).save(saved.capture());
        return saved.getAllValues();
    }

    private static ArgumentMatcher<Repository> private_() {
        return repository -> repository != null && repository.id() == PRIVATE.id();
    }

    /** A private report filed before the backup. The restore lost its publication after the backup. */
    private ProductFeedbackFiling filedPrivately() {
        var filing = new ProductFeedbackFiling(reportId, FilingState.FILED, true, SINCE);
        filing.setRoute(FilingRoute.PRIVATE);
        filing.setFirstAttemptAt(SINCE);
        filing.setRepository(PRIVATE.fullName());
        filing.setRepositoryId(PRIVATE.id());
        filing.setInstallationId(PRIVATE.installationId());
        filing.setIssueNumber(PRIVATE_ISSUE.number());
        filing.setIssueNodeId(PRIVATE_ISSUE.nodeId());
        return filing;
    }

    private static ProductFeedbackCleanup promotion(List<ProductFeedbackCleanup> records, String marker) {
        return records.stream()
                .filter(row -> row.isPublicIssue() && row.getMarker().toString().equals(marker))
                .findFirst()
                .orElseThrow();
    }

    private ActionResult scrub(ProductFeedbackCleanup row) {
        return cleanupService()
                .clean(
                        attempt(ActionKind.CLEANUP_ISSUE, new CleanupIssueAdapter.Payload(row.getId()), false),
                        row.getId());
    }

    private ActionResult file(boolean writeStarted) {
        var adapter = new FileIssueAdapter(issues, mock(FilingService.class), destinations, mapper);
        var payload = new FileIssueAdapter.Payload(
                reportId, 1, PUBLIC, SINCE, new FileIssueAdapter.IssueText("title", "body", null));
        return adapter.execute(attempt(ActionKind.FILE_ISSUE, payload, writeStarted));
    }

    private CheckResult fileCheck() {
        var adapter = new FileIssueAdapter(issues, mock(FilingService.class), destinations, mapper);
        return adapter.check(fileAction());
    }

    private ActionCheck fileAction() {
        return action(
                ActionKind.FILE_ISSUE,
                "file_issue:" + reportId + ":1",
                new FileIssueAdapter.Payload(reportId, 1, PUBLIC, SINCE, null));
    }

    private String fileRef(@Nullable Repository movedTo) {
        return mapper.writeValueAsString(
                new FileIssueAdapter.Ref(ISSUE.number(), ISSUE.nodeId(), ISSUE.url(), movedTo));
    }

    private CheckResult transferCheck() {
        return transferAdapter().check(transferAction(transferPayload()));
    }

    private TransferIssueAdapter.Payload transferPayload() {
        return new TransferIssueAdapter.Payload(
                reportId, 5, reportId.toString(), SINCE, PRIVATE, ISSUE.number(), ISSUE.nodeId(), ISSUE.url(), SINCE);
    }

    private TransferIssueAdapter transferAdapter() {
        return new TransferIssueAdapter(
                issues,
                updates,
                filings,
                mock(ProductFeedbackRepository.class),
                mock(ApplicationEventPublisher.class),
                mapper,
                Clock.systemUTC());
    }

    private ActionCheck transferAction(TransferIssueAdapter.Payload payload) {
        return action(ActionKind.TRANSFER_ISSUE, "transfer_issue:" + reportId + ":I_7:1", payload);
    }

    private MyReportsService myReports(ProductFeedbackFiling filing, IssueTransfers transfers) {
        when(filings.maintenanceBarrierLifted()).thenReturn(true);
        when(filings.findById(reportId)).thenReturn(Optional.of(filing));
        report();
        return new MyReportsService(
                filings,
                feedback,
                consents,
                destinations,
                routing,
                mock(FileIssueQueue.class),
                mock(GitHubLogins.class),
                issues,
                transfers,
                transactions,
                mock(ProductFeedbackMeters.class),
                Clock.systemUTC());
    }

    /** What a done move of the issue records. */
    private String moveRef(ProductFeedbackIssues.Issue moved) {
        return mapper.writeValueAsString(
                new TransferIssueAdapter.Ref(moved.number(), moved.nodeId(), moved.url(), PRIVATE));
    }

    /** The move that the reporter's <b>Make private</b> asks for, as {@link MyReportsService#makePrivate} builds it. */
    private TransferIssueAdapter.Payload movePayload(ProductFeedbackFiling filing) {
        var transfers = mock(IssueTransfers.class);
        var service = myReports(filing, transfers);
        // No attempt runs here: the test runs the move's attempts itself.
        assertThatThrownBy(() -> service.makePrivate(1L, reportId)).isInstanceOf(ResponseStatusException.class);
        var payload = ArgumentCaptor.forClass(TransferIssueAdapter.Payload.class);
        verify(transfers).move(payload.capture());
        return payload.getValue();
    }

    /**
     * A report that was filed privately, published, made private, allowed public and published again. Its public issue
     * was published from the first publication's moved copy.
     */
    private ProductFeedbackFiling publishedTwice() {
        var filing = new ProductFeedbackFiling(reportId, FilingState.FILED, true, SINCE);
        filing.setFirstAttemptAt(SINCE);
        filing.setReason(FilingReason.NONE);
        filing.setRepository(PRIVATE.fullName());
        filing.setRepositoryId(PRIVATE.id());
        filing.setInstallationId(PRIVATE.installationId());
        filing.setIssueNumber(MOVED_ISSUE.number());
        filing.setIssueNodeId(MOVED_ISSUE.nodeId());
        filing.keepPredecessor();
        filing.setRoute(FilingRoute.PUBLIC);
        filing.setRepository(PUBLIC.fullName());
        filing.setRepositoryId(PUBLIC.id());
        filing.setRepositoryNodeId(PUBLIC.nodeId());
        filing.setInstallationId(PUBLIC.installationId());
        filing.setIssueNumber(ISSUE.number());
        filing.setIssueNodeId(ISSUE.nodeId());
        filing.setIssueUrl(ISSUE.url());
        return filing;
    }

    /** A report that was filed privately as the original issue and published once. */
    private ProductFeedbackFiling publishedOnce() {
        var filing = publishedTwice();
        filing.setPredecessorIssueNumber(ORIGINAL_ISSUE.number());
        filing.setPredecessorIssueNodeId(ORIGINAL_ISSUE.nodeId());
        return filing;
    }

    /** A report published once, whose private issue still waits for its comment and its close. */
    private ProductFeedbackFiling publicWithOpenCommand() {
        var filing = publishedOnce();
        filing.setPublishRequestedBy("maintainer");
        filing.setPublishRequestedAt(COMMAND);
        when(filings.findById(reportId)).thenReturn(Optional.of(filing));
        when(filings.lock(reportId)).thenReturn(Optional.of(filing));
        return filing;
    }

    /**
     * The private repository holds the report's original issue, with the report's marker, and the first publication's
     * moved copy. Any marker but that of the filing's own issue finds one of them.
     */
    private void staleIssuesInThePrivateRepository(ProductFeedbackFiling filing) {
        String own = IssueRenderer.promotionMarker(reportId, Objects.requireNonNull(filing.getPredecessorIssueNodeId()))
                .toString();
        when(issues.findByMarker(
                        argThat(repository -> repository != null && repository.id() == PRIVATE.id()),
                        argThat(marker -> !own.equals(marker)),
                        any()))
                .thenAnswer(read ->
                        Optional.of(reportId.toString().equals(read.getArgument(1)) ? ORIGINAL_ISSUE : MOVED_ISSUE));
    }

    private ActionAttempt attempt(ActionKind kind, Object payload, boolean writeStarted) {
        return attempt(kind, payload, 2, writeStarted);
    }

    private ActionAttempt attempt(ActionKind kind, Object payload, int attempt, boolean writeStarted) {
        return new ActionAttempt(
                UUID.randomUUID(),
                null,
                kind,
                "key",
                "key",
                mapper.valueToTree(payload),
                attempt,
                1,
                writeStarted,
                false,
                null,
                proof -> true,
                null);
    }

    private ProductFeedbackFiling filing() {
        var filing = new ProductFeedbackFiling(reportId, FilingState.FILED, true, SINCE);
        filing.setIssueNumber(PRIVATE_ISSUE.number());
        filing.setIssueNodeId(PRIVATE_ISSUE.nodeId());
        filing.setPublishRequestedAt(SINCE);
        when(filings.findById(reportId)).thenReturn(Optional.of(filing));
        when(filings.lock(reportId)).thenReturn(Optional.of(filing));
        return filing;
    }

    /** A private report filed in the lost interval, whose {@code /publish} the follow-up reads again. */
    private ProductFeedbackFiling publishable() {
        var filing = filing();
        filing.setRoute(FilingRoute.PRIVATE);
        filing.setReason(FilingReason.NONE);
        filing.setRepository(PRIVATE.fullName());
        filing.setRepositoryId(PRIVATE.id());
        filing.setRepositoryNodeId(PRIVATE.nodeId());
        filing.setInstallationId(PRIVATE.installationId());
        filing.setIssueNumber(PRIVATE_ISSUE.number());
        filing.setIssueNodeId(PRIVATE_ISSUE.nodeId());
        filing.setIssueUrl(PRIVATE_ISSUE.url());
        filing.setFirstAttemptAt(SINCE);
        filing.setPublishRequestedBy("maintainer");
        filing.setPublishRequestedAt(COMMAND);
        filing.setDraft("{}");
        filing.setDraftedAt(SINCE);
        var consent = new ProductFeedbackConsent(1L, true, false, destination.getNoticeVersion(), SINCE);
        filing.setConsentId(consent.getId());
        when(consents.findById(consent.getId())).thenReturn(Optional.of(consent));
        when(routing.read("{}"))
                .thenReturn(new Draft(
                        Draft.Disposition.ISSUE,
                        Draft.Type.BUG,
                        "The page breaks",
                        "It breaks",
                        "It works",
                        List.of("Open it"),
                        "",
                        "",
                        List.of(),
                        "",
                        null,
                        false,
                        false,
                        true,
                        Draft.Confidence.HIGH));
        when(updates.permission(any(), eq("maintainer"))).thenReturn("write");
        report();
        return filing;
    }

    private void report() {
        when(feedback.findById(reportId))
                .thenReturn(Optional.of(
                        new ProductFeedback(1L, null, ProductFeedback.Kind.BUG, "It breaks", null, "1.0.0")));
    }

    /** The filing's issue is one that the reporter made private after its publication from the original issue. */
    private static void publishedBefore(ProductFeedbackFiling filing) {
        filing.setPredecessorRepository(PRIVATE.fullName());
        filing.setPredecessorRepositoryId(PRIVATE.id());
        filing.setPredecessorInstallationId(PRIVATE.installationId());
        filing.setPredecessorIssueNumber(ORIGINAL_ISSUE.number());
        filing.setPredecessorIssueNodeId(ORIGINAL_ISSUE.nodeId());
        filing.setIssueNumber(PRIVATE_ISSUE.number());
        filing.setIssueNodeId(PRIVATE_ISSUE.nodeId());
    }

    private ActionResult publish() {
        return publish(1);
    }

    private ActionResult publish(int attempt) {
        return publish(attempt, false);
    }

    /** The store's fence commits what the proof changed when the write starts. */
    private ActionResult publish(int attempt, boolean writeStarted) {
        return publish(attempt, writeStarted, BooleanSupplier::getAsBoolean);
    }

    private ActionResult publish(int attempt, boolean writeStarted, ActionAttempt.Fence fence) {
        String key = "publish_report:" + reportId + ":" + COMMAND.toEpochMilli();
        return follow().publish(
                        new ActionAttempt(
                                UUID.randomUUID(),
                                null,
                                ActionKind.PUBLISH_REPORT,
                                key,
                                key,
                                mapper.valueToTree(new PublishReportAdapter.Payload(reportId)),
                                attempt,
                                1,
                                writeStarted,
                                false,
                                null,
                                fence,
                                null),
                        reportId);
    }

    /** The marker that every public issue of the report carried before this release. */
    private String earlierMarker() {
        return IssueRenderer.earlierPromotionMarker(reportId).toString();
    }

    /** An earlier attempt of the command froze the public destination as its recipient. */
    private static void frozen(ProductFeedbackFiling filing) {
        filing.setPromotionRepository(PUBLIC.fullName());
        filing.setPromotionRepositoryId(PUBLIC.id());
        filing.setPromotionInstallationId(PUBLIC.installationId());
        filing.setPromotionRepositoryNodeId(PUBLIC.nodeId());
    }

    /**
     * The records that an erasure before this release kept for a report published once: the public issue's under the
     * report's id, which the issue does not carry, and the closed private issue's, which carries it.
     */
    private ProductFeedbackCleanup keptBeforeThisRelease() {
        var current = new ProductFeedbackCleanup(
                PUBLIC.fullName(),
                PUBLIC.id(),
                PUBLIC.installationId(),
                reportId,
                ISSUE.number(),
                true,
                SINCE,
                Instant.now());
        current.setIssueNodeId(ISSUE.nodeId());
        var predecessor = new ProductFeedbackCleanup(
                PRIVATE.fullName(),
                PRIVATE.id(),
                PRIVATE.installationId(),
                reportId,
                ORIGINAL_ISSUE.number(),
                false,
                SINCE,
                Instant.now());
        predecessor.setIssueNodeId(ORIGINAL_ISSUE.nodeId());
        kept(List.of(current, predecessor));
        return current;
    }

    /** The cleanup records that the store holds, as the scrubs read them. */
    private void kept(List<ProductFeedbackCleanup> rows) {
        rows.forEach(row -> when(cleanups.findById(row.getId())).thenReturn(Optional.of(row)));
        when(cleanups.existsByRepositoryIdAndIssueNumberAndIdNot(anyLong(), anyLong(), any()))
                .thenAnswer(read -> rows.stream()
                        .anyMatch(row -> Objects.equals(row.getRepositoryId(), read.getArgument(0))
                                && Objects.equals(row.getIssueNumber(), read.getArgument(1))
                                && !row.getId().equals(read.getArgument(2))));
    }

    /** The marker of the public issue published from {@code publishedFrom}. */
    private String promotionMarker(ProductFeedbackIssues.Issue publishedFrom) {
        return IssueRenderer.promotionMarker(reportId, publishedFrom.nodeId()).toString();
    }

    private FollowService follow() {
        return new FollowService(
                filings,
                feedback,
                destinations,
                issues,
                updates,
                routing,
                consents,
                mock(ApplicationEventPublisher.class),
                transactions,
                mock(ProductFeedbackMeters.class),
                mock(FileIssueQueue.class),
                Clock.systemUTC());
    }

    private PublishReportAdapter publishAdapter() {
        return new PublishReportAdapter(follow(), mapper);
    }

    private ActionCheck publishAction() {
        return publishAction(SINCE);
    }

    private ActionCheck publishAction(Instant requestedAt) {
        return action(
                ActionKind.PUBLISH_REPORT,
                "publish_report:" + reportId + ":" + requestedAt.toEpochMilli(),
                new PublishReportAdapter.Payload(reportId));
    }

    private CheckResult publishCheck() {
        return publishCheck(SINCE);
    }

    private CheckResult publishCheck(Instant requestedAt) {
        return publishAdapter().check(publishAction(requestedAt));
    }

    private ProductFeedbackCleanup cleanup(@Nullable Long number) {
        var row = new ProductFeedbackCleanup(
                PUBLIC.fullName(), PUBLIC.id(), PUBLIC.installationId(), reportId, number, true, SINCE, Instant.now());
        when(cleanups.findById(row.getId())).thenReturn(Optional.of(row));
        return row;
    }

    /** The cleanup records that erasure keeps for the filing, as the scrubs read them. */
    private List<ProductFeedbackCleanup> erased(ProductFeedbackFiling filing) {
        records.keepFor(List.of(filing));
        var saved = ArgumentCaptor.forClass(ProductFeedbackCleanup.class);
        verify(cleanups, atLeastOnce()).save(saved.capture());
        kept(saved.getAllValues());
        return saved.getAllValues();
    }

    private static ProductFeedbackCleanup publicRecord(List<ProductFeedbackCleanup> records) {
        var found =
                records.stream().filter(ProductFeedbackCleanup::isPublicIssue).toList();
        assertThat(found).hasSize(1);
        return found.getFirst();
    }

    private static ArgumentMatcher<Repository> public_() {
        return repository -> repository != null && repository.id() == PUBLIC.id();
    }

    private static CleanupService.FoundIssue foundInPublic(ProductFeedbackIssues.Issue issue) {
        return new CleanupService.FoundIssue(
                new Repository(PUBLIC.id(), "", PUBLIC.fullName(), PUBLIC.installationId(), false),
                issue.number(),
                issue.nodeId(),
                true);
    }

    private CleanupIssueAdapter cleanupAdapter() {
        return new CleanupIssueAdapter(cleanupService(), mapper);
    }

    private CleanupService cleanupService() {
        return new CleanupService(
                cleanups,
                records,
                destinations,
                issues,
                updates,
                transactions,
                mock(ProductFeedbackMeters.class),
                mock(ApplicationEventPublisher.class),
                mock(AuditLog.class),
                Clock.systemUTC());
    }

    private ActionCheck cleanupAction(ProductFeedbackCleanup row) {
        return action(ActionKind.CLEANUP_ISSUE, "cleanup:" + row.getId(), new CleanupIssueAdapter.Payload(row.getId()));
    }

    private CheckResult cleanupCheck(ProductFeedbackCleanup row) {
        return cleanupAdapter().check(cleanupAction(row));
    }

    private ActionCheck action(ActionKind kind, String key, Object payload) {
        return new ActionCheck(
                UUID.randomUUID(), null, kind, key, key, mapper.valueToTree(payload), null, null, Instant.now(), false);
    }

    /** The same action when an attempt before the restore may have written. */
    private static ActionCheck mayHaveWritten(ActionCheck check) {
        return new ActionCheck(
                check.id(),
                check.workspaceId(),
                check.kind(),
                check.idempotencyKey(),
                check.deliveryKey(),
                check.payload(),
                check.readbackRef(),
                check.nativeRecipient(),
                check.barrierHeldSince(),
                true);
    }
}
