package de.tum.cit.aet.hephaestus.mentoring.settings;

import de.tum.cit.aet.hephaestus.reviews.spi.FeedbackSending;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
class FeedbackSendingAdapter implements FeedbackSending {

    private final FeedbackSettingsRepository settings;

    @Override
    public State of(long workspaceId) {
        return settings.sending(workspaceId)
                .map(stored -> new State(stored.getDeliveryStatus(), stored.getPauseCount()))
                .orElseThrow(() -> new IllegalStateException("The workspace of the feedback settings is gone"));
    }
}
