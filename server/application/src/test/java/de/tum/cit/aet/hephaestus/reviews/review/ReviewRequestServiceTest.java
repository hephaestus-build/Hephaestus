package de.tum.cit.aet.hephaestus.reviews.review;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIdentityQuery;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.WorkspaceAdminAssurance;
import de.tum.cit.aet.hephaestus.accounts.auth.webauthn.PasskeyRequiredException;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.agentruns.spi.ConversationContextShare;
import de.tum.cit.aet.hephaestus.connections.integrations.WorkspaceConnectionRef;
import de.tum.cit.aet.hephaestus.platform.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewQuestion;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequest;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewRequestStatus;
import de.tum.cit.aet.hephaestus.reviews.spi.ReviewService;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.ItemFixtures;
import de.tum.cit.aet.hephaestus.testconfig.WorkspacePortFixtures;
import de.tum.cit.aet.hephaestus.work.api.ItemIndexService;
import de.tum.cit.aet.hephaestus.work.registry.ItemDescriptorRegistry;
import de.tum.cit.aet.hephaestus.work.spi.ActingItems;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureCode;
import de.tum.cit.aet.hephaestus.work.spi.ItemCaptureException;
import de.tum.cit.aet.hephaestus.work.spi.ItemDescriptor;
import de.tum.cit.aet.hephaestus.work.spi.ItemKind;
import de.tum.cit.aet.hephaestus.work.spi.ItemRef;
import de.tum.cit.aet.hephaestus.work.spi.ItemSnapshot;
import de.tum.cit.aet.hephaestus.work.spi.ReviewRequestReason;
import de.tum.cit.aet.hephaestus.workspaces.Membership;
import de.tum.cit.aet.hephaestus.workspaces.MembershipRepository;
import de.tum.cit.aet.hephaestus.workspaces.authorization.WorkspaceAccessService;
import de.tum.cit.aet.hephaestus.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.workspaces.spi.RoleHolder;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

class ReviewRequestServiceTest extends BaseUnitTest {
    final AccountIdentityQuery identities = mock(AccountIdentityQuery.class);
    final WorkspaceAccessService access = mock(WorkspaceAccessService.class);
    final ProductItemQuery items = mock(ProductItemQuery.class);
    final ReviewService reviews = mock(ReviewService.class);
    final MembershipRepository memberships = mock(MembershipRepository.class);
    final WorkspaceAdminAssurance assurance = mock(WorkspaceAdminAssurance.class);
    final ItemDescriptorRegistry descriptors = mock(ItemDescriptorRegistry.class);
    final ReviewRequestAdmission admission = mock(ReviewRequestAdmission.class);
    final ActingItems acting = mock(ActingItems.class);
    final ReviewRequestService service = new ReviewRequestService(
            items,
            identities,
            access,
            reviews,
            WorkspacePortFixtures.memberships(memberships),
            assurance,
            descriptors,
            admission,
            new ReviewRequestTransactions(
                    mock(ConversationContextShare.class),
                    mock(ItemIndexService.class),
                    mock(OwnerScope.class),
                    mock(ReviewOccasionRepository.class)),
            acting);

    @Test
    void repeatChecksCurrentAuthorshipWithoutAdminFallbackAndPinsOnePractice() {
        var key = UUID.randomUUID();
        requesting(snapshot(1, AboutRole.AUTHOR, true));
        lenient().when(access.isAdmin()).thenReturn(true);
        when(identities.resolveActiveAccountId(1L, "native-user", null))
                .thenReturn(Optional.of(8L))
                .thenReturn(Optional.of(7L));
        assertThatThrownBy(() -> service.again(1, 3, 7, 42, key)).isInstanceOf(AccessForbiddenException.class);
        assertThat(service.again(1, 3, 7, 42, key).status()).isEqualTo(ReviewRequestStatus.SUBMITTED);
        ArgumentCaptor<ReviewRequest> request = ArgumentCaptor.captor();
        verify(reviews).request(request.capture());
        assertThat(request.getValue().practiceIds()).containsExactly(42L);
        assertThat(request.getValue().requestKey()).isEqualTo(key);
        verifyNoInteractions(assurance);
    }

