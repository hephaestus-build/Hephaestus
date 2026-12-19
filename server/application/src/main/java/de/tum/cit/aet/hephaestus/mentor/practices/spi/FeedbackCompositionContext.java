package de.tum.cit.aet.hephaestus.mentor.practices.spi;

import de.tum.cit.aet.hephaestus.workspaces.practices.spi.FeedbackDestination;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record FeedbackCompositionContext(
        @Nullable PracticePageSupport practicePageSupport,
        @Nullable ConversationEligibility conversationEligibility,
        Map<FeedbackDestination, List<UUID>> nothingNew) {
    public FeedbackCompositionContext(
            @Nullable PracticePageSupport practicePageSupport,
            @Nullable ConversationEligibility conversationEligibility) {
        this(practicePageSupport, conversationEligibility, Map.of());
    }

    public FeedbackCompositionContext {
        nothingNew = Map.copyOf(nothingNew);
    }
}
