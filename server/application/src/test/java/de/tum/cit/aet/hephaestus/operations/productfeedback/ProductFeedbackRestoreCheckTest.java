package de.tum.cit.aet.hephaestus.operations.productfeedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionCheck;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionEnded;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionResult;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionState;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionStopReason;
import de.tum.cit.aet.hephaestus.context.commands.action.CheckResult;
import de.tum.cit.aet.hephaestus.context.commands.action.IssueActions;
import de.tum.cit.aet.hephaestus.context.commands.action.IssueActions.IssueAction;
import de.tum.cit.aet.hephaestus.context.commands.action.Wanted;
import de.tum.cit.aet.hephaestus.context.commands.spi.ProductFeedbackIssueUpdates;
import de.tum.cit.aet.hephaestus.context.commands.spi.ProductFeedbackIssues;
import de.tum.cit.aet.hephaestus.context.commands.spi.ProductFeedbackIssues.Issue;
import de.tum.cit.aet.hephaestus.context.commands.spi.ProductFeedbackIssues.Repository;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.WorkspaceLocks;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.Removals;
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
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentMatcher;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

/**
 * What a restore check of a report's issue reads on GitHub, where it writes nothing, and what the attempts after it do.
 */
@Tag("unit")
class ProductFeedbackRestoreCheckTest {
    private static final Repository PUBLIC = new Repository(1, "R_pub", "org/public", 9, false);
    private static final Repository PRIVATE = new Repository(2, "R_priv", "org/private", 9, true);

    /** Another private repository that took the name of the private destination. */
    private static final Repository NAME_TAKEN = new Repository(77, "R_other", "org/private", 9, true);

    private static final Issue ISSUE = new Issue(7, "I_7", "https://github.com/org/public/issues/7");
    private static final Instant SINCE = Instant.parse("2026-12-01T10:00:00Z");
    /** A {@code /publish} that the follow-up reads again after a restore, long after the report was filed. */
    private static final Instant COMMAND = SINCE.plus(Duration.ofDays(3));

    /** An issue in the private destination that no action has: a restore lost its move there. */
    private static final Issue MOVED_ISSUE = new Issue(9, "I_9", "https://github.com/org/private/issues/9");

    private static final Issue PRIVATE_ISSUE = new Issue(4, "I_4", "https://github.com/org/private/issues/4");

    /** The report's first private issue, which a publication closes and leaves with the report's marker. */
    private static final Issue ORIGINAL_ISSUE = new Issue(3, "I_3", "https://github.com/org/private/issues/3");

    /** A second publication's issue after its move to the private repository. */
    private static final Issue MOVED_AGAIN = new Issue(11, "I_11", "https://github.com/org/private/issues/11");

    private static final CheckResult UNCONFIRMED =
            new CheckResult.Unprovable(ActionStopReason.WRITE_UNCONFIRMED.name());

    private static final CheckResult MARKER_REMOVED = new CheckResult.Unprovable(IssueRemoval.MARKER_REMOVED);

    /** The second attempt found nothing: the third looks again, and none writes. */
    private static final ActionResult LOOKS_AGAIN = new ActionResult.Reread(ActionExecutor.backoff(2));

    private static final ActionResult REFUSED = new ActionResult.Cancelled(ActionStopReason.WITHDRAWN);

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final UUID reportId = UUID.randomUUID();
    private final ProductFeedbackIssues issues = mock(ProductFeedbackIssues.class);
    private final ProductFeedbackIssueUpdates updates = mock(ProductFeedbackIssueUpdates.class);
    private final DestinationSettings destinations = mock(DestinationSettings.class);
    private final ProductFeedbackFilingRepository filings = mock(ProductFeedbackFilingRepository.class);
    private final ProductFeedbackRepository feedback = mock(ProductFeedbackRepository.class);
    private final RoutingService routing = mock(RoutingService.class);
    private final ProductFeedbackConsentRepository consents = mock(ProductFeedbackConsentRepository.class);
    private final TransactionTemplate transactions = new TransactionTemplate(mock(PlatformTransactionManager.class));
    private final FileIssueQueue queue = mock(FileIssueQueue.class);
    private final ProductFeedbackDestination destination = new ProductFeedbackDestination();
    private final InMemoryIssueActions actions = new InMemoryIssueActions();
    private final ReportIssues reports = new ReportIssues(actions, actions, destinations, mapper);
    private final FileIssueAdapter adapter = adapter();