    @Test
    void shouldAskTheReviewTheQuestionOfThePersonWhoRequestsIt() {
        requesting(snapshot(1, AboutRole.AUTHOR, true));
        when(identities.resolveActiveAccountId(1L, "native-user", null)).thenReturn(Optional.of(7L));

        service.request(1, 3, 7, " Is the retry safe? ");
        service.request(1, 3, 7, "  ");

        ArgumentCaptor<ReviewRequest> request = ArgumentCaptor.captor();
        verify(reviews, times(2)).request(request.capture());
        assertThat(request.getAllValues())
                .extracting(ReviewRequest::question)
                .containsExactly(new ReviewQuestion("Is the retry safe?", List.of()), null);
    }

    @Test
    void authorAndAssigneeCanRequestTheirOwnItem() {
        when(identities.resolveActiveAccountId(1L, "native-user", null)).thenReturn(Optional.of(7L));
        for (var role : List.of(AboutRole.AUTHOR, AboutRole.ASSIGNEE))
            assertThat(service.mayRequest(1, snapshot(1, role, true), 7)).isTrue();
    }

    @Test
    void reviewerAndMergerCannotRequestAsAnAuthor() {
        for (var role : List.of(AboutRole.REVIEWER, AboutRole.MERGER))
            assertThat(service.mayRequest(1, snapshot(1, role, true), 7)).isFalse();
        verifyNoInteractions(identities);
    }

