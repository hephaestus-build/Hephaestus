package de.tum.cit.aet.hephaestus.conversation;

import de.tum.cit.aet.hephaestus.core.web.MentoringCopy;
import io.swagger.v3.oas.annotations.media.Schema;
import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;

/**
 * The fixed reply that Hephaestus shows in place of the model's words (ADR 0157 decisions 12 and 13): the model only
 * signals the case with {@code refer_to_people}, and no model writes the reply.
 */
@Schema(description = "The fixed reply that Hephaestus shows in place of a written answer")
public record ConversationFixedReplyDTO(
        @NonNull Kind kind,

        @Schema(
                description = "The support resources that apply in the workspace now: plain text, shown verbatim, whose"
                        + " links the client follows. The workspace's own text, else the instance's. Absent when"
                        + " neither is set, and always absent for ABOUT_ANOTHER_PERSON.")
        @Nullable
        String supportResources) {

    /** Why Hephaestus shows a fixed reply. The app and Slack show the fixed line of the kind. */
    @Schema(name = "ConversationFixedReplyKind")
    public enum Kind {
        /** The person is in distress: a fixed line that points to human support, then the support resources. */
        DISTRESS,
        /** Someone asks about another person: the same refusal whether or not data exists. */
        ABOUT_ANOTHER_PERSON;

        /** The mentoring copy code of the kind's fixed line. */
        public String copyCode() {
            return MentoringCopy.code("conversation.fixed-reply.", this);
        }
    }
}
