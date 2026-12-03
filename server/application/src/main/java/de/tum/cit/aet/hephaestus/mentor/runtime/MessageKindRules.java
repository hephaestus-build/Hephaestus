package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisRef;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorEvidenceBasis;
import de.tum.cit.aet.hephaestus.mentor.spi.RouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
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
    private final MentorEffects effects;

    @Override
    public MentorRequest.Kind kind() {
        return MentorRequest.Kind.MESSAGE;
    }

    /** No personal route is admitted before the personal model admission is wired. */
    @Override
    public RouteAdmission admit(MentorRequest request, MentorAttempt attempt) {
        return new RouteAdmission.Refused("UNWIRED");
    }

    /**
     * A busy authority guard is no refusal: it fails the commit's transaction with a
     * {@link CannotAcquireLockException}, and the holder commits again later.
     */
    @Override
    public Optional<MentorRequest.EndReason> authorityRefusal(MentorRequest request) {
        // No intake opens an app question yet; it refuses until the app intake brings its own checks.
        if (request.getAudienceTransport() != Transport.SLACK) {
            return Optional.of(MentorRequest.EndReason.AUTHORIZATION_CHANGED);
        }
        return switch (authorization.recheck(request.scopeStamp(), request.audience())) {
            case CURRENT -> Optional.empty();
            case STALE -> Optional.of(MentorRequest.EndReason.AUTHORIZATION_CHANGED);
            case BUSY -> throw new CannotAcquireLockException("A writer holds a mentor authority guard");
        };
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
