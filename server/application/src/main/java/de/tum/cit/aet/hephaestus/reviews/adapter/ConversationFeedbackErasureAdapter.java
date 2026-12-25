package de.tum.cit.aet.hephaestus.reviews.adapter;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.spi.ConversationFeedbackErasure;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ConversationFeedbackErasureAdapter implements ConversationFeedbackErasure {
    private final DerivedResultEraser eraser;

    @Override
    @Transactional
    public int eraseConversationFeedbackAboutUser(long ws, long account) {
        return eraser.erase(ws, ErasedWork.THREADS.about(account));
    }
}
