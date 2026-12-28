package de.tum.cit.aet.hephaestus.mentor.feedback.delivery;

import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopy;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackCopyRepository;
import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class RepeatedSummaryCheck {
    private final FeedbackRepository feedback;
    private final FeedbackCopyRepository copies;

    /**
     * Whether {@code body} repeats the last summary confirmed on the work. A summary whose note Hephaestus closed as
     * fixed is not repeated by the same words: the problem came back, and only a new note says so where Hephaestus
     * never reopens a thread. Only the words count: an earlier release changed the white space of a summary before it
     * stored and posted it.
     */
    public boolean repeats(long workspaceId, long itemId, long developerId, String body) {
        return feedback.findLastConfirmedSummary(workspaceId, itemId, developerId)
                .filter(prior -> words(body).equals(words(prior.getBody())))
                .filter(prior -> copies.findClosedAsFixed(
                                workspaceId,
                                copies
                                        .findByWorkspaceIdAndFeedbackIdOrderByPositionAsc(workspaceId, prior.getId())
                                        .stream()
                                        .map(FeedbackCopy::getId)
                                        .toList())
                        .isEmpty())
                .isPresent();
    }

    private static String words(@Nullable String body) {
        return body == null ? "" : body.replaceAll("\\s+", "");
    }
}
