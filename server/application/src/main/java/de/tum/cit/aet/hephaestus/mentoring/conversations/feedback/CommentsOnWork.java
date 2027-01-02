package de.tum.cit.aet.hephaestus.mentoring.conversations.feedback;

import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.DeliveredFeedbackPracticeDTO;
import de.tum.cit.aet.hephaestus.mentoring.conversations.feedback.dto.DeliveredWorkFeedbackCopyDTO;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** The comments of Hephaestus that stand on one item, for the person whom they are for. */
public interface CommentsOnWork {
    /** The newest first. Empty when somebody else is signed in. */
    List<Comment> onWork(long workspace, long account, long item);

    /** @param practices the practices that the comment is about. Empty when it rests on none */
    record Comment(
            UUID id, Instant at, List<DeliveredFeedbackPracticeDTO> practices, DeliveredWorkFeedbackCopyDTO copy) {
        public Comment {
            practices = List.copyOf(practices);
        }
    }
}
