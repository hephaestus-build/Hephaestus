package de.tum.cit.aet.hephaestus.reviews.privacy.adapter;

import de.tum.cit.aet.hephaestus.platform.privacy.spi.PersonCopyIdentity;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.privacy.spi.ConversationFeedbackErasure;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class ConversationFeedbackErasureAdapter implements ConversationFeedbackErasure {
    private final DerivedCheckEraser eraser;
    private final ObjectMapper mapper;

    @Override
    @Transactional
    public int eraseConversationFeedbackAboutUser(
            long ws, @Nullable Long account, @Nullable PersonCopyIdentity copied) {
        if (account == null && copied == null) return 0;
        return eraser.erase(
                ws, ErasedWork.THREADS.about(account, copied == null ? null : mapper.writeValueAsString(copied)));
    }
}
