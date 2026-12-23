package de.tum.cit.aet.hephaestus.mentor.checkin;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.FirstAgreementAnswers;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.mentor.checkin.CheckInRejectedException.Reason;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** The choices that the conversation offers once, after the person's first Helpful answer. */
@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
public class FirstAgreements {
    private final OwnerScope owners;
    private final FirstAgreementAnswers answers;
    private final CheckIns checkIns;

    @Transactional(readOnly = true)
    public FirstAgreementDTO read(PersonAct act) {
        return new FirstAgreementDTO(
                answers.firstAgreementAnsweredAt(owners.fromPrincipal(act)).orElse(null));
    }

    /**
     * A weekly reflection is a check-in, and Hephaestus sends none, so an answer that asks for one is refused and
     * nothing is written.
     */
    @Transactional
    public FirstAgreementAnswerDTO answer(PersonAct act, AnswerFirstAgreementRequestDTO request) {
        if (request.weeklyReflection() != null) throw new CheckInRejectedException(Reason.NOT_AVAILABLE);
        long account = checkIns.admitAgreement(act);
        return new FirstAgreementAnswerDTO(answers.answerFirstAgreement(account), null);
    }
}
