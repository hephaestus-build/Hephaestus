package de.tum.cit.aet.hephaestus.mentor.runtime;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalModelAdmission;
import de.tum.cit.aet.hephaestus.agentruns.run.personal.PersonalReadiness;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorEvidenceBasis;
import de.tum.cit.aet.hephaestus.mentor.spi.ModelCatalog;
import de.tum.cit.aet.hephaestus.mentor.spi.OnWorkFeedback;
import de.tum.cit.aet.hephaestus.mentor.spi.PracticePageCompositions;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewRouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.ReviewScope;
import de.tum.cit.aet.hephaestus.mentor.spi.RouteAdmission;
import de.tum.cit.aet.hephaestus.reviews.spi.TeamAiReviewCheck;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.ObjectProvider;

/**
 * Which of a person's requests get a model while the person has made no AI choice (ADR 0160, amendment of 2026-12-23):
 * the private result of a review of team work, and no other. {@code PersonalAdmissionPolicyTest} proves the refusal that
 * the personal admission gives here, and {@code MemberAiRoutingAdapterTest} the route of the review.
 */
@Tag("unit")
class MentorRequestKindsWithoutAChoiceTest {
    private static final long WORKSPACE = 3L;
    private static final long ACCOUNT = 7L;
    private static final UUID REQUEST = UUID.fromString("5b7e8a52-3a0f-4b1e-a7bb-6f2c1d9e0c33");

    private final MentorRequest request = mock(MentorRequest.class);

    /** A new kind does not compile here until somebody decides whether it needs the person's choice. */
    @ParameterizedTest
    @EnumSource(MentorRequest.Kind.class)
    void shouldGiveOnlyTheResultOfAReviewAModel(MentorRequest.Kind kind) {
        when(request.getId()).thenReturn(REQUEST);
        when(request.getAccountId()).thenReturn(ACCOUNT);
        when(request.owner()).thenReturn(new ReviewScope.Personal(ACCOUNT));
        var admitted = new RouteAdmission.Admitted(FrozenRoute.workspace(WORKSPACE, ModelCatalog.WORKSPACE, 11L, 12L));
        var reviewRoutes = mock(ReviewRouteAdmission.class);
        when(reviewRoutes.admitReview(any(), any())).thenReturn(admitted);

        MentorRequestKindRules rules = switch (kind) {
            case MESSAGE -> message();
            case REVIEW -> review(reviewRoutes);
        };
        RouteAdmission expected = switch (kind) {
            case MESSAGE -> new RouteAdmission.Refused("CHOOSE_AI");
            case REVIEW -> admitted;
        };

        assertThat(rules.kind()).isEqualTo(kind);
        assertThat(rules.admit(request, mock(MentorAttempt.class))).isEqualTo(expected);
    }

    private static MessageKindRules message() {
        var personal = mock(PersonalModelAdmission.class);
        when(personal.admit(ACCOUNT)).thenReturn(new PersonalAdmission.Refused(PersonalReadiness.CHOOSE_AI));
        return new MessageKindRules(
                mock(MentorAuthorization.class),
                provided(mock(MentorEvidenceBasis.class)),
                provided(personal),
                mock(PersonalTurnCommitments.class),
                mock(MentorEffects.class));
    }

    private static ReviewKindRules review(ReviewRouteAdmission routes) {
        var sealed = mock(MentorReviewRepository.Sealed.class);
        when(sealed.getWorkspaceId()).thenReturn(WORKSPACE);
        when(sealed.getReviewId()).thenReturn(UUID.randomUUID());
        when(sealed.getJobId()).thenReturn(UUID.randomUUID());
        when(sealed.getAdmissionDigest()).thenReturn("admission");
        var rows = mock(MentorReviewRepository.class);
        when(rows.sealedOf(ACCOUNT, REQUEST)).thenReturn(Optional.of(sealed));
        return new ReviewKindRules(
                rows,
                mock(MentorWorkPlaceRepository.class),
                mock(ReviewAuthority.class),
                routes,
                mock(OnWorkFeedback.class),
                mock(TeamAiReviewCheck.class),
                mock(TeamSealCommit.class),
                mock(PracticePageCompositions.class));
    }

    private static <T> ObjectProvider<T> provided(T bean) {
        return new ObjectProvider<>() {
            @Override
            public T getObject() {
                return bean;
            }

            @Override
            public Stream<T> stream() {
                return Stream.of(bean);
            }
        };
    }
}
