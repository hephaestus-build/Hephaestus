package de.tum.cit.aet.hephaestus.context.integrations.slack.queries.item;

import de.tum.cit.aet.hephaestus.context.entities.items.chat.item.ThreadEvents;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemRef;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemVersion;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.ReviewedItems;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.domain.SlackThreadRepository;
import de.tum.cit.aet.hephaestus.context.integrations.slack.entities.thread.SlackThreadCandidateSource;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@ConditionalOnBooleanProperty(value = "hephaestus.integration.slack.channel-messages.enabled", matchIfMissing = true)
@ConditionalOnBooleanProperty("hephaestus.integration.slack.enabled")
@RequiredArgsConstructor
class SlackThreadReviewWatermark implements ReviewedItems {
    private final SlackThreadRepository threads;
    private final ThreadItemSource source;
    private final SlackThreadCandidateSource candidates;

    @Override
    public void reviewed(ItemRef item, ItemVersion version) {
        if (!ThreadEvents.THREAD.equals(item.kind())) return;
        Long threadId = threads.threadId(item);
        if (threadId == null) return;
        threads.findByWorkspaceIdAndId(item.workspaceId(), threadId).ifPresent(thread -> {
            // A turn that arrives after the version check must stay beyond the watermark.
            String through = thread.getLastTs();
            if (through != null && source.pin(item, null).version().equals(version))
                candidates.markReviewed(item.workspaceId(), threadId, through);
        });
    }
}
