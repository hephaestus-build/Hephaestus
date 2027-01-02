package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.adapter;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackLineages;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.ConversationContextLocks;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure;
import de.tum.cit.aet.hephaestus.platform.privacy.spi.TextErasure.Request;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.UnaryOperator;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Feedback to somebody else can quote the person in a sentence that no check holds. It goes with its whole lineage. An
 * edited text would no longer be what Hephaestus sent.
 */
@Component
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
class FeedbackText implements TextErasure.Store {
    private final OwnerScope owners;
    private final ConversationContextLocks context;
    private final FeedbackRepository feedback;
    private final FeedbackLineages lineages;

    @Override
    public Set<String> tables() {
        return Set.of("feedback", "feedback_copy");
    }

    /** Hephaestus wrote these texts, so none of them says what the person wrote. */
    @Override
    public void collect(Request request, Consumer<String> words) {}

    @Override
    @Transactional
    public long replace(Request request, UnaryOperator<String> redact) {
        long ws = request.workspaceId();
        owners.ofWorkspaceJob(ws);
        context.exclude(List.of(ws));
        var quoting = new HashSet<UUID>();
        try (var texts = feedback.words(ws)) {
            texts.forEach(text -> {
                if (!text.getWords().equals(redact.apply(text.getWords()))) quoting.add(text.getFeedbackId());
            });
        }
        return quoting.isEmpty() ? 0 : lineages.erase(ws, lineages.lockForErasure(ws, quoting));
    }
}
