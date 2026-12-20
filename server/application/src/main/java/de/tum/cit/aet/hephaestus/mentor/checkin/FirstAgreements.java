package de.tum.cit.aet.hephaestus.mentor.checkin;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.FirstAgreementAnswers;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonAct;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The choices that the conversation offers once, after the person's first Helpful answer. One answer writes every
 * accepted item and the answer itself in one transaction, so they commit together or not at all.
 */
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
     * The admission takes the account's identity locks, then the account row for update, then the reflection takes the
     * check-in create lock. A save never holds the row while it waits for an identity, and a second save waits on the
     * row, then finds the reflection that the first one wrote.
     */
    @Transactional
    public FirstAgreementAnswerDTO answer(PersonAct act, AnswerFirstAgreementRequestDTO request) {
        var admission = checkIns.admitAgreement(act);
        Instant answeredAt = answers.answerFirstAgreement(admission.account());
        var schedule = request.weeklyReflection();
        @Nullable CheckInDTO reflection = schedule == null ? null : checkIns.agreeReflection(admission, schedule);
        return new FirstAgreementAnswerDTO(answeredAt, reflection);
    }
}
