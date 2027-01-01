package de.tum.cit.aet.hephaestus.operations.productfeedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.context.commands.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionResult;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionState;
import de.tum.cit.aet.hephaestus.context.commands.action.IssueActions;
import de.tum.cit.aet.hephaestus.context.commands.action.Wanted;
import de.tum.cit.aet.hephaestus.context.commands.spi.ProductFeedbackIssueUpdates;
import de.tum.cit.aet.hephaestus.context.commands.spi.ProductFeedbackIssues;
import de.tum.cit.aet.hephaestus.context.commands.spi.ProductFeedbackIssues.Repository;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * A limit of GitHub spends no attempt, and the action waits until the limit ends. Before a write, the limit goes to the
 * action executor. After the write's mark, the limited create or move itself says that GitHub did nothing, so the next
 * attempt writes and does not only look.
 */
class ProductFeedbackLimitTest extends BaseUnitTest {
    private static final Repository PUBLIC = new Repository(1, "R_pub", "org/public", 9, false);
    private static final Repository PRIVATE = new Repository(2, "R_priv", "org/private", 9, true);
    private static final Instant SINCE = Instant.parse("2026-12-01T10:00:00Z");

    private static final IssuePlace PRIVATE_ISSUE =
            IssuePlace.in(PRIVATE, SINCE).at(new ProductFeedbackIssues.Issue(4, "I_4", ""));
    private static final IssuePlace PUBLIC_ISSUE =
            IssuePlace.in(PUBLIC, SINCE).at(new ProductFeedbackIssues.Issue(7, "I_7", ""));

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final UUID reportId = UUID.randomUUID();
    private final ProductFeedbackIssues issues = mock(ProductFeedbackIssues.class);
    private final ProductFeedbackIssueUpdates updates = mock(ProductFeedbackIssueUpdates.class);
    private final DestinationSettings destinations = mock(DestinationSettings.class);
    private final ProductFeedbackFilingRepository filings = mock(ProductFeedbackFilingRepository.class);
    private final InMemoryIssueActions actions = new InMemoryIssueActions();
    private final ReportIssues reports = new ReportIssues(actions, actions, destinations, mapper);
    private final TransactionTemplate transactions = new TransactionTemplate(mock(PlatformTransactionManager.class));
    private final AtomicInteger writes = new AtomicInteger();
    private final ProductFeedbackIssues.Limited limited = new ProductFeedbackIssues.Limited(
            "limited", new ProviderReply.ThrottleException(Instant.now().plusSeconds(3600)));

    @BeforeEach
    void configureDestinations() {
        when(destinations.current()).thenReturn(new ProductFeedbackDestination());
    }

    @Test
    void shouldPassOnALimitBeforeItFilesAReport() {
        when(issues.issueTypes(PUBLIC)).thenThrow(limited);
        var file = new FileIssueAdapter.File(
                reportId, 1, PUBLIC, SINCE, new FileIssueAdapter.IssueText("title", "body", "Bug"));

        assertThatThrownBy(() -> adapter().execute(attempt(file, null, false))).isSameAs(limited);

        assertThat(writes).hasValue(0);
    }

    @Test
    void shouldFileAgainAfterALimitOnTheCreate() {
        when(issues.issueTypes(PUBLIC)).thenReturn(List.of("Bug"));
        when(issues.create(PUBLIC, "title", "body", "Bug")).thenThrow(limited);
        var file = new FileIssueAdapter.File(
                reportId, 1, PUBLIC, SINCE, new FileIssueAdapter.IssueText("title", "body", "Bug"));

        assertWritesAfterTheLimit(adapter().execute(attempt(file, null, false)));
    }

    @Test
    void shouldPassOnALimitBeforeItMovesAnIssue() {
        when(issues.findByMarker(any(), anyString(), any())).thenThrow(limited);

        assertThatThrownBy(() -> adapter().execute(attempt(move(), PUBLIC_ISSUE, true)))
                .isSameAs(limited);

        assertThat(writes).hasValue(0);
    }

    @Test
    void shouldMoveAgainAfterALimitOnTheMove() {
        when(updates.transfer(any(), any())).thenThrow(limited);

        assertWritesAfterTheLimit(adapter().execute(attempt(move(), PUBLIC_ISSUE, false)));
    }

