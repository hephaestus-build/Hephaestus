package de.tum.cit.aet.hephaestus.reviews.practices.adapter;

import de.tum.cit.aet.hephaestus.core.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.AdviceStaleCause;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.DocumentFeedbackErasure;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class DocumentFeedbackErasureAdapter implements DocumentFeedbackErasure {
    private final PracticesPrivacyRepository rows;
    private final DerivedResultEraser eraser;
    private final ConversationContextLocks context;

    /** A purge publishes no document erasure, so the fence is taken here, after the caller's document locks. */
    @Override
    @Transactional
    public int eraseAllDocumentsForWorkspace(long ws) {
        context.exclude(List.of(ws));
        return eraser.erase(ws, rows.documentResultIds(ws), AdviceStaleCause.WITHDRAWAL);
    }
}