    @BeforeEach
    void configureDestinations() {
        when(updates.states(any()))
                .thenAnswer(call -> call.<List<String>>getArgument(0).stream()
                        .map(node -> new ProductFeedbackIssues.IssueState(node, false, "not_planned", List.of(), null))
                        .toList());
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

    @ParameterizedTest
    @CsvSource({"true", "false"})
    void shouldKeepVisibilityUnknownWhenGitHubRefusesARetryAfterAnUnclearWrite(boolean move) {
        var filing = reported(FilingRoute.PUBLIC, PUBLIC);
        if (!move) filing.setIssueOpen(null);
        var place = move ? at(PUBLIC, ISSUE).moving() : IssuePlace.in(PUBLIC, SINCE);
        var action =
                actions.add(reportId, firstKey(), Wanted.PRESENT, ActionState.EXECUTING, reports.stored(place), SINCE);
        var report = report();

        end(action, ActionState.FAILED, ActionStopReason.REJECTED, null);

        var shown = myReports(mock(IssueTransfers.class)).dto(report, filing);
        assertThat(shown.state()).isEqualTo(FilingDTOs.ReportState.STOPPED);
        assertThat(shown.visibility()).isEqualTo(FilingDTOs.ReportVisibility.UNKNOWN);
        assertThat(shown.issueUrl()).isNull();
        assertThat(shown.canMakePrivate()).isEqualTo(move);
    }

    @Test
    void shouldShowThePrivateIssueWhenAReadProvedThePublicationAbsent() {
        var filing = privateReport();
        var report = report();
        var action = frozen();
        end(action, ActionState.CANCELLED, ActionStopReason.ABSENT, null);

        var shown = myReports(mock(IssueTransfers.class)).dto(report, filing);
        assertThat(shown.state()).isEqualTo(FilingDTOs.ReportState.FILED);
        assertThat(shown.visibility()).isEqualTo(FilingDTOs.ReportVisibility.PRIVATE);
    }

    // The first issue of a report

    @Test
    void shouldFindTheFiledIssueWhenItIsInItsRoute() {
        when(issues.findByMarker(PUBLIC, reportId.toString(), SINCE)).thenReturn(Optional.of(ISSUE));

        assertThat(fileCheck(false)).isEqualTo(new CheckResult.Found(stored(PUBLIC, ISSUE)));
    }

    @Test
    void shouldFindTheFiledIssueWithItsNewRepositoryWhenItMovedPrivate() {
        when(issues.findByMarker(PRIVATE, reportId.toString(), SINCE)).thenReturn(Optional.of(MOVED_ISSUE));

        assertThat(fileCheck(false)).isEqualTo(new CheckResult.Found(stored(PRIVATE, MOVED_ISSUE)));
    }

    @Test
    void shouldProveTheFiledIssueAbsentWhenNeitherRepositoryHoldsItsMarker() {
        assertThat(fileCheck(false)).isEqualTo(new CheckResult.Absent());
    }

    @Test
    void shouldNotClaimTheFiledIssueAbsentWhenAnAttemptMayHaveCreatedIt() {
        assertThat(fileCheck(true)).isEqualTo(UNCONFIRMED);
    }

    @Test
    void shouldNotFileAgainWhileTheIssueOfALostAnswerIsNotFound() {
        assertThat(file(true)).isEqualTo(LOOKS_AGAIN);
        neverCreates();
    }

    @Test
    void shouldTakeTheFiledIssueWhenALaterAttemptHasNoMark() {
        when(issues.findByMarker(PUBLIC, reportId.toString(), SINCE)).thenReturn(Optional.of(ISSUE));

        assertThat(file(false)).isEqualTo(new ActionResult.Done(stored(PUBLIC, ISSUE)));
        neverCreates();
    }

    @Test
    void shouldLookAgainForTheFiledIssueWhenGitHubRefusesTheLook() {
        when(issues.findByMarker(PUBLIC, reportId.toString(), SINCE))
                .thenThrow(new ProductFeedbackIssues.Refused("no"));

        assertThat(file(true)).isEqualTo(LOOKS_AGAIN);
    }

    @ParameterizedTest
    @MethodSource("answersWithoutThePrivateRepository")
    void shouldProveNothingAboutTheFiledIssueWhenThePrivateRepositoryIsUnreachable(Optional<Repository> answer) {
        when(issues.repository(PRIVATE.fullName())).thenReturn(answer);

        assertThat(fileCheck(false)).isEqualTo(new CheckResult.Unknown());
        verify(issues, never()).findByMarker(eq(NAME_TAKEN), anyString(), any());
    }

    @Test
    void shouldNotClaimTheFiledIssueAbsentWhenTheReadFails() {
        when(issues.findByMarker(PUBLIC, reportId.toString(), SINCE))
                .thenThrow(new ProductFeedbackIssues.Unknown("timeout", null));

        // RestoreChecks records every exception as Unknown.
        assertThatThrownBy(() -> fileCheck(false)).isInstanceOf(ProductFeedbackIssues.Unknown.class);
    }

    @Test
    void shouldFileTheReportPrivateWhereAFoundIssueMovedTo() {
        var filing = beingFiled(FilingRoute.PUBLIC, PUBLIC);
        report();

        end(first(null), ActionState.DONE, ActionStopReason.COMPLETED, stored(PRIVATE, MOVED_ISSUE));

        assertThat(filing.getState()).isEqualTo(FilingState.HANDED_OVER);
        assertThat(filing.getRoute()).isEqualTo(FilingRoute.PRIVATE);
        assertThat(filing.getReason()).isEqualTo(FilingReason.OPTED_OUT);
        assertThat(filing.isAllowPublic()).isFalse();
        assertThat(filing.getRepository()).isEqualTo(PRIVATE.fullName());
        assertThat(filing.getRepositoryId()).isEqualTo(PRIVATE.id());
        assertThat(filing.getRepositoryNodeId()).isEqualTo(PRIVATE.nodeId());
        assertThat(reports.current(reportId)).contains(at(PRIVATE, MOVED_ISSUE));
    }

    // A move to the private repository

    @ParameterizedTest
    @ValueSource(ints = {1, 2})
    void shouldTakeTheMovedIssueInsteadOfMovingIt(int attempt) {
        when(issues.findByMarker(PRIVATE, reportId.toString(), SINCE)).thenReturn(Optional.of(MOVED_ISSUE));

        assertThat(adapter.execute(attempt(publicFirst(), move(), attempt, false, false)))
                .isEqualTo(new ActionResult.Done(stored(PRIVATE, MOVED_ISSUE)));
        verify(updates, never()).transfer(any(), any());
    }

    @Test
    void shouldLookAgainForTheMovedIssueWhenGitHubRefusesTheLook() {
        when(issues.findByMarker(PRIVATE, reportId.toString(), SINCE))
                .thenThrow(new ProductFeedbackIssues.Refused("no"));

        assertThat(move(publicFirst())).isEqualTo(LOOKS_AGAIN);
    }

    /** After an unclear move, GitHub can refuse because the issue has already left the repository. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldLookAgainForTheMovedIssueWhenGitHubRefusesAMoveAfterAnUnclearOne(boolean writeStarted) {
        when(updates.transfer(any(), any())).thenThrow(new ProductFeedbackIssues.Refused("no"));

        assertThat(adapter.execute(attempt(publicFirst(), move(), 2, writeStarted, false)))
                .isEqualTo(writeStarted ? LOOKS_AGAIN : new ActionResult.Failed(ActionStopReason.REJECTED));
    }

    @Test
    void shouldFindTheMovedIssueWhenTheTargetHoldsItsMarker() {
        when(issues.findByMarker(PRIVATE, reportId.toString(), SINCE)).thenReturn(Optional.of(MOVED_ISSUE));

        assertThat(moveCheck(publicFirst(), false)).isEqualTo(new CheckResult.Found(stored(PRIVATE, MOVED_ISSUE)));
    }

    @Test
    void shouldReadAPublishedIssuesMoveBackByTheMarkerOfItsOwnPublication() {
        var published = publishedTwice();
        // Every other marker of the report finds a stale issue: the closed private one or the first publication's copy.
        staleIssuesInThePrivateRepository(promotionMarker(MOVED_ISSUE));
        when(issues.findByMarker(PRIVATE, promotionMarker(MOVED_ISSUE), SINCE)).thenReturn(Optional.of(MOVED_AGAIN));

        assertThat(moveCheck(published, false)).isEqualTo(new CheckResult.Found(stored(PRIVATE, MOVED_AGAIN)));
    }

    @Test
    void shouldNotTakeTheFirstPublicationsMovedCopyForTheMoveOfASecondPublication() {
        var published = publishedTwice();
        staleIssuesInThePrivateRepository(promotionMarker(MOVED_ISSUE));

        when(issues.findByMarker(PRIVATE, earlierMarker(), SINCE)).thenReturn(Optional.empty());

        assertThat(moveCheck(published, false)).isEqualTo(new CheckResult.Absent());
    }

    @Test
    void shouldMoveASecondPublicationWhenALookFindsOnlyTheFirstPublicationsMovedCopy() {
        var published = publishedTwice();
        staleIssuesInThePrivateRepository(promotionMarker(MOVED_ISSUE));
        when(updates.transfer(ISSUE, PRIVATE)).thenReturn(MOVED_AGAIN);

        assertThat(move(published)).isEqualTo(new ActionResult.Done(stored(PRIVATE, MOVED_AGAIN)));
    }

    @Test
    void shouldNotTakeAnEarlierPublicationWhenAMoveAskedBeforeThisReleaseRetries() {
        // An earlier publication that the reporter made private carries the earlier marker too.
        when(issues.findByMarker(PRIVATE, earlierMarker(), SINCE)).thenReturn(Optional.of(MOVED_ISSUE));
        var published = publishedOnce();
        when(updates.transfer(ISSUE, PRIVATE)).thenReturn(MOVED_AGAIN);

        assertThat(move(published)).isEqualTo(new ActionResult.Done(stored(PRIVATE, MOVED_AGAIN)));
        assertThat(moveCheck(published, true)).isEqualTo(UNCONFIRMED);
    }

    /** The attempt after the lift sends the move, which cannot make a second issue. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldProveTheMoveAbsentWhenTheTargetHoldsNoMarker(boolean mayHaveWritten) {
        assertThat(moveCheck(publicFirst(), mayHaveWritten)).isEqualTo(new CheckResult.Absent());
    }

    @Test
    void shouldNotClaimTheMoveAbsentWhenTheReadFails() {
        when(issues.findByMarker(PRIVATE, reportId.toString(), SINCE))
                .thenThrow(new ProductFeedbackIssues.Unknown("timeout", null));

        assertThatThrownBy(() -> moveCheck(publicFirst(), false)).isInstanceOf(ProductFeedbackIssues.Unknown.class);
    }

    // A publication

    @Test
    void shouldLocateThePublishedIssueAndFreezeItsRecipientWhenTheFreezeWasLost() {
        privateReport();
        when(issues.findByMarker(PUBLIC, promotionMarker(PRIVATE_ISSUE), SINCE.minusSeconds(60)))
                .thenReturn(Optional.of(ISSUE));

        var result = publishCheck();
        var recipient = IssuePlace.in(PUBLIC, SINCE.minusSeconds(60));
        assertThat(result)
                .isEqualTo(new CheckResult.WithFollowUp(
                        new CheckResult.Located(), new FileIssueAdapter.FoundPlace(recipient)));
        followUp(publication(PRIVATE_ISSUE), new FileIssueAdapter.Publish(reportId, SINCE), result);
        assertThat(place(publication(PRIVATE_ISSUE))).isEqualTo(recipient);
    }

    @Test
    void shouldLocateThePublishedIssueInTheFrozenRecipient() {
        privateReport();
        frozen();
        when(issues.findByMarker(PUBLIC, promotionMarker(PRIVATE_ISSUE), SINCE)).thenReturn(Optional.of(ISSUE));

        assertThat(publishCheck()).isEqualTo(new CheckResult.Located());
    }

    @Test
    void shouldProveThePublicationAbsentWhenThePublicRepositoryHoldsNoMarker() {
        privateReport();

        assertThat(publishCheck()).isEqualTo(new CheckResult.Absent());
    }

    @Test
    void shouldNotClaimThePublicationAbsentWhenAnAttemptMayHaveCreatedItInTheFrozenRecipient() {
        privateReport();
        frozen();

        assertThat(publishCheck(SINCE, true)).isEqualTo(UNCONFIRMED);
    }

    @Test
    void shouldProveThePublicationAbsentWhenOnlyARefusalsCommentMayHaveBeenWritten() {
        privateReport();

        assertThat(publishCheck(SINCE, true)).isEqualTo(new CheckResult.Absent());
    }

    @Test
    void shouldLocateAPublicReportWhoseCommandIsStillOpenWithoutARead() {
        publicWithOpenCommand();

        assertThat(check(publication(ORIGINAL_ISSUE), new FileIssueAdapter.Publish(reportId, COMMAND), false))
                .isEqualTo(new CheckResult.Located());
        verify(issues, never()).findByMarker(any(), anyString(), any());
    }

    @Test
    void shouldProveNothingAboutThePublicationWhenThePublicRepositoryIsUnreachable() {
        privateReport();
        when(issues.repository(PUBLIC.fullName())).thenReturn(Optional.empty());

        assertThat(publishCheck()).isEqualTo(new CheckResult.Unknown());
    }

    @Test
    void shouldLocateAPublicationThatTheReporterMadePrivateAgain() {
        privateReport();
        when(issues.findByMarker(eq(PRIVATE), eq(promotionMarker(PRIVATE_ISSUE)), any()))
                .thenReturn(Optional.of(MOVED_ISSUE));

        assertThat(publishCheck()).isEqualTo(new CheckResult.Located());
    }

    @Test
    void shouldLookForAPublicationFromTheFirstAttemptWhenTheCommandCameLater() {
        privateReport().setFirstAttemptAt(SINCE);
        when(issues.findByMarker(PUBLIC, promotionMarker(PRIVATE_ISSUE), SINCE)).thenReturn(Optional.of(ISSUE));

        assertThat(publishCheck(COMMAND, false))
                .isEqualTo(new CheckResult.WithFollowUp(
                        new CheckResult.Located(), new FileIssueAdapter.FoundPlace(IssuePlace.in(PUBLIC, SINCE))));
    }

    @Test
    void shouldNotTakeTheReportsOwnIssueForAPublicationMadePrivate() {
        madePrivateBefore();
        when(issues.findByMarker(eq(PRIVATE), eq(promotionMarker(ORIGINAL_ISSUE)), any()))
                .thenReturn(Optional.of(PRIVATE_ISSUE));

        assertThat(publishCheck()).isEqualTo(new CheckResult.Absent());
        verify(issues).findByMarker(eq(PRIVATE), eq(promotionMarker(PRIVATE_ISSUE)), any());
    }

    @Test
    void shouldNotClaimThePublicationAbsentWhenTheReadFails() {
        privateReport();
        when(issues.findByMarker(eq(PRIVATE), eq(promotionMarker(PRIVATE_ISSUE)), any()))
                .thenThrow(new ProductFeedbackIssues.Unknown("timeout", null));

        assertThatThrownBy(this::publishCheck).isInstanceOf(ProductFeedbackIssues.Unknown.class);
    }

    @Test
    void shouldLeaveACommandWithoutAReportToItsAttempt() {
        assertThat(publishCheck()).isEqualTo(new CheckResult.Absent());
    }

    // The attempts of a publication after a restore

    @Test
    void shouldRecordTheEarlierPublicIssueWhenARepeatedCommandFindsIt() {
        var filing = publishable();
        // Found only from the filing's first attempt on, not from the repeated command's date.
        when(issues.findByMarker(PUBLIC, promotionMarker(PRIVATE_ISSUE), SINCE)).thenReturn(Optional.of(ISSUE));

        assertThat(publish()).isEqualTo(new ActionResult.Done(stored(PUBLIC, ISSUE)));
        neverCreates();
        assertThat(filing.getRoute()).isEqualTo(FilingRoute.PUBLIC);
        assertThat(filing.getRepositoryId()).isEqualTo(PUBLIC.id());
        assertThat(reports.current(reportId)).contains(at(PUBLIC, ISSUE));
    }

    @Test
    void shouldKeepAReportPrivateWhenARestoreLostItsPublicationAndTheReportersMoveToPrivate() {
        // The restored filing allows public. In the lost interval, a /publish created a public issue from the private
        // issue, and the reporter then made it private, which withdrew public.
        var filing = publishable();
        filing.setLastCommentId(500L);
        filing.setIssueTitle("The private issue's title");
        filing.setIssueText("The private issue's text");
        when(queue.publish(reportId, MOVED_ISSUE.nodeId(), COMMAND, 1L, SINCE)).thenReturn(true);
        when(issues.findByMarker(PRIVATE, promotionMarker(PRIVATE_ISSUE), SINCE))
                .thenReturn(Optional.of(MOVED_ISSUE));

        assertThat(publish()).isEqualTo(new ActionResult.Done(stored(PRIVATE, MOVED_ISSUE)));
        assertThat(filing.getRoute()).isEqualTo(FilingRoute.PRIVATE);
        assertThat(filing.isAllowPublic()).isFalse();
        assertThat(filing.getReason()).isEqualTo(FilingReason.OPTED_OUT);
        assertThat(reports.current(reportId)).contains(at(PRIVATE, MOVED_ISSUE));
        assertThat(filing.getLastCommentId())
                .as("the follow-up reads the found issue from its start")
                .isNull();
        assertThat(filing.getIssueTitle()).isNull();
        assertThat(filing.getIssueText()).isNull();
        end(publication(PRIVATE_ISSUE), ActionState.DONE, ActionStopReason.COMPLETED, stored(PRIVATE, MOVED_ISSUE));
        assertThat(filing.getPublishRequestedBy())
                .as("the command goes on with the found issue")
                .isEqualTo("maintainer");

        // A publication of the found issue that the restore also lost would be recorded.
        assertThat(publish(MOVED_ISSUE, 1, false)).isEqualTo(REFUSED);
        verify(issues).findByMarker(PUBLIC, promotionMarker(MOVED_ISSUE), SINCE);
        neverCreates();
        verify(updates).comment(eq(PRIVATE), eq(MOVED_ISSUE.number()), contains("did not allow public"));
        end(publication(MOVED_ISSUE), ActionState.CANCELLED, ActionStopReason.WITHDRAWN, null);
        assertThat(filing.getPublishRequestedBy()).isNull();
        assertThat(filing.getRoute()).isEqualTo(FilingRoute.PRIVATE);
    }

    @Test
    void shouldEndTheCommandWhenItCannotGoOnWithTheFoundPrivateIssue() {
        var filing = publishable();
        when(issues.findByMarker(PRIVATE, promotionMarker(PRIVATE_ISSUE), SINCE))
                .thenReturn(Optional.of(MOVED_ISSUE));

        assertThat(publish()).isEqualTo(new ActionResult.Done(stored(PRIVATE, MOVED_ISSUE)));
        assertThat(filing.getPublishRequestedBy()).isNull();
    }

    @Test
    void shouldRecordAPublicationOfTheFoundIssueThatTheRestoreAlsoLost() {
        var filing = publishable();
        when(queue.publish(reportId, MOVED_ISSUE.nodeId(), COMMAND, 1L, SINCE)).thenReturn(true);
        when(issues.findByMarker(PRIVATE, promotionMarker(PRIVATE_ISSUE), SINCE))
                .thenReturn(Optional.of(MOVED_ISSUE));
        // The reporter allowed public again, and a second /publish published the moved issue.
        when(issues.findByMarker(PUBLIC, promotionMarker(MOVED_ISSUE), SINCE)).thenReturn(Optional.of(ISSUE));

        publish();
        assertThat(publish(MOVED_ISSUE, 1, false)).isEqualTo(new ActionResult.Done(stored(PUBLIC, ISSUE)));
        neverCreates();
        assertThat(filing.getRoute()).isEqualTo(FilingRoute.PUBLIC);
        assertThat(reports.current(reportId)).contains(at(PUBLIC, ISSUE));
        verify(updates).close(PRIVATE, MOVED_ISSUE.number(), "completed");
    }

    // The attempts of a publication across the upgrade

    @Test
    void shouldRecordThePublicIssueThatACommandCreatedBeforeThisReleaseUnderTheEarlierMarker() {
        var filing = publishable();
        frozen();
        when(issues.findByMarker(PUBLIC, earlierMarker(), SINCE)).thenReturn(Optional.of(ISSUE));

        assertThat(publish()).isEqualTo(new ActionResult.Done(stored(PUBLIC, ISSUE)));
        neverCreates();
        verify(updates).comment(eq(PRIVATE), eq(PRIVATE_ISSUE.number()), contains("Published as org/public#7"));
        verify(updates).close(PRIVATE, PRIVATE_ISSUE.number(), "completed");
        assertThat(filing.getRoute()).isEqualTo(FilingRoute.PUBLIC);
        assertThat(reports.current(reportId)).contains(at(PUBLIC, ISSUE));
    }

    @Test
    void shouldNeverReadTheEarlierMarkerInThePrivateDestination() {
        publishable();
        // An earlier publication that the reporter made private keeps the earlier marker there.
        when(issues.findByMarker(PRIVATE, earlierMarker(), SINCE)).thenReturn(Optional.of(MOVED_ISSUE));
        when(issues.create(eq(PUBLIC), anyString(), anyString(), any())).thenReturn(ISSUE);

        assertThat(publish()).isEqualTo(new ActionResult.Done(stored(PUBLIC, ISSUE)));
        verify(issues, never()).findByMarker(eq(PRIVATE), eq(earlierMarker()), any());
    }

    @Test
    void shouldLocateAPublicationUnderTheEarlierMarkerInTheFrozenRecipient() {
        privateReport();
        frozen();
        when(issues.findByMarker(eq(PUBLIC), eq(earlierMarker()), any())).thenReturn(Optional.of(ISSUE));

        assertThat(publishCheck()).isEqualTo(new CheckResult.Located());
    }

    @Test
    void shouldPublishAnIssueThatTheReporterMadePrivateAndAllowedPublicAgainUnderAFreshMarker() {
        var filing = publishable(madePrivateBefore());
        // The report's own issue still carries the marker of its first publication.
        when(issues.findByMarker(PRIVATE, promotionMarker(ORIGINAL_ISSUE), SINCE))
                .thenReturn(Optional.of(PRIVATE_ISSUE));
        when(issues.create(eq(PUBLIC), anyString(), anyString(), any())).thenReturn(ISSUE);

        assertThat(publish()).isEqualTo(new ActionResult.Done(stored(PUBLIC, ISSUE)));
        verify(issues).findByMarker(PRIVATE, promotionMarker(PRIVATE_ISSUE), SINCE);
        verify(issues).create(eq(PUBLIC), anyString(), contains(promotionMarker(PRIVATE_ISSUE)), any());
        verify(issues, never()).findByMarker(any(), eq(promotionMarker(ORIGINAL_ISSUE)), any());
        verify(updates, never()).comment(any(), anyLong(), contains("did not allow public"));
        assertThat(filing.getRoute()).isEqualTo(FilingRoute.PUBLIC);
    }

    @Test
    void shouldCreateThePublicIssueOnlyAfterBothRepositoriesShowNone() {
        publishable();
        when(issues.create(eq(PUBLIC), anyString(), anyString(), any())).thenReturn(ISSUE);

        assertThat(publish()).isEqualTo(new ActionResult.Done(stored(PUBLIC, ISSUE)));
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
        neverCreates();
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
        assertThat(place(publication(PRIVATE_ISSUE))).isNull();
        assertThat(filing.getPublishRequestedBy()).isEqualTo("maintainer");
    }

    @ParameterizedTest
    @MethodSource("answersWithoutThePrivateRepository")
    void shouldNotCreateThePublicIssueWhenThePrivateRepositoryIsUnreachable(Optional<Repository> answer) {
        publishable();
        when(issues.repository(PRIVATE.fullName())).thenReturn(answer);

        assertThat(publish()).isInstanceOf(ActionResult.Retry.class);
        neverCreates();
        verify(updates, never()).comment(any(), anyLong(), anyString());
        verify(issues, never()).findByMarker(eq(NAME_TAKEN), anyString(), any());
    }

    @Test
    void shouldSayThatTheReportCannotBePublishedNowWhenThePrivateRepositoryStaysUnreachable() {
        publishable();
        when(issues.repository(PRIVATE.fullName())).thenReturn(Optional.empty());

        assertThat(publish(PRIVATE_ISSUE, FilingService.MAX_ATTEMPTS, false)).isEqualTo(REFUSED);
        neverCreates();
        verify(updates)
                .comment(
                        eq(PRIVATE),
                        eq(PRIVATE_ISSUE.number()),
                        contains("cannot be published now: the private repository is unreachable"));
    }

    @Test
    void shouldPostARefusalAtOnceWhenThePrivateRepositoryIsUnreachable() {
        publishable().setAllowPublic(false);
        when(issues.repository(PRIVATE.fullName())).thenReturn(Optional.empty());

        assertThat(publish()).isEqualTo(REFUSED);
        verify(updates).comment(eq(PRIVATE), eq(PRIVATE_ISSUE.number()), contains("did not allow public"));
    }

    // The attempts of a publication after an unclear one

    @Test
    void shouldNotPublishAgainWhileTheIssueOfALostAnswerIsNotFound() {
        var filing = publishable();
        frozen();

        assertThat(publish(PRIVATE_ISSUE, 2, true)).isEqualTo(LOOKS_AGAIN);
        verify(issues).findByMarker(PUBLIC, promotionMarker(PRIVATE_ISSUE), SINCE);
        neverCreates();
        verify(updates, never()).comment(any(), anyLong(), anyString());
        assertThat(filing.getPublishRequestedBy()).isEqualTo("maintainer");
    }

    @Test
    void shouldNotRefuseACommandWhileItsPublicIssueMayExist() {
        publishable().setAllowPublic(false);
        frozen();

        assertThat(publish(PRIVATE_ISSUE, 2, true)).isEqualTo(LOOKS_AGAIN);
        verify(updates, never()).comment(any(), anyLong(), anyString());
    }

    @Test
    void shouldFinishARefusalWhoseCommentWasUnclear() {
        publishable().setAllowPublic(false);

        assertThat(publish(PRIVATE_ISSUE, 2, true)).isEqualTo(REFUSED);
        verify(updates).comment(eq(PRIVATE), eq(PRIVATE_ISSUE.number()), contains("did not allow public"));
    }

    @Test
    void shouldForgetTheRecipientBeforeItCommentsARefusal() {
        publishable().setAllowPublic(false);
        var publication = frozen();
        doThrow(new ProductFeedbackIssues.Unknown("timeout", null))
                .when(updates)
                .comment(any(), anyLong(), anyString());

        assertThat(publish()).isInstanceOf(ActionResult.Reread.class);
        assertThat(actions.get(publication.id()).place())
                .as("the comment's mark is no sign of a public issue")
                .isNull();
    }

    @Test
    void shouldKeepTheRecipientOfARefusalWhenTheAttemptLostItsLease() {
        publishable().setAllowPublic(false);
        var publication = frozen();

        assertThat(adapter.execute(attempt(
                        publication, new FileIssueAdapter.Publish(reportId, COMMAND), 1, false, false, proof -> false)))
                .isEqualTo(new ActionResult.Abandoned());
        assertThat(place(publication)).isEqualTo(IssuePlace.in(PUBLIC, SINCE));
        verify(updates, never()).comment(any(), anyLong(), anyString());
    }

    @Test
    void shouldOnlyCommentAndCloseWhenTheReportIsAlreadyPublic() {
        var filing = publicWithOpenCommand();

        assertThat(publish(ORIGINAL_ISSUE, 2, true)).isEqualTo(new ActionResult.Done(stored(PUBLIC, ISSUE)));
        verify(issues, never()).findByMarker(any(), anyString(), any());
        neverCreates();
        verify(updates).comment(eq(PRIVATE), eq(ORIGINAL_ISSUE.number()), contains("Published as org/public#7"));
        verify(updates).close(PRIVATE, ORIGINAL_ISSUE.number(), "completed");
        end(publication(ORIGINAL_ISSUE), ActionState.DONE, ActionStopReason.COMPLETED, stored(PUBLIC, ISSUE));
        assertThat(filing.getPublishRequestedBy()).isNull();
        assertThat(filing.getRoute()).isEqualTo(FilingRoute.PUBLIC);
    }

    // The removal of an erased report's issue

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void shouldResolveTheRecordedRepositoryOfAHandedOverReport(boolean hasRepositoryId) {
        var filing = reported(FilingRoute.PRIVATE, PRIVATE);
        if (!hasRepositoryId) filing.setRepositoryId(null);
        filing.setInstallationId(null);
        when(issues.findByMarker(PRIVATE, reportId.toString(), SINCE)).thenReturn(Optional.of(PRIVATE_ISSUE));

        erase(filing);

        var row = removalOf(firstKey());
        assertThat(removalCheck(row)).isEqualTo(foundAt(at(PRIVATE, PRIVATE_ISSUE)));
        assertThat(scrub(row)).isEqualTo(new ActionResult.Done(null));
        scrubbed(PRIVATE, PRIVATE_ISSUE);
    }

    @Test
    void shouldCheckTheKnownRepositoryIdWhenOnlyTheInstallationIdIsMissing() {
        var filing = reported(FilingRoute.PUBLIC, PUBLIC);
        filing.setInstallationId(null);
        when(issues.repository(PUBLIC.fullName())).thenReturn(Optional.of(NAME_TAKEN));

        erase(filing);

        var row = removalOf(firstKey());
        assertThat(removalCheck(row)).isEqualTo(new CheckResult.Unknown());
        assertThat(scrub(row)).isInstanceOf(ActionResult.Retry.class);
        verify(issues, never()).findByMarker(any(), anyString(), any());
        verifyNoInteractions(updates);
    }

    @Test
    void shouldScrubTheAlreadyMovedIssueOnTheFirstAttempt() {
        var row = removal(at(PUBLIC, ISSUE));
        when(issues.findByMarker(PRIVATE, reportId.toString(), SINCE)).thenReturn(Optional.of(MOVED_ISSUE));

        assertThat(scrub(row)).isEqualTo(new ActionResult.Done(null));

        verify(updates, never()).transfer(any(), any());
        scrubbed(PRIVATE, MOVED_ISSUE);
    }

    @Test
    void shouldLocateTheErasedIssueInThePrivateRepositoryWhenItMovedThere() {
        var row = removal(at(PUBLIC, ISSUE));
        when(issues.findByMarker(PRIVATE, reportId.toString(), SINCE)).thenReturn(Optional.of(ORIGINAL_ISSUE));

        var result = removalCheck(row);
        assertThat(result).isEqualTo(foundAt(at(PRIVATE, ORIGINAL_ISSUE)));
        followUp(row, new FileIssueAdapter.Remove(reportId), result);
        assertThat(place(row)).isEqualTo(at(PRIVATE, ORIGINAL_ISSUE));
    }

    @Test
    void shouldLocateTheIssueWhereItsActionSaysWhenItHasNotMoved() {
        when(issues.findByMarker(argThat(is(PUBLIC)), eq(reportId.toString()), eq(SINCE)))
                .thenReturn(Optional.of(ISSUE));

        assertThat(removalCheck(removal(at(PUBLIC, ISSUE)))).isEqualTo(foundAt(at(PUBLIC, ISSUE)));
    }

    /**
     * The scrub may have run in the lost interval: it kept the number, moved and edited the issue, and the restore lost
     * the number. No read can tell that from an issue that was never created.
     */
    @ParameterizedTest
    @CsvSource({"true", "false"})
    void shouldHandARemovalWithoutANumberToAnAdminWhenNoRepositoryShowsItsIssue(boolean publicIssue) {
        assertThat(removalCheck(removal(IssuePlace.in(publicIssue ? PUBLIC : PRIVATE, SINCE))))
                .isEqualTo(MARKER_REMOVED);
    }

    @Test
    void shouldNotClaimAnythingAboutTheScrubWhenTheReadFails() {
        when(issues.findByMarker(PRIVATE, reportId.toString(), SINCE))
                .thenThrow(new ProductFeedbackIssues.Unknown("timeout", null));
        var row = removal(IssuePlace.in(PUBLIC, SINCE));

        assertThatThrownBy(() -> removalCheck(row)).isInstanceOf(ProductFeedbackIssues.Unknown.class);
    }

    @Test
    void shouldNotLookForAMoveToARepositoryThatIsNotPrivate() {
        when(issues.repository(PRIVATE.fullName()))
                .thenReturn(Optional.of(new Repository(2, "R_priv", "org/private", 9, false)));

        assertThat(removalCheck(removal(at(PUBLIC, ISSUE)))).isEqualTo(new CheckResult.Located());
        verify(issues, never()).findByMarker(any(), anyString(), any());
    }

    @Test
    void shouldHandAKnownIssueToAnAdminWhenItsMarkerIsGoneEverywhere() {
        assertThat(removalCheck(removal(at(PUBLIC, ISSUE)))).isEqualTo(MARKER_REMOVED);
    }

    @ParameterizedTest
    @MethodSource("answersWithoutThePrivateRepository")
    void shouldProveNothingAboutTheScrubWhenThePrivateRepositoryIsUnreachable(Optional<Repository> answer) {
        when(issues.repository(PRIVATE.fullName())).thenReturn(answer);

        assertThat(removalCheck(removal(at(PUBLIC, ISSUE)))).isEqualTo(new CheckResult.Unknown());
        verify(issues, never()).findByMarker(eq(NAME_TAKEN), anyString(), any());
    }

    @Test
    void shouldRepeatAPrivateScrubWithoutAReadWhenItsIssueIsKnown() {
        assertThat(removalCheck(removal(at(PRIVATE, PRIVATE_ISSUE)))).isEqualTo(new CheckResult.Located());
        verifyNoInteractions(issues);
    }

    /** Two issues carry one marker, so a search answers with neither. The number needs no search. */
    @Test
    void shouldScrubAKnownIssueAtOnceWhenAnotherIssueCarriesItsMarker() {
        when(issues.findByMarker(argThat(is(PRIVATE)), anyString(), any()))
                .thenThrow(new ProductFeedbackIssues.Ambiguous("several"));
        when(updates.transfer(ISSUE, PRIVATE)).thenReturn(MOVED_AGAIN);

        assertThat(scrubAgain(removal(at(PUBLIC, ISSUE)))).isEqualTo(new ActionResult.Done(null));
        scrubbed(PRIVATE, MOVED_AGAIN);
    }

    @Test
    void shouldScrubNeitherOfTwoIssuesWithOneMarkerWithoutANumber() {
        when(issues.findByMarker(argThat(is(PRIVATE)), anyString(), any()))
                .thenThrow(new ProductFeedbackIssues.Ambiguous("several"));

        // Another action can scrub one of the two, so a later attempt can find a single issue.
        assertThat(scrub(removal(IssuePlace.in(PRIVATE, SINCE)))).isInstanceOf(ActionResult.Retry.class);
        verifyNoInteractions(updates);
    }

    @Test
    void shouldLocateTheLivePublicIssueAfterARestoreNotTheReportsClosedPrivateIssue() {
        publishedOnce();
        staleIssuesInThePrivateRepository(promotionMarker(ORIGINAL_ISSUE));
        when(issues.findByMarker(argThat(is(PUBLIC)), eq(promotionMarker(ORIGINAL_ISSUE)), eq(SINCE)))
                .thenReturn(Optional.of(ISSUE));

        erase(reported(FilingRoute.PUBLIC, PUBLIC));

        assertThat(removalCheck(removalOf(publicationKey(ORIGINAL_ISSUE)))).isEqualTo(foundAt(at(PUBLIC, ISSUE)));
    }

    @Test
    void shouldLocateTheSecondPublicationAfterARestoreNotTheFirstPublicationsMovedCopy() {
        publishedTwice();
        staleIssuesInThePrivateRepository(promotionMarker(MOVED_ISSUE));
        when(issues.findByMarker(argThat(is(PUBLIC)), eq(promotionMarker(MOVED_ISSUE)), eq(SINCE)))
                .thenReturn(Optional.of(ISSUE));

        erase(reported(FilingRoute.PUBLIC, PUBLIC));

        assertThat(removalCheck(removalOf(publicationKey(MOVED_ISSUE)))).isEqualTo(foundAt(at(PUBLIC, ISSUE)));
        // The first publication's moved copy has its own action, with its number: it needs no read.
        var copy = removalOf(publicationKey(ORIGINAL_ISSUE));
        assertThat(place(copy)).isEqualTo(at(PRIVATE, MOVED_ISSUE));
        assertThat(removalCheck(copy)).isEqualTo(new CheckResult.Located());
    }

    @Test
    void shouldHandASecondPublicationToAnAdminWhenOnlyTheReportsOtherIssuesCarryItsMarkers() {
        publishedTwice();
        staleIssuesInThePrivateRepository(promotionMarker(MOVED_ISSUE));

        erase(reported(FilingRoute.PUBLIC, PUBLIC));

        assertThat(removalCheck(removalOf(publicationKey(MOVED_ISSUE)))).isEqualTo(MARKER_REMOVED);
    }

    @Test
    void shouldMoveAndScrubTheSecondPublicationWhenARetryFindsOnlyTheFirstPublicationsMovedCopy() {
        publishedTwice();
        staleIssuesInThePrivateRepository(promotionMarker(MOVED_ISSUE));
        when(updates.transfer(ISSUE, PRIVATE)).thenReturn(MOVED_AGAIN);
        erase(reported(FilingRoute.PUBLIC, PUBLIC));
        var row = removalOf(publicationKey(MOVED_ISSUE));

        // The first attempt's move answered unclearly, so this one reads back before it writes.
        assertThat(scrubAgain(row)).isEqualTo(new ActionResult.Done(null));
        scrubbed(PRIVATE, MOVED_AGAIN);
        neverScrubs(MOVED_ISSUE);
        neverScrubs(ORIGINAL_ISSUE);
        assertThat(place(row)).isEqualTo(at(PRIVATE, MOVED_AGAIN));
    }

    // The issues of a report that was erased before this release

    @Test
    void shouldLocateThePublicIssueOfAnEarlierErasureNotTheClosedPrivateIssue() {
        var row = erasedBeforeThisRelease();
        // The report's closed private issue carries the report's marker, which the action has.
        when(issues.findByMarker(PRIVATE, reportId.toString(), SINCE)).thenReturn(Optional.of(ORIGINAL_ISSUE));
        when(issues.findByMarker(argThat(is(PUBLIC)), eq(earlierMarker()), eq(SINCE)))
                .thenReturn(Optional.of(ISSUE));

        assertThat(removalCheck(row)).isEqualTo(foundAt(at(PUBLIC, ISSUE)));
        verify(issues, never()).findByMarker(argThat(is(PRIVATE)), eq(earlierMarker()), any());
    }

    @Test
    void shouldHandAMovedIssueOfAnEarlierErasureToAnAdmin() {
        var row = erasedBeforeThisRelease();
        when(issues.findByMarker(PRIVATE, reportId.toString(), SINCE)).thenReturn(Optional.of(ORIGINAL_ISSUE));
        // The scrub moved the issue, which keeps the earlier marker in the private destination.
        when(issues.findByMarker(PRIVATE, earlierMarker(), SINCE)).thenReturn(Optional.of(MOVED_AGAIN));

        assertThat(removalCheck(row)).isEqualTo(MARKER_REMOVED);
    }

    @Test
    void shouldMoveTheIssueOfAnEarlierErasureAgainNotScrubTheClosedPrivateIssue() {
        var row = erasedBeforeThisRelease();
        when(issues.findByMarker(PRIVATE, reportId.toString(), SINCE)).thenReturn(Optional.of(ORIGINAL_ISSUE));
        when(updates.transfer(ISSUE, PRIVATE)).thenReturn(MOVED_AGAIN);

        // The first attempt's move answered unclearly, so this one reads back before it writes.
        assertThat(scrubAgain(row)).isEqualTo(new ActionResult.Done(null));
        scrubbed(PRIVATE, MOVED_AGAIN);
        neverScrubs(ORIGINAL_ISSUE);
    }

    @Test
    void shouldScrubAPublicIssueThatACommandCreatedBeforeThisReleaseWhenTheReporterIsErased() {
        // A /publish created the issue before the upgrade, and its action waited for a retry across it.
        var filing = publishable();
        frozen();
        when(issues.findByMarker(argThat(is(PUBLIC)), eq(earlierMarker()), eq(SINCE)))
                .thenReturn(Optional.of(ISSUE));
        when(updates.transfer(ISSUE, PRIVATE)).thenReturn(MOVED_AGAIN);

        erase(filing);

        assertThat(publicRemovals())
                .extracting(IssueAction::key)
                .containsExactlyInAnyOrder(publicationKey(PRIVATE_ISSUE), earlierKey());
        assertThat(scrub(removalOf(publicationKey(PRIVATE_ISSUE))))
                .as("its write may have run, so an empty search is no proof")
                .isInstanceOf(ActionResult.Retry.class);
        assertThat(scrub(removalOf(earlierKey()))).isEqualTo(new ActionResult.Done(null));
        scrubbed(PRIVATE, MOVED_AGAIN);
        assertThat(place(removalOf(earlierKey()))).isEqualTo(at(PRIVATE, MOVED_AGAIN));
    }

    // A publication that a restore lost

    @Test
    void shouldLookForALostPublicationInThePublicDestinationWhenTheReporterIsErased() {
        erase(filedPrivately());

        assertThat(publicRemovals())
                .extracting(IssueAction::key)
                .containsExactlyInAnyOrder(publicationKey(PRIVATE_ISSUE), earlierKey());
        assertThat(publicRemovals()).allSatisfy(row -> assertThat(place(row)).isEqualTo(byName(PUBLIC)));
        // Erasure never reads GitHub.
        verifyNoInteractions(issues);
    }

    @Test
    void shouldLookForNoLostPublicationWithoutAPublicDestination() {
        destination.setPublicRepository(null);

        erase(filedPrivately());

        assertThat(publicRemovals()).isEmpty();
    }

    @Test
    void shouldKeepACleanupPendingWhenGitHubStillShowsTheIssueOpen() {
        when(updates.states(List.of(PRIVATE_ISSUE.nodeId())))
                .thenReturn(List.of(
                        new ProductFeedbackIssues.IssueState(PRIVATE_ISSUE.nodeId(), true, null, List.of(), null)));

        assertThat(scrub(removal(at(PRIVATE, PRIVATE_ISSUE)))).isInstanceOf(ActionResult.Reread.class);
    }

    @Test
    void shouldKeepTheRepositoryOfAQueuedSearchWhenTheDestinationChanges() {
        var row = lostPublication();
        destination.setPublicRepository("org/another");
        when(issues.findByMarker(PUBLIC, promotionMarker(PRIVATE_ISSUE), SINCE)).thenReturn(Optional.of(ISSUE));
        when(updates.transfer(ISSUE, PRIVATE)).thenReturn(MOVED_AGAIN);

        assertThat(scrub(row)).isEqualTo(new ActionResult.Done(null));
        verify(issues, never()).repository("org/another");
        scrubbed(PRIVATE, MOVED_AGAIN);
    }

    @Test
    void shouldResolveTheRepositoryThenMoveAndScrubAPublicationThatARestoreLost() {
        when(issues.findByMarker(PUBLIC, promotionMarker(PRIVATE_ISSUE), SINCE)).thenReturn(Optional.of(ISSUE));
        when(updates.transfer(ISSUE, PRIVATE)).thenReturn(MOVED_AGAIN);
        var row = lostPublication();

        assertThat(scrub(row)).isEqualTo(new ActionResult.Done(null));
        scrubbed(PRIVATE, MOVED_AGAIN);
        assertThat(place(row)).isEqualTo(at(PRIVATE, MOVED_AGAIN));
    }

    @Test
    void shouldEndTheSearchWithoutAStepOnlyAfterTheResolvedRepositoryShowsNoIssue() {
        var row = lostPublication();

        assertThat(scrub(row)).isEqualTo(new ActionResult.Cancelled(ActionStopReason.ABSENT));
        verify(issues).findByMarker(PUBLIC, promotionMarker(PRIVATE_ISSUE), SINCE);
        verifyNoInteractions(updates);
        assertThat(place(row)).isEqualTo(IssuePlace.in(PUBLIC, SINCE));
    }

    @Test
    void shouldKeepTheRepositorysNameForAnAdminWhenItDoesNotResolve() {
        when(issues.repository(PUBLIC.fullName())).thenReturn(Optional.empty());
        var row = lostPublication();

        assertThat(scrub(row)).isInstanceOf(ActionResult.Retry.class);
        verify(issues, never()).findByMarker(any(), anyString(), any());
        assertThat(place(row)).isEqualTo(byName(PUBLIC));
    }

    @Test
    void shouldLocateAPublicationThatARestoreLostByTheRepositorysName() {
        when(issues.findByMarker(PUBLIC, promotionMarker(PRIVATE_ISSUE), SINCE)).thenReturn(Optional.of(ISSUE));
        var row = lostPublication();

        var result = removalCheck(row);
        assertThat(result).isEqualTo(foundAt(at(PUBLIC, ISSUE)));
        followUp(row, new FileIssueAdapter.Remove(reportId), result);
        assertThat(place(row)).isEqualTo(at(PUBLIC, ISSUE));
    }

    @Test
    void shouldProveNothingAboutALostPublicationWhoseRepositoryDoesNotResolve() {
        when(issues.repository(PUBLIC.fullName())).thenReturn(Optional.empty());

        assertThat(removalCheck(lostPublication())).isEqualTo(new CheckResult.Unknown());
    }

    @Test
    void shouldLookForALostPublicationWhenTheScrubFindsAPrivateIssueThatTheBackupLacked() {
        // The backup holds the filing before its private issue existed, so erasure cannot derive a promotion marker.
        erase(beingFiled(FilingRoute.PRIVATE, PRIVATE));
        assertThat(actions.removals()).extracting(IssueAction::key).containsExactly(firstKey());
        when(issues.findByMarker(argThat(is(PRIVATE)), eq(reportId.toString()), eq(SINCE)))
                .thenReturn(Optional.of(PRIVATE_ISSUE));

        assertThat(scrub(removalOf(firstKey()))).isEqualTo(new ActionResult.Done(null));
        scrubbed(PRIVATE, PRIVATE_ISSUE);
        assertThat(publicRemovals())
                .extracting(IssueAction::key)
                .containsExactlyInAnyOrder(publicationKey(PRIVATE_ISSUE), earlierKey());
        assertThat(publicRemovals()).allSatisfy(row -> assertThat(place(row)).isEqualTo(byName(PUBLIC)));

        // The publication after the backup is then found and scrubbed.
        when(issues.findByMarker(PUBLIC, promotionMarker(PRIVATE_ISSUE), SINCE)).thenReturn(Optional.of(ISSUE));
        when(updates.transfer(ISSUE, PRIVATE)).thenReturn(MOVED_AGAIN);
        assertThat(scrub(removalOf(publicationKey(PRIVATE_ISSUE)))).isEqualTo(new ActionResult.Done(null));
        scrubbed(PRIVATE, MOVED_AGAIN);
    }

    @Test
    void shouldLookForNoLostPublicationOfAReportFiledOnThePublicRoute() {
        erase(publicFiled());

        assertThat(actions.removals()).extracting(IssueAction::key).containsExactly(firstKey());
    }

    @Test
    void shouldLookForNoLostPublicationWhenTheScrubFindsThePublicIssueThatTheBackupLacked() {
        erase(beingFiled(FilingRoute.PUBLIC, PUBLIC));
        when(issues.findByMarker(argThat(is(PUBLIC)), eq(reportId.toString()), eq(SINCE)))
                .thenReturn(Optional.of(ISSUE));
        when(updates.transfer(ISSUE, PRIVATE)).thenReturn(MOVED_AGAIN);

        assertThat(scrub(removalOf(firstKey()))).isEqualTo(new ActionResult.Done(null));
        scrubbed(PRIVATE, MOVED_AGAIN);
        assertThat(actions.removals()).extracting(IssueAction::key).containsExactly(firstKey());
    }

    @Test
    void shouldScrubTheMovedCopyOfALostPublicationWhenTheReporterMadeItPrivate() {
        // The public repository no longer shows the publication: Make private moved it, and the move kept its marker.
        when(issues.findByMarker(PRIVATE, promotionMarker(PRIVATE_ISSUE), SINCE))
                .thenReturn(Optional.of(MOVED_ISSUE));
        var row = lostPublication();

        assertThat(scrub(row)).isEqualTo(new ActionResult.Done(null));
        verify(updates, never()).transfer(any(), any());
        scrubbed(PRIVATE, MOVED_ISSUE);
        assertThat(place(row)).isEqualTo(at(PRIVATE, MOVED_ISSUE));
    }

    @ParameterizedTest
    @MethodSource("answersWithoutThePrivateRepository")
    void shouldGoOnWithTheSearchWhenThePrivateDestinationThatMayHoldTheMoveIsUnreachable(Optional<Repository> answer) {
        when(issues.repository(PRIVATE.fullName())).thenReturn(answer);

        assertThat(scrub(lostPublication())).isInstanceOf(ActionResult.Retry.class);
        verify(issues).findByMarker(PUBLIC, promotionMarker(PRIVATE_ISSUE), SINCE);
        verify(issues, never()).findByMarker(eq(NAME_TAKEN), anyString(), any());
        verifyNoInteractions(updates);
    }

    @Test
    void shouldReadAFrozenRecipientByItsIdsWhenItsNameNowLeadsToAnotherRepository() {
        var filing = publishable();
        frozen();
        when(issues.repository(PUBLIC.fullName()))
                .thenReturn(Optional.of(new Repository(77, "R_new", "org/public", 9, false)));
        when(issues.findByMarker(argThat(is(PUBLIC)), eq(promotionMarker(PRIVATE_ISSUE)), eq(SINCE)))
                .thenReturn(Optional.of(ISSUE));
        when(updates.transfer(ISSUE, PRIVATE)).thenReturn(MOVED_AGAIN);

        erase(filing);

        assertThat(scrub(removalOf(publicationKey(PRIVATE_ISSUE)))).isEqualTo(new ActionResult.Done(null));
        scrubbed(PRIVATE, MOVED_AGAIN);
    }

    @Test
    void shouldScrubAPublicIssueWhereItIsWhenThePrivateNameLeadsToAnotherRepository() {
        when(issues.repository(PRIVATE.fullName())).thenReturn(Optional.of(NAME_TAKEN));

        assertThat(scrub(removal(at(PUBLIC, ISSUE)))).isEqualTo(new ActionResult.Done(null));
        verify(updates, never()).transfer(any(), any());
        scrubbed(PUBLIC, ISSUE);
    }

    @Test
    void shouldNotScrubByThePrivateNameInAnotherRepository() {
        when(issues.repository(PRIVATE.fullName())).thenReturn(Optional.of(NAME_TAKEN));
        var row = removal(byName(PRIVATE));

        assertThat(removalCheck(row)).isEqualTo(new CheckResult.Unknown());
        assertThat(scrub(row)).isInstanceOf(ActionResult.Retry.class);
        verify(issues, never()).findByMarker(any(), anyString(), any());
        verifyNoInteractions(updates);
    }

    @Test
    void shouldMoveNoIssueWhenThePrivateNameLeadsToAnotherRepository() {
        when(issues.repository(PRIVATE.fullName())).thenReturn(Optional.of(NAME_TAKEN));
        var executor = mock(ActionExecutor.class);
        var transfers = new IssueTransfers(executor, issues, destinations);
        publicFiled();
        report();

        assertThatThrownBy(() -> myReports(transfers).makePrivate(1L, reportId))
                .isInstanceOfSatisfying(
                        ResponseStatusException.class,
                        refused -> assertThat(refused.getReason())
                                .isEqualTo("The private repository is unreachable or not private."));
        verifyNoInteractions(executor);
    }

    @Test
    void shouldHandALostPublicationToAnAdminWhenGitHubRefusesItsRepositoryName() {
        when(issues.repository(PUBLIC.fullName()))
                .thenThrow(new ProductFeedbackIssues.Refused("A GitHub repository must have an owner and a name."));
        var row = lostPublication();

        assertThat(scrub(row)).isEqualTo(new ActionResult.Failed(ActionStopReason.REJECTED));
        assertThat(place(row)).isEqualTo(byName(PUBLIC));
    }

    // Reports

    private ProductFeedbackFiling stored(ProductFeedbackFiling filing) {
        when(filings.findById(reportId)).thenReturn(Optional.of(filing));
        when(filings.lock(reportId)).thenReturn(Optional.of(filing));
        return filing;
    }

    /** A filed report, whose issues the test adds. */
    private ProductFeedbackFiling reported(FilingRoute route, Repository repository) {
        var filing = new ProductFeedbackFiling(reportId, FilingState.HANDED_OVER, true, SINCE);
        filing.setIssueOpen(true);
        filing.setRoute(route);
        filing.setReason(FilingReason.NONE);
        filing.setFirstAttemptAt(SINCE);
        frozenRepository(filing, repository);
        return stored(filing);
    }

    /** A private report without the time of its first attempt. */
    private ProductFeedbackFiling privateReport() {
        filed(firstKey(), PRIVATE, PRIVATE_ISSUE);
        return privateFiling();
    }

    private ProductFeedbackFiling privateFiling() {
        var filing = new ProductFeedbackFiling(reportId, FilingState.HANDED_OVER, true, SINCE);
        filing.setIssueOpen(true);
        filing.setRoute(FilingRoute.PRIVATE);
        filing.setPublishRequestedAt(SINCE);
        return stored(filing);
    }

    /** A private report whose issue a publication and a move to the private repository made. */
    private ProductFeedbackFiling madePrivateBefore() {
        filed(firstKey(), PRIVATE, ORIGINAL_ISSUE);
        filed(publicationKey(ORIGINAL_ISSUE), PRIVATE, PRIVATE_ISSUE);
        return privateFiling();
    }

    private ProductFeedbackFiling publishable() {
        return publishable(privateReport());
    }

    /** A private report with an open command of a maintainer, which every check of a publication allows. */
    private ProductFeedbackFiling publishable(ProductFeedbackFiling filing) {
        filing.setReason(FilingReason.NONE);
        frozenRepository(filing, PRIVATE);
        filing.setFirstAttemptAt(SINCE);
        filing.setPublishRequestedBy("maintainer");
        filing.setPublishRequestedAt(COMMAND);
        filing.setDraft("{}");
        filing.setDraftedAt(SINCE);
        var consent = new ProductFeedbackConsent(1L, true, false, destination.getNoticeVersion(), SINCE);
        filing.setConsentId(consent.getId());
        when(routing.consentCurrent(filing, destination)).thenAnswer(call -> filing.isAllowPublic());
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

    /** A published report whose command is still open: its comment and close are not done. */
    private ProductFeedbackFiling publicWithOpenCommand() {
        publishedOnce();
        var filing = reported(FilingRoute.PUBLIC, PUBLIC);
        filing.setPublishRequestedBy("maintainer");
        filing.setPublishRequestedAt(COMMAND);
        report();
        return filing;
    }

    private ProductFeedbackFiling filedPrivately() {
        filed(firstKey(), PRIVATE, PRIVATE_ISSUE);
        return reported(FilingRoute.PRIVATE, PRIVATE);
    }

    private ProductFeedbackFiling publicFiled() {
        publicFirst();
        return reported(FilingRoute.PUBLIC, PUBLIC);
    }

    /** A report that the backup holds while it is filed: its repository is frozen, and its issue is not known yet. */
    private ProductFeedbackFiling beingFiled(FilingRoute route, Repository repository) {
        var filing = new ProductFeedbackFiling(reportId, FilingState.HANDED_OVER, true, SINCE);
        filing.setRoute(route);
        filing.setFirstAttemptAt(SINCE);
        frozenRepository(filing, repository);
        filing.setRepositoryNodeId(null);
        actions.addHeld(reportId, firstKey(), SINCE);
        return stored(filing);
    }

    private static void frozenRepository(ProductFeedbackFiling filing, Repository repository) {
        filing.setRepository(repository.fullName());
        filing.setRepositoryId(repository.id());
        filing.setRepositoryNodeId(repository.nodeId());
        filing.setInstallationId(repository.installationId());
    }

    private ProductFeedback report() {
        var report = new ProductFeedback(1L, null, ProductFeedback.Kind.BUG, "It breaks", null, "1.0.0");
        ReflectionTestUtils.setField(report, "id", reportId);
        ReflectionTestUtils.setField(report, "createdAt", SINCE);
        when(feedback.findById(reportId)).thenReturn(Optional.of(report));
        return report;
    }

    // Actions

    private String firstKey() {
        return IssueActionKeys.key(reportId);
    }

    private String publicationKey(Issue from) {
        return IssueActionKeys.key(IssueRenderer.promotionMarker(reportId, from.nodeId()));
    }

    private String earlierKey() {
        return IssueActionKeys.key(IssueRenderer.earlierPromotionMarker(reportId));
    }

    private String promotionMarker(Issue from) {
        return IssueRenderer.promotionMarker(reportId, from.nodeId()).toString();
    }

    private String earlierMarker() {
        return IssueRenderer.earlierPromotionMarker(reportId).toString();
    }

    private static IssuePlace at(Repository repository, Issue issue) {
        return IssuePlace.in(repository, SINCE).at(issue);
    }

    private static IssuePlace byName(Repository repository) {
        return IssuePlace.named(repository.fullName(), true, SINCE);
    }

    private String stored(Repository repository, Issue issue) {
        return reports.stored(at(repository, issue));
    }

    private @Nullable IssuePlace place(IssueAction row) {
        return reports.place(actions.get(row.id()).place());
    }

    private IssueAction filed(String key, Repository repository, Issue issue) {
        return actions.add(reportId, key, Wanted.PRESENT, ActionState.DONE, stored(repository, issue), SINCE);
    }

    private IssueAction publicFirst() {
        return filed(firstKey(), PUBLIC, ISSUE);
    }

    private IssueAction publishedOnce() {
        filed(firstKey(), PRIVATE, ORIGINAL_ISSUE);
        return filed(publicationKey(ORIGINAL_ISSUE), PUBLIC, ISSUE);
    }

    /** Published, made private and published again. */
    private IssueAction publishedTwice() {
        filed(firstKey(), PRIVATE, ORIGINAL_ISSUE);
        filed(publicationKey(ORIGINAL_ISSUE), PRIVATE, MOVED_ISSUE);
        return filed(publicationKey(MOVED_ISSUE), PUBLIC, ISSUE);
    }

    private IssueAction byKey(String key) {
        return actions.of(List.of(reportId)).stream()
                .filter(action -> action.key().equals(key))
                .findFirst()
                .orElseThrow();
    }

    /** The action of the publication of this private issue. A {@code /publish} adds it. */
    private IssueAction publication(Issue from) {
        var key = publicationKey(from);
        return actions.of(List.of(reportId)).stream()
                        .anyMatch(action -> action.key().equals(key))
                ? byKey(key)
                : actions.add(reportId, key, Wanted.PRESENT, ActionState.ADMITTED, null, SINCE);
    }

    /** The publication of the report's issue after its public repository was kept, before the issue's create. */
    private IssueAction frozen() {
        return actions.add(
                reportId,
                publicationKey(PRIVATE_ISSUE),
                Wanted.PRESENT,
                ActionState.EXECUTING,
                reports.stored(IssuePlace.in(PUBLIC, SINCE)),
                SINCE);
    }

    private IssueAction removal(IssuePlace place) {
        return actions.add(reportId, firstKey(), Wanted.GONE, ActionState.ADMITTED, reports.stored(place), SINCE);
    }

    /** The upgrade gave the public issue the report's marker, and the closed private one its number too. */
    private IssueAction erasedBeforeThisRelease() {
        actions.add(
                reportId,
                firstKey() + "#" + ORIGINAL_ISSUE.number(),
                Wanted.GONE,
                ActionState.ADMITTED,
                stored(PRIVATE, ORIGINAL_ISSUE),
                SINCE);
        return removal(at(PUBLIC, ISSUE));
    }

    private void erase(ProductFeedbackFiling filing) {
        when(filings.lockAllByAccount(1L)).thenReturn(List.of(filing));
        new IssueErasure(filings, actions, reports, destinations, feedback, new MockEnvironment(), Clock.systemUTC())
                .ofAccount(1L);
    }

    private IssueAction lostPublication() {
        erase(filedPrivately());
        return removalOf(publicationKey(PRIVATE_ISSUE));
    }

    private IssueAction removalOf(String key) {
        var action = byKey(key);
        assertThat(action.wanted()).isEqualTo(Wanted.GONE);
        return action;
    }

    private List<IssueAction> publicRemovals() {
        return actions.removals().stream()
                .filter(action -> Objects.requireNonNull(place(action)).publicIssue())
                .toList();
    }

    /** In the private destination, every marker but this one finds an issue of the report that is not the one asked for. */
    private void staleIssuesInThePrivateRepository(String own) {
        when(issues.findByMarker(eq(PRIVATE), anyString(), any())).thenAnswer(read -> {
            String marker = read.getArgument(1);
            if (marker.equals(own)) return Optional.empty();
            return Optional.of(marker.equals(reportId.toString()) ? ORIGINAL_ISSUE : MOVED_ISSUE);
        });
    }

    // Attempts and checks

    private ActionAttempt attempt(
            IssueAction row, FileIssueAdapter.Wish wish, int attempt, boolean writeStarted, boolean lookFirst) {
        return attempt(row, wish, attempt, writeStarted, lookFirst, BooleanSupplier::getAsBoolean);
    }

    private ActionAttempt attempt(
            IssueAction row,
            FileIssueAdapter.Wish wish,
            int attempt,
            boolean writeStarted,
            boolean lookFirst,
            ActionAttempt.Fence fence) {
        return new ActionAttempt(
                row.id(),
                null,
                IssueActions.KIND,
                row.key(),
                row.key(),
                FileIssueAdapter.payload(mapper, wish),
                attempt,
                1,
                writeStarted,
                lookFirst,
                actions.get(row.id()).place(),
                fence,
                null);
    }

    private ActionCheck action(IssueAction row, FileIssueAdapter.Wish wish, boolean mayHaveWritten) {
        return new ActionCheck(
                row.id(),
                null,
                IssueActions.KIND,
                row.key(),
                row.key(),
                FileIssueAdapter.payload(mapper, wish),
                actions.get(row.id()).place(),
                null,
                Instant.now(),
                mayHaveWritten);
    }

    private CheckResult check(IssueAction row, FileIssueAdapter.Wish wish, boolean mayHaveWritten) {
        return adapter.check(action(row, wish, mayHaveWritten));
    }

    private void followUp(IssueAction row, FileIssueAdapter.Wish wish, CheckResult result) {
        adapter.apply(action(row, wish, false), ((CheckResult.WithFollowUp) result).data());
    }

    private static CheckResult foundAt(IssuePlace place) {
        return new CheckResult.WithFollowUp(new CheckResult.Located(), new FileIssueAdapter.FoundPlace(place));
    }

    private IssueAction first(@Nullable String place) {
        return actions.of(List.of(reportId)).isEmpty()
                ? actions.add(reportId, firstKey(), Wanted.PRESENT, ActionState.ADMITTED, place, SINCE)
                : byKey(firstKey());
    }

    private static FileIssueAdapter.IssueText text() {
        return new FileIssueAdapter.IssueText("title", "body", null);
    }

    private CheckResult fileCheck(boolean mayHaveWritten) {
        return check(first(null), new FileIssueAdapter.File(reportId, 1, PUBLIC, SINCE, text()), mayHaveWritten);
    }

    private ActionResult file(boolean writeStarted) {
        return adapter.execute(attempt(
                first(null), new FileIssueAdapter.File(reportId, 1, PUBLIC, SINCE, text()), 2, writeStarted, false));
    }

    private FileIssueAdapter.Move move() {
        return new FileIssueAdapter.Move(reportId, PRIVATE, SINCE);
    }

    /** A second attempt after an answer that did not say whether the issue moved. */
    private ActionResult move(IssueAction row) {
        return adapter.execute(attempt(row, move(), 2, true, false));
    }

    private CheckResult moveCheck(IssueAction row, boolean mayHaveWritten) {
        return check(row, move(), mayHaveWritten);
    }

    private ActionResult publish() {
        return publish(PRIVATE_ISSUE, 1, false);
    }

    private ActionResult publish(Issue from, int attempt, boolean writeStarted) {
        return adapter.execute(attempt(
                publication(from), new FileIssueAdapter.Publish(reportId, COMMAND), attempt, writeStarted, false));
    }

    private CheckResult publishCheck() {
        return publishCheck(SINCE, false);
    }

    private CheckResult publishCheck(Instant requestedAt, boolean mayHaveWritten) {
        return check(publication(PRIVATE_ISSUE), new FileIssueAdapter.Publish(reportId, requestedAt), mayHaveWritten);
    }

    private void end(IssueAction row, ActionState state, ActionStopReason reason, @Nullable String place) {
        var ended = actions.end(row.id(), state, reason, place, SINCE);
        adapter.ended(new ActionEnded(
                row.id(),
                null,
                IssueActions.KIND,
                row.key(),
                ended.wanted(),
                state,
                reason,
                ended.place(),
                null,
                true));
    }

    private ActionResult scrub(IssueAction row) {
        return adapter.execute(attempt(row, new FileIssueAdapter.Remove(reportId), 1, false, row.mayExist()));
    }

    /** An attempt after one that may have written. */
    private ActionResult scrubAgain(IssueAction row) {
        return adapter.execute(attempt(row, new FileIssueAdapter.Remove(reportId), 2, true, false));
    }

    private CheckResult removalCheck(IssueAction row) {
        return check(row, new FileIssueAdapter.Remove(reportId), false);
    }

    private void neverCreates() {
        verify(issues, never()).create(any(), anyString(), anyString(), any());
    }

    private void scrubbed(Repository repository, Issue issue) {
        verify(updates)
                .edit(
                        argThat(is(repository)),
                        eq(issue.number()),
                        eq(IssueRemoval.ERASED),
                        eq(IssueRemoval.ERASED + "."));
        verify(updates).close(argThat(is(repository)), eq(issue.number()), eq("not_planned"));
    }

    private void neverScrubs(Issue issue) {
        verify(updates, never()).edit(any(), eq(issue.number()), anyString(), anyString());
    }

    /** By ID: a filing without a node ID leads to the same repository. */
    private static ArgumentMatcher<Repository> is(Repository expected) {
        return actual -> actual != null && actual.id() == expected.id();
    }

    // Services

    private FileIssueAdapter adapter() {
        var clock = Clock.systemUTC();
        var events = mock(ApplicationEventPublisher.class);
        var meters = mock(ProductFeedbackMeters.class);
        var audit = mock(AuditLog.class);
        var filing = new FilingService(
                filings,
                feedback,
                destinations,
                issues,
                routing,
                consents,
                events,
                transactions,
                meters,
                audit,
                queue,
                clock);
        var follow = new FollowService(
                filings,
                feedback,
                destinations,
                issues,
                updates,
                routing,
                events,
                transactions,
                meters,
                queue,
                reports,
                clock);
        var removal = new IssueRemoval(actions, reports, destinations, issues, updates, meters, events, audit, clock);
        return new FileIssueAdapter(issues, updates, filing, follow, removal, reports, destinations, mapper);
    }

    private MyReportsService myReports(IssueTransfers transfers) {
        when(filings.maintenanceBarrierLifted()).thenReturn(true);
        return new MyReportsService(
                filings,
                feedback,
                new SharingChoices(consents, destinations, feedback, mock(WorkspaceLocks.class), mock(Removals.class)),
                destinations,
                routing,
                queue,
                mock(GitHubLogins.class),
                transfers,
                reports,
                transactions,
                mock(ProductFeedbackMeters.class),
                Clock.systemUTC());
    }
}