    @Test
    void shouldPassOnALimitThatStopsTheRemovalOfAText() {
        doThrow(limited).when(updates).edit(any(), anyLong(), anyString(), anyString());

        assertThatThrownBy(
                        () -> adapter().execute(attempt(new FileIssueAdapter.Remove(reportId), PRIVATE_ISSUE, false)))
                .isSameAs(limited);

        assertThat(writes).hasValue(1);
    }

    @Test
    void shouldPassOnALimitBeforeItPublishesAReport() {
        privateIssueToPublish();
        when(issues.findByMarker(any(), anyString(), any())).thenThrow(limited);

        assertThatThrownBy(() -> adapter().execute(attempt(publish(), IssuePlace.in(PUBLIC, SINCE), false)))
                .isSameAs(limited);

        assertThat(writes).hasValue(0);
    }

    @Test
    void shouldAnswerAPublishAgainAfterALimitOnItsComment() {
        privateIssueToPublish();
        when(updates.states(any())).thenThrow(limited);

        assertWritesAfterTheLimit(adapter().execute(attempt(publish(), null, false)));
    }

    private void assertWritesAfterTheLimit(ActionResult result) {
        assertThat(writes).hasValue(1);
        assertThat(result)
                .isInstanceOfSatisfying(
                        ActionResult.NotWritten.class,
                        waiting ->
                                assertThat(waiting.after()).isBetween(Duration.ofMinutes(59), Duration.ofMinutes(61)));
    }

    /** A private issue with a {@code /publish} that is refused, since the report has no current consent. */
    private void privateIssueToPublish() {
        var filing = new ProductFeedbackFiling(reportId, FilingState.HANDED_OVER, true, SINCE);
        filing.setRepository(PRIVATE.fullName());
        filing.setRepositoryId(PRIVATE.id());
        filing.setRepositoryNodeId(PRIVATE.nodeId());
        filing.setInstallationId(PRIVATE.installationId());
        filing.setPublishRequestedBy("maintainer");
        filing.setPublishRequestedAt(SINCE);
        when(filings.findById(reportId)).thenReturn(Optional.of(filing));
        when(filings.lock(reportId)).thenReturn(Optional.of(filing));
        actions.add(
                reportId,
                IssueActionKeys.key(reportId),
                Wanted.PRESENT,
                ActionState.DONE,
                reports.stored(PRIVATE_ISSUE),
                SINCE);
    }

    private FileIssueAdapter.Publish publish() {
        return new FileIssueAdapter.Publish(reportId, SINCE);
    }

    private FileIssueAdapter.Move move() {
        return new FileIssueAdapter.Move(reportId, PRIVATE, SINCE);
    }

    private FileIssueAdapter adapter() {
        var follow = new FollowService(
                filings,
                mock(ProductFeedbackRepository.class),
                destinations,
                issues,
                updates,
                mock(RoutingService.class),
                mock(ApplicationEventPublisher.class),
                transactions,
                mock(ProductFeedbackMeters.class),
                mock(FileIssueQueue.class),
                reports,
                Clock.systemUTC());
        var removal = new IssueRemoval(
                actions,
                reports,
                destinations,
                issues,
                updates,
                mock(ProductFeedbackMeters.class),
                mock(ApplicationEventPublisher.class),
                mock(AuditLog.class),
                Clock.systemUTC());
        return new FileIssueAdapter(
                issues, updates, mock(FilingService.class), follow, removal, reports, destinations, mapper);
    }

    /** @param lookFirst an earlier attempt may have written, so this one reads before it writes */
    private ActionAttempt attempt(FileIssueAdapter.Wish wish, @Nullable IssuePlace place, boolean lookFirst) {
        var marker =
                wish instanceof FileIssueAdapter.Publish ? IssueRenderer.promotionMarker(reportId, "I_4") : reportId;
        var action = actions.add(
                reportId,
                IssueActionKeys.key(marker),
                wish instanceof FileIssueAdapter.Remove ? Wanted.GONE : Wanted.PRESENT,
                ActionState.EXECUTING,
                place == null ? null : reports.stored(place),
                SINCE);
        return new ActionAttempt(
                action.id(),
                null,
                IssueActions.KIND,
                action.key(),
                action.key(),
                FileIssueAdapter.payload(mapper, wish),
                1,
                1,
                false,
                lookFirst,
                action.place(),
                proof -> {
                    if (!proof.getAsBoolean()) return false;
                    writes.incrementAndGet();
                    return true;
                },
                null);
    }
}
