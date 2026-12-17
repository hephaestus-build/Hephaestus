package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.context.ContextPacket;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisRef;
import de.tum.cit.aet.hephaestus.mentor.spi.FrozenRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorEvidenceBasis;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalModelAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalReadiness;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalResultAuthority;
import de.tum.cit.aet.hephaestus.mentor.spi.PersonalRoute;
import de.tum.cit.aet.hephaestus.mentor.spi.RouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.stereotype.Component;

/**
 * A person's question (R2 § 3): its asker must still hold the authority that intake stamped, and an answer commits only
 * from a basis that is still current for the attempt that read it. A Stop, a delete or an edit settles or moves the
 * request first, so the commit's compare-and-set fences the holder instead.
 */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
class MessageKindRules implements MentorRequestKindRules {
    private final MentorAuthorization authorization;
    private final ObjectProvider<MentorEvidenceBasis> bases;
    private final ObjectProvider<PersonalModelAdmission> admissions;
    private final PersonalTurnCommitments commitments;
    private final MentorEffects effects;

    @Override
    public MentorRequest.Kind kind() {
        return MentorRequest.Kind.MESSAGE;
    }

    /** A question in a project team's thread is the team's: its answer rests on the team's authority and review. */
    @Override
    public boolean serves(OwnerKind owner) {
        return owner == OwnerKind.PERSONAL;
    }

    /** A question's source is locked by the paths that read it; its commit locks nothing before the request. */
    @Override
    public void holdSources(long account, UUID request) {}

    /**
     * A question runs on the asker's personal route, paid from the personal purse with no workspace, and only on the
     * revision that intake admitted. The prepare holds the account's write fence, so admission takes no new wait.
     */
    @Override
    public RouteAdmission admit(MentorRequest request, MentorAttempt attempt) {
        @Nullable PersonalModelAdmission port = admissions.getIfAvailable();
        if (port == null) return new RouteAdmission.Refused("UNWIRED");
        return switch (port.admit(Objects.requireNonNull(request.getAccountId()))) {
            case PersonalAdmission.Admitted(PersonalRoute route) ->
                new RouteAdmission.Admitted(FrozenRoute.personal(route));
            case PersonalAdmission.Refused(PersonalReadiness reason) -> new RouteAdmission.Refused(reason.name());
        };
    }

    /**
     * The asker's stamped authority, then, once a personal route is frozen, the consent to publish its result. A busy
     * authority guard is no refusal: it fails the commit's transaction with a {@link CannotAcquireLockException}, and
     * the holder commits again later. An ended personal grant is no refusal either: the question is answered from the
     * default closed list, which is all that an attempt reads.
     */
    @Override
    public Optional<MentorRequest.EndReason> authorityRefusal(MentorRequest request, MentorAttempt attempt) {
        // No intake opens an app question yet; it refuses until the app intake brings its own checks.
        if (request.getAudienceTransport() != Transport.SLACK) {
            return Optional.of(MentorRequest.EndReason.AUTHORIZATION_CHANGED);
        }
        switch (authorization.recheck(request.scopeStamp(), request.audience())) {
            case CURRENT, GRANT_ENDED -> {}
            case STALE -> {
                return Optional.of(MentorRequest.EndReason.AUTHORIZATION_CHANGED);
            }
            case BUSY -> throw new CannotAcquireLockException("A writer holds a mentor authority guard");
        }
        @Nullable PersonalRoute route = personalRoute(attempt);
        if (route == null) return Optional.empty();
        @Nullable PersonalModelAdmission admission = admissions.getIfAvailable();
        if (admission == null || admission.authorizeResult(route) != PersonalResultAuthority.AUTHORIZED) {
            return Optional.of(MentorRequest.EndReason.CONSENT_CHANGED);
        }
        return Optional.empty();
    }

    /** The owner's commitments, read and recorded in the prepare's transaction. */
    @Override
    public List<ContextPacket.Item> packetItems(MentorRequest request, MentorAttempt attempt) {
        return commitments.items(Objects.requireNonNull(request.getAccountId()), attempt.getId());
    }

    @Override
    public boolean answeredElsewhere(MentorRequest request) {
        return effects.answeredElsewhere(request);
    }

    /** An answer needs the basis it was written from, proven for this attempt at its lease epoch. */
    @Override
    public boolean basisCurrent(MentorRequest request, MentorAttempt attempt, Outcome outcome) {
        if (!(outcome instanceof Outcome.Answered(@Nullable BasisRef basis)) || basis == null) return false;
        @Nullable MentorEvidenceBasis port = bases.getIfAvailable();
        return port != null
                && port.isCurrentForAttempt(
                        basis, request.audience(), request.scopeStamp(), attempt.getId(), attempt.getLeaseEpoch());
    }

    private static @Nullable PersonalRoute personalRoute(MentorAttempt attempt) {
        if (attempt.getRoutePayer() != AttemptCredential.PayerKind.PERSONAL_PURSE) return null;
        return new PersonalRoute(
                Objects.requireNonNull(attempt.getAccountId()),
                Objects.requireNonNull(attempt.getRouteModelId()),
                Objects.requireNonNull(attempt.getRouteConnectionId()),
                Objects.requireNonNull(attempt.getRouteTier()),
                Objects.requireNonNull(attempt.getRoutePriceId()),
                Objects.requireNonNull(attempt.getRouteContextWindowTokens()),
                Objects.requireNonNull(attempt.getRouteMaxOutputTokens()));
    }

    /**
     * A settled question gets its one terminal effect. The answer's words stay out of it: it holds the basis only, and
     * only an answer has one. An answer that the commit turned into a failure, such as after a stale basis, does not.
     */
    @Override
    public void committed(MentorRequest request, MentorAttempt attempt, Outcome outcome, MentorRequest.State state) {
        @Nullable
        UUID basis = state == MentorRequest.State.ANSWERED
                        && outcome instanceof Outcome.Answered(@Nullable BasisRef ref)
                        && ref != null
                ? ref.id()
                : null;
        effects.settled(request, state, basis);
    }

    /** A question that timed out, ran out of claims or was refused at prepare gets its fixed failure too. */
    @Override
    public void settled(MentorRequest request, MentorRequest.State state) {
        effects.settled(request, state, null);
    }
}
