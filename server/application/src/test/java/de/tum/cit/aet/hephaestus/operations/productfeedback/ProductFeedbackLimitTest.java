package de.tum.cit.aet.hephaestus.operations.productfeedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog;
import de.tum.cit.aet.hephaestus.connections.provider.ProviderReply;
import de.tum.cit.aet.hephaestus.delivery.action.ActionAttempt;
import de.tum.cit.aet.hephaestus.delivery.action.ActionKind;
import de.tum.cit.aet.hephaestus.delivery.action.ActionResult;
import de.tum.cit.aet.hephaestus.delivery.spi.ProductFeedbackIssueUpdates;
import de.tum.cit.aet.hephaestus.delivery.spi.ProductFeedbackIssues;
import de.tum.cit.aet.hephaestus.delivery.spi.ProductFeedbackIssues.Repository;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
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

    private final JsonMapper mapper = JsonMapper.builder().build();
    private final UUID reportId = UUID.randomUUID();
    private final ProductFeedbackIssues issues = mock(ProductFeedbackIssues.class);
    private final ProductFeedbackIssueUpdates updates = mock(ProductFeedbackIssueUpdates.class);
    private final DestinationSettings destinations = mock(DestinationSettings.class);
    private final ProductFeedbackFilingRepository filings = mock(ProductFeedbackFilingRepository.class);
    private final ProductFeedbackCleanupRepository cleanups = mock(ProductFeedbackCleanupRepository.class);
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
        var payload = new FileIssueAdapter.Payload(
                reportId, 1, PUBLIC, SINCE, new FileIssueAdapter.IssueText("title", "body", "Bug"));
        var adapter = new FileIssueAdapter(issues, mock(FilingService.class), destinations, mapper);

        assertThatThrownBy(() -> adapter.execute(attempt(ActionKind.FILE_ISSUE, payload, false)))
                .isSameAs(limited);

        assertThat(writes).hasValue(0);
    }

    @Test
    void shouldFileAgainAfterALimitOnTheCreate() {
        when(issues.issueTypes(PUBLIC)).thenReturn(List.of("Bug"));
        when(issues.create(PUBLIC, "title", "body", "Bug")).thenThrow(limited);
        var payload = new FileIssueAdapter.Payload(
                reportId, 1, PUBLIC, SINCE, new FileIssueAdapter.IssueText("title", "body", "Bug"));
        var adapter = new FileIssueAdapter(issues, mock(FilingService.class), destinations, mapper);

        assertWritesAfterTheLimit(adapter.execute(attempt(ActionKind.FILE_ISSUE, payload, false)));
    }

    @Test
    void shouldPassOnALimitBeforeItMovesAnIssue() {
        when(issues.findByMarker(any(), anyString(), any())).thenThrow(limited);

        assertThatThrownBy(() -> transfers().execute(attempt(ActionKind.TRANSFER_ISSUE, move(), true)))
                .isSameAs(limited);

        assertThat(writes).hasValue(0);
    }

    @Test
    void shouldMoveAgainAfterALimitOnTheMove() {
        when(updates.transfer(any(), any())).thenThrow(limited);

        assertWritesAfterTheLimit(transfers().execute(attempt(ActionKind.TRANSFER_ISSUE, move(), false)));
    }

    @Test
    void shouldPassOnALimitThatStopsTheRemovalOfAText() {
        var row = new ProductFeedbackCleanup(
                PRIVATE.fullName(), PRIVATE.id(), PRIVATE.installationId(), reportId, 7L, false, SINCE, Instant.now());
        row.setIssueNodeId("I_7");
        when(cleanups.findById(row.getId())).thenReturn(Optional.of(row));
        doThrow(limited).when(updates).edit(any(), anyLong(), anyString(), anyString());
        var service = new CleanupService(
                cleanups,
                mock(CleanupRecords.class),
                destinations,
                issues,
                updates,
                transactions,
                mock(ProductFeedbackMeters.class),
                mock(ApplicationEventPublisher.class),
                mock(AuditLog.class),
                Clock.systemUTC());

        assertThatThrownBy(() -> service.clean(attempt(ActionKind.CLEANUP_ISSUE, "", false), row.getId()))
                .isSameAs(limited);

        assertThat(row.getManualSince()).isNull();
    }

    @Test
    void shouldPassOnALimitBeforeItPublishesAReport() {
        var filing = privateIssueToPublish();
        filing.setPromotionRepository(PUBLIC.fullName());
        filing.setPromotionRepositoryId(PUBLIC.id());
        filing.setPromotionRepositoryNodeId(PUBLIC.nodeId());
        filing.setPromotionInstallationId(PUBLIC.installationId());
        when(issues.findByMarker(any(), anyString(), any())).thenThrow(limited);

        assertThatThrownBy(() -> follow().publish(attempt(ActionKind.PUBLISH_REPORT, "", false), reportId))
                .isSameAs(limited);

        assertThat(writes).hasValue(0);
    }

    @Test
    void shouldAnswerAPublishAgainAfterALimitOnItsComment() {
        privateIssueToPublish();
        when(updates.states(any())).thenThrow(limited);

        assertWritesAfterTheLimit(follow().publish(attempt(ActionKind.PUBLISH_REPORT, "", false), reportId));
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
    private ProductFeedbackFiling privateIssueToPublish() {
        var filing = new ProductFeedbackFiling(reportId, FilingState.FILED, true, SINCE);
        filing.setRepository(PRIVATE.fullName());
        filing.setRepositoryId(PRIVATE.id());
        filing.setRepositoryNodeId(PRIVATE.nodeId());
        filing.setInstallationId(PRIVATE.installationId());
        filing.setIssueNumber(4L);
        filing.setIssueNodeId("I_4");
        filing.setPublishRequestedBy("maintainer");
        filing.setPublishRequestedAt(SINCE);
        when(filings.findById(reportId)).thenReturn(Optional.of(filing));
        when(filings.lock(reportId)).thenReturn(Optional.of(filing));
        return filing;
    }

    private FollowService follow() {
        return new FollowService(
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
    }

    private TransferIssueAdapter.Payload move() {
        return new TransferIssueAdapter.Payload(
                reportId, 5, reportId.toString(), SINCE, PRIVATE, 7, "I_7", "https://github.com/a/b/issues/7", SINCE);
    }

    private TransferIssueAdapter transfers() {
        return new TransferIssueAdapter(
                issues,
                updates,
                filings,
                mock(ProductFeedbackRepository.class),
                mock(ApplicationEventPublisher.class),
                mapper,
                Clock.systemUTC());
    }

    /** @param lookFirst an earlier attempt may have written, so this one reads before it writes */
    private ActionAttempt attempt(ActionKind kind, Object payload, boolean lookFirst) {
        return new ActionAttempt(
                UUID.randomUUID(),
                null,
                kind,
                "key",
                "key",
                mapper.valueToTree(payload),
                1,
                1,
                false,
                lookFirst,
                null,
                proof -> {
                    writes.incrementAndGet();
                    return true;
                },
                null);
    }
}
