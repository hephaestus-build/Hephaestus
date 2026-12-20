package de.tum.cit.aet.hephaestus.operations.productfeedback;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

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
    private final ProductFeedbackDestination destination = new ProductFeedbackDestination();

    @BeforeEach
    void configureDestinations() {
        destination.setPrivateRepository(PRIVATE.fullName());
        when(destinations.current()).thenReturn(destination);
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

    private ActionCheck action(ActionKind kind, String key, Object payload) {
        return new ActionCheck(
                UUID.randomUUID(), null, kind, key, key, mapper.valueToTree(payload), null, null, Instant.now());
    }
}
