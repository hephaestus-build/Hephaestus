package de.tum.cit.aet.hephaestus.mentor.runtime;

import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.mentor.spi.BasisRef;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorAuthorization;
import de.tum.cit.aet.hephaestus.mentor.spi.MentorEvidenceBasis;
import de.tum.cit.aet.hephaestus.mentor.spi.RouteAdmission;
import de.tum.cit.aet.hephaestus.mentor.spi.Transport;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.ObjectProvider;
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
    private final ObjectProvider<MentorAuthorization> authorization;
    private final ObjectProvider<MentorEvidenceBasis> bases;

    @Override
    public MentorRequest.Kind kind() {
        return MentorRequest.Kind.MESSAGE;
    }

    /** No personal route is admitted before the personal model admission is wired. */
    @Override
    public RouteAdmission admit(MentorRequest request, MentorAttempt attempt) {
        return new RouteAdmission.Refused("UNWIRED");
    }

    @Override
    public Optional<MentorRequest.EndReason> authorityRefusal(MentorRequest request) {
        @Nullable MentorAuthorization port = authorization.getIfAvailable();
        // No intake opens an app question yet; it refuses until the app intake brings its own checks.
        if (port == null
                || request.getAudienceTransport() != Transport.SLACK
                || !port.isCurrent(request.scopeStamp(), request.audience())) {
            return Optional.of(MentorRequest.EndReason.AUTHORIZATION_CHANGED);
        }
        return Optional.empty();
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

    /** R2 stores no answer text: the commit's request state is the whole record until the effect units add theirs. */
    @Override
    public void committed(MentorRequest request, MentorAttempt attempt, Outcome outcome, MentorAttempt.EndReason end) {}
}
