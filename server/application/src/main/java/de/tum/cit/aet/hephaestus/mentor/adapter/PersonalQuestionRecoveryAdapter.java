package de.tum.cit.aet.hephaestus.mentor.adapter;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.RestoredPersonalQuestionDeletions;
import de.tum.cit.aet.hephaestus.mentor.runtime.MentorAppQuestions;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** Erasure recovery deletes restored questions again as the person's delete did. */
@Component
@ConditionalOnServerRole
class PersonalQuestionRecoveryAdapter implements RestoredPersonalQuestionDeletions {
    private final MentorAppQuestions questions;

    PersonalQuestionRecoveryAdapter(MentorAppQuestions questions) {
        this.questions = questions;
    }

    @Override
    public boolean deleteAgain(long accountId, List<UUID> requestIds) {
        return questions.deleteAgain(accountId, requestIds);
    }
}