    @Test
    void unresolvedIdentityDoesNotBecomeADeveloperClaim() {
        when(identities.resolveActiveAccountId(1L, "native-user", null)).thenReturn(Optional.empty());
        assertThat(service.mayRequest(1, snapshot(1, AboutRole.AUTHOR, true), 7))
                .isFalse();
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void botsAndUnknownIdentitiesCannotRequestAsPeople(boolean bot) {
        var item = snapshot(1, AboutRole.AUTHOR, false);
        var holder = item.roles().getFirst();
        var snapshot = new ItemSnapshot(
                item.item(),
                item.version(),
                item.integration(),
                item.state(),
                List.of(new RoleHolder(holder.role(), holder.identity(), false, bot)),
                item.label());
        assertThat(service.mayRequest(1, snapshot, 7)).isFalse();
        verifyNoInteractions(identities);
    }

    @Test
    void workspaceAdminCanRequestEvenWithoutAPersonRole() {
        when(access.isAdmin()).thenReturn(true);
        assertThat(service.mayRequest(1, snapshot(1, AboutRole.REVIEWER, true), 7))
                .isTrue();
    }

    @Test
    void foreignWorkspaceIsRejectedEvenForAnAdmin() {
        assertThat(service.mayRequest(1, snapshot(2, AboutRole.AUTHOR, true), 7))
                .isFalse();
        verifyNoInteractions(access, identities);
    }

    @Test
    void shouldAnswerWithTheReasonWhenTheRequestPolicyRefuses() {
        when(identities.resolveActiveAccountId(1L, "native-user", null)).thenReturn(Optional.of(7L));
        requesting(snapshot(1, AboutRole.AUTHOR, true));
        when(reviews.request(any())).thenThrow(new ReviewRequestRefused(ReviewRequestReason.CONCURRENT_DUPLICATE));

        var outcome = service.request(1, 3, 7, null);

        assertThat(outcome.status()).isEqualTo(ReviewRequestStatus.REFUSED);
        assertThat(outcome.reason()).isEqualTo(ReviewRequestReason.CONCURRENT_DUPLICATE);
        assertThat(outcome.reviewId()).isNull();
    }

    /** The limits, the budget and the practices of the workspace are in the request, so none of them can answer first. */
    @Test
    void shouldAnswerWithTheRequestersOwnChoiceBeforeTheRequestIsMade() {
        when(identities.resolveActiveAccountId(1L, "native-user", null)).thenReturn(Optional.of(7L));
        var own = snapshot(1, AboutRole.AUTHOR, true);
        requesting(own);
        when(items.refusingWriters(own)).thenReturn(Set.of(7L));

        assertThatThrownBy(() -> service.request(1, 3, 7, null))
                .isInstanceOfSatisfying(
                        ReviewRequestRejected.class,
                        rejected -> assertThat(rejected.reason())
                                .isEqualTo(ReviewRequestRejected.Reason.MEMBER_AI_DECLINED));
        verify(reviews, never()).request(any());
    }

    /** Another person's choice is private. The request records it like any other withheld review. */
    @Test
    void shouldMakeTheRequestWhenAnotherWriterRefuses() {
        when(identities.resolveActiveAccountId(1L, "native-user", null)).thenReturn(Optional.of(7L));
        var item = snapshot(1, AboutRole.AUTHOR, true);
        requesting(item);
        when(items.refusingWriters(item)).thenReturn(Set.of(8L));

        assertThat(service.request(1, 3, 7, null).status()).isEqualTo(ReviewRequestStatus.SUBMITTED);
    }

    /** The pin of a document or a thread reads the choices of its writers, so the workspace answers before it. */
    @Test
    void shouldAnswerForTheWorkspaceBeforeThePin() {
        requesting(snapshot(1, AboutRole.AUTHOR, true));
        when(admission.refusalOfTheWorkspace(1))
                .thenReturn(Optional.of(ReviewRequestReason.GATE_WITHHELD))
                .thenThrow(ReviewRequestRejected.modelUnavailable());

        assertThat(service.request(1, 3, 7, null).reason()).isEqualTo(ReviewRequestReason.GATE_WITHHELD);
        assertThatThrownBy(() -> service.request(1, 3, 7, null))
                .isInstanceOfSatisfying(
                        ReviewRequestRejected.class,
                        rejected -> assertThat(rejected.reason())
                                .isEqualTo(ReviewRequestRejected.Reason.MODEL_UNAVAILABLE));
        verify(items, never()).pin(any(), any());
        verify(reviews, never()).request(any());
    }

    /** Any other answer than the one for a stranger tells that the writer did not choose No AI, or that they did. */
    @ParameterizedTest
    @EnumSource(ItemCaptureCode.class)
    void shouldTellOnlyAnAdminWhyAPinThatReadsChoicesFailed(ItemCaptureCode code) {
        var item = snapshot(1, AboutRole.AUTHOR, true);
        requesting(item);
        when(items.pinReadsAiChoices(item.item())).thenReturn(true);
        when(items.pin(item.item(), null)).thenThrow(new ItemCaptureException(code, "Not available"));

        assertThatThrownBy(() -> service.request(1, 3, 7, null)).isInstanceOf(AccessForbiddenException.class);
        when(access.isAdmin()).thenReturn(true);
        assertThatThrownBy(() -> service.request(1, 3, 7, null)).isInstanceOf(ItemCaptureException.class);
    }

    @Test
    void shouldTellEverybodyWhyAPinThatReadsNoChoiceFailed() {
        var item = snapshot(1, AboutRole.AUTHOR, true);
        requesting(item);
        when(items.pin(item.item(), null))
                .thenThrow(new ItemCaptureException(ItemCaptureCode.SOURCE_NOT_READY, "Not available"));

        assertThatThrownBy(() -> service.request(1, 3, 7, null)).isInstanceOf(ItemCaptureException.class);
    }

    @Test
    void shouldRefuseAdminFallbackWhenAdminPasskeyProofIsMissing() {
        requesting(snapshot(1, AboutRole.REVIEWER, true));
        when(access.isAdmin()).thenReturn(true);
        doThrow(new PasskeyRequiredException()).when(assurance).require(true);

        assertThatThrownBy(() -> service.request(1, 3, 7, null)).isInstanceOf(PasskeyRequiredException.class);
        verify(reviews, never()).request(any());
    }

    @Test
    void shouldSubmitAdminFallbackWhenAdminPasskeyProofIsPresent() {
        requesting(snapshot(1, AboutRole.REVIEWER, true));
        when(access.isAdmin()).thenReturn(true);

        assertThat(service.request(1, 3, 7, null).status()).isEqualTo(ReviewRequestStatus.SUBMITTED);
        verify(assurance).require(true);
        verify(reviews).request(any());
    }

    @Test
    void shouldNotAskForAdminProofWhenTheAuthorRequestsTheirOwnWork() {
        requesting(snapshot(1, AboutRole.AUTHOR, true));
        when(identities.resolveActiveAccountId(1L, "native-user", null)).thenReturn(Optional.of(7L));
        when(access.isAdmin()).thenReturn(true);

        assertThat(service.request(1, 3, 7, null).status()).isEqualTo(ReviewRequestStatus.SUBMITTED);
        verifyNoInteractions(assurance);
    }

    @Test
    void shouldRefuseANonAdminWhenTheWorkBelongsToSomeoneElse() {
        requesting(snapshot(1, AboutRole.REVIEWER, true));

        assertThatThrownBy(() -> service.request(1, 3, 7, null)).isInstanceOf(AccessForbiddenException.class);
        verifyNoInteractions(assurance);
        verify(reviews, never()).request(any());
    }

    @Test
    void shouldKeepMembershipAuthorityWhenAProviderCommentRequestsTheReview() {
        requesting(snapshot(1, AboutRole.REVIEWER, true));
        when(identities.resolveActiveAccountId(1L, "native-user", null)).thenReturn(Optional.of(7L));
        when(memberships.findStandingRole(1L, 7L)).thenReturn(Optional.of(Membership.WorkspaceRole.ADMIN));

        var command = new ReviewRequest.CommentAnswer(IntegrationKind.GITHUB, 87L, null);
        var outcome =
                service.requestByComment(1, 3, new PersonIdentity(1, "native-user", null), UUID.randomUUID(), command);

        assertThat(outcome.status()).isEqualTo(ReviewRequestStatus.SUBMITTED);
        ArgumentCaptor<ReviewRequest> request = ArgumentCaptor.captor();
        verify(reviews).request(request.capture());
        assertThat(request.getValue().commentAnswer()).isEqualTo(command);
        verifyNoInteractions(assurance, access);
    }

    @Test
    void shouldDescribeAdminCapabilityWithoutAskingForProofWhenPreviewing() {
        when(access.isAdmin()).thenReturn(true);

        assertThat(service.mayRequest(1, snapshot(1, AboutRole.REVIEWER, true), 7))
                .isTrue();
        verifyNoInteractions(assurance);
    }

    @Test
    void shouldFindNoRefusalAndRecordNothingWhenTheReaderCanRequestTheirOwnWork() {
        when(identities.resolveActiveAccountId(1L, "native-user", null)).thenReturn(Optional.of(7L));
        var own = snapshot(1, AboutRole.AUTHOR, true);
        requesting(own);

        assertThat(service.refusal(own.item(), 7)).isEmpty();

        verify(admission).requireAdmissible(any(), eq(own));
        verifyNoInteractions(reviews);
    }

    @Test
    void shouldCheckTheImportThatActsWhenAnotherConnectionHoldsTheItem() {
        when(identities.resolveActiveAccountId(1L, "native-user", null)).thenReturn(Optional.of(7L));
        var acts = snapshot(1, AboutRole.AUTHOR, true);
        requesting(acts);
        when(acting.of(1, 4)).thenReturn(Optional.of(3L));
        var asked = new ItemRef(1, 4, acts.item().kind(), 4L, null);

        assertThat(service.refusal(asked, 7)).isEmpty();

        verify(admission).requireAdmissible(any(), eq(acts));
    }

    @Test
    void shouldGiveTheSentenceOfEachRefusalToTheReader() {
        when(identities.resolveActiveAccountId(1L, "native-user", null)).thenReturn(Optional.of(7L));
        var own = snapshot(1, AboutRole.AUTHOR, true);
        requesting(own);
        doThrow(new ReviewRequestRefused(ReviewRequestReason.REQUEST_COOLDOWN_ACTIVE))
                .doThrow(new ReviewRequestRefused(ReviewRequestReason.REQUESTER_QUOTA_EXHAUSTED))
                .doThrow(new ReviewRequestRefused(ReviewRequestReason.MEMBER_AI_DECLINED))
                .doThrow(ReviewRequestRejected.budgetUnavailable())
                .when(admission)
                .requireAdmissible(any(), any());

        assertThat(service.refusal(own.item(), 7))
                .contains("A review was requested recently, so another request waits.");
        assertThat(service.refusal(own.item(), 7)).contains(ReviewRequestAdmission.OWN_QUOTA_EXHAUSTED);
        assertThat(service.refusal(own.item(), 7))
                .contains(ReviewRefusal.OWN_AI_CHOICE.label().text());
        assertThat(service.refusal(own.item(), 7))
                .hasValueSatisfying(sentence -> assertThat(sentence).contains("monthly AI budget"));
    }

    @Test
    void shouldTellOnlyTheReadersOwnAiChoice() {
        when(identities.resolveActiveAccountId(1L, "native-user", null)).thenReturn(Optional.of(7L));
        var work = snapshot(1, AboutRole.AUTHOR, true);
        requesting(work);
        when(items.refusingWriters(work)).thenReturn(Set.of(7L)).thenReturn(Set.of(8L));

        assertThat(service.refusal(work.item(), 7))
                .contains(ReviewRefusal.OWN_AI_CHOICE.label().text());
        assertThat(service.refusal(work.item(), 7)).isEmpty();
    }

    /** A pin can fail for the AI choice of a writer, so even an admin reads the sentence that a stranger reads. */
    @Test
    void shouldGiveAnAdminTheSentenceOfAStrangerWhenThePinFails() {
        var item = snapshot(1, AboutRole.AUTHOR, true);
        requesting(item);
        lenient().when(items.pinReadsAiChoices(item.item())).thenReturn(true);
        var stranger = service.refusal(item.item(), 7);
        when(items.pin(item.item(), null))
                .thenThrow(new ItemCaptureException(ItemCaptureCode.CONSENT_WITHHELD, "Not available"));
        when(access.isAdmin()).thenReturn(true);

        assertThat(service.refusal(item.item(), 7)).isPresent().isEqualTo(stranger);
    }

    @Test
    void shouldAskAnAdminForNoPasskeyBeforeTheyRequest() {
        var work = snapshot(1, AboutRole.REVIEWER, true);
        requesting(work);
        when(access.isAdmin()).thenReturn(true);

        assertThat(service.refusal(work.item(), 7)).isEmpty();
        verifyNoInteractions(assurance);
    }

    void requesting(ItemSnapshot snapshot) {
        lenient().when(items.require(1, 3)).thenReturn(snapshot.item());
        var descriptor = mock(ItemDescriptor.class);
        when(descriptor.roles()).thenReturn(Set.of(AboutRole.AUTHOR));
        when(descriptors.descriptorFor(snapshot.item().kind())).thenReturn(Optional.of(descriptor));
        lenient().when(items.pin(snapshot.item(), null)).thenReturn(snapshot);
    }

    ItemSnapshot snapshot(long ws, AboutRole role, boolean human) {
        var person = new PersonIdentity(1, "native-user", null);
        return ItemFixtures.snapshot(new ItemRef(ws, 3, new ItemKind("scm.pull_request"), 3L, null), Map.of())
                .integration(new WorkspaceConnectionRef(IntegrationKind.GITHUB, 1, "Test", 1L))
                .roles(List.of(new RoleHolder(role, person, human, false)))
                .label(ItemFixtures.label()
                        .itemId(3)
                        .title("Item")
                        .noun("Pull request")
                        .number(1)
                        .container("Repository")
                        .integration(IntegrationKind.GITHUB)
                        .build())
                .build();
    }
}
