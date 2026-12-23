package de.tum.cit.aet.hephaestus.reviews.review.setup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.domain.Account;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountDirectory;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestRejected;
import de.tum.cit.aet.hephaestus.reviews.review.ReviewRequestTransactions;
import de.tum.cit.aet.hephaestus.reviews.spi.SetupReviewRequest;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.SubmittedVersions;
import de.tum.cit.aet.hephaestus.work.spi.TeamItems;
import de.tum.cit.aet.hephaestus.workspaces.review.setup.ReviewSetupRepository;
import de.tum.cit.aet.hephaestus.workspaces.spi.ProjectTeamMembership;
import de.tum.cit.aet.hephaestus.workspaces.spi.TeamAiPermission;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.web.ErrorResponseException;
import org.springframework.web.server.ResponseStatusException;

/**
 * What happens after the check passed: a version that ends, or a setup that is replaced, between the check and the
 * review (rows Q20 and the setup half of Q12). Each answers as the check would have answered, and the cause stays out
 * of the body.
 */
@Tag("unit")
class TeamReviewRequestServiceTest {
    private static final long WORKSPACE = 1;
    private static final long ACCOUNT = 7;
    private static final long TEAM_ITEM = 11;

    private final ReviewSetupRepository setups = mock(ReviewSetupRepository.class);
    private final SubmittedVersions versions = mock(SubmittedVersions.class);
    private final TeamItems teamItems = mock(TeamItems.class);
    private final ProjectTeamMembership memberships = mock(ProjectTeamMembership.class);
    private final TeamAiPermission teamAi = mock(TeamAiPermission.class);
    private final AccountDirectory accounts = mock(AccountDirectory.class);
    private final ReviewRequestTransactions transactions = mock(ReviewRequestTransactions.class);
    private final SetupReviewRequests requests = mock(SetupReviewRequests.class);

    private final UUID team = UUID.randomUUID();
    private final UUID version = UUID.randomUUID();
    private final UUID setup = UUID.randomUUID();
    private TeamReviewRequestService service;

    @BeforeEach
    @SuppressWarnings("unchecked")
    void passTheCheck() {
        service = new TeamReviewRequestService(
                setups, versions, teamItems, memberships, teamAi, accounts, transactions, requests);
        when(transactions.read(any())).thenAnswer(call -> ((Supplier<Object>) call.getArgument(0)).get());
        when(teamAi.permitsTeamWork(WORKSPACE)).thenReturn(true);
        when(accounts.find(ACCOUNT))
                .thenReturn(Optional.of(
                        new AccountDirectory.AccountView(ACCOUNT, Account.Status.ACTIVE, "Alice", null, null, true)));
        when(memberships.isCurrentMember(WORKSPACE, team, ACCOUNT)).thenReturn(true);
        when(versions.itemsOf(WORKSPACE, List.of(version))).thenReturn(Map.of(version, TEAM_ITEM));
        when(teamItems.teamOf(WORKSPACE, TEAM_ITEM)).thenReturn(Optional.of(team));
        when(versions.states(any(Long.class), any()))
                .thenReturn(Map.of(new SubmittedVersions.Ref(TEAM_ITEM, version), SubmittedVersions.State.AVAILABLE));
        var offered = mock(ReviewSetupRepository.Offered.class);
        when(offered.getId()).thenReturn(setup);
        when(setups.findStandingOfTeam(WORKSPACE, team)).thenReturn(List.of(offered));
        when(requests.practicesOf(WORKSPACE, setup))
                .thenReturn(new SetupReviewRequests.SetupPractices(
                        List.of(new SetupReviewRequests.SetupPractice(1, 10)), List.of(), List.of()));
    }

    @Test
    void shouldAnswerAVersionThatEndedAfterTheCheckAsTheCheckWouldHave() {
        when(requests.request(any(SetupReviewRequest.class)))
                .thenThrow(new ItemCaptureException(ItemCaptureCode.ITEM_REMOVED, "gone"));

        var refusal = catchThrowable(() -> service.request(WORKSPACE, team, ACCOUNT, version, null));

        assertThat(refusal).isInstanceOfSatisfying(ReviewRequestRejected.class, rejected -> {
            assertThat(rejected.reason()).isEqualTo(ReviewRequestRejected.Reason.ITEM_INELIGIBLE);
            assertThat(rejected.getStatusCode().value()).isEqualTo(422);
            assertThat(rejected.getCause()).isInstanceOf(ItemCaptureException.class);
        });
    }

    @Test
    void shouldAnswerASetupThatWasReplacedAfterTheCheckWithTheSameNotFoundAsNoSetup() {
        when(requests.request(any(SetupReviewRequest.class)))
                .thenThrow(new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.SETUP_UNAVAILABLE, "This review setup does not exist."));

        var late = catchThrowable(() -> service.request(WORKSPACE, team, ACCOUNT, version, null));
        when(setups.findStandingOfTeam(WORKSPACE, team)).thenReturn(List.of());
        var early = catchThrowable(() -> service.request(WORKSPACE, team, ACCOUNT, version, null));

        assertThat(late).isInstanceOf(ResponseStatusException.class);
        assertThat(early).isInstanceOf(ResponseStatusException.class);
        var lateBody = ((ErrorResponseException) late).getBody();
        var earlyBody = ((ErrorResponseException) early).getBody();
        assertThat(lateBody.getStatus()).isEqualTo(earlyBody.getStatus());
        assertThat(lateBody.getTitle()).isEqualTo(earlyBody.getTitle());
        assertThat(lateBody.getDetail()).isEqualTo(earlyBody.getDetail()).startsWith("Your team has no review setup");
    }

    @Test
    void shouldAnswerASetupThatTheCallerNamedAndThatWasReplacedAfterTheCheckWithThePlainNotFound() {
        when(requests.request(any(SetupReviewRequest.class)))
                .thenThrow(new ReviewRequestRejected(
                        ReviewRequestRejected.Reason.SETUP_UNAVAILABLE, "This review setup does not exist."));

        var late = catchThrowable(() -> service.request(WORKSPACE, team, ACCOUNT, version, setup));
        when(setups.findStandingOfTeam(WORKSPACE, team)).thenReturn(List.of());
        var early = catchThrowable(() -> service.request(WORKSPACE, team, ACCOUNT, version, setup));

        var lateBody = ((ErrorResponseException) late).getBody();
        var earlyBody = ((ErrorResponseException) early).getBody();
        assertThat(lateBody.getStatus()).isEqualTo(earlyBody.getStatus()).isEqualTo(404);
        assertThat(lateBody.getTitle()).isEqualTo(earlyBody.getTitle());
        assertThat(lateBody.getDetail())
                .isEqualTo(earlyBody.getDetail())
                .isEqualTo("There is no version of a team project that you can ask a review for here.");
    }
}
