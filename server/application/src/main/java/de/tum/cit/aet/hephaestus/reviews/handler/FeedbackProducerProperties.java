package de.tum.cit.aet.hephaestus.reviews.handler;

import java.util.LinkedHashSet;
import java.util.Set;
import lombok.Getter;
import lombok.Setter;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Which producer a sealed review hands off to (ADR 0160). Both settings stay off in production, until a release opens
 * the mentor. That release removes {@link #allowMentorBeforeAdviceErasure}, whose name is older than the removal of the
 * unused store of personal advice.
 */
@Getter
@Setter
@ConfigurationProperties(prefix = "hephaestus.practice-review.feedback-producer")
public class FeedbackProducerProperties {
    /**
     * Lets a seal choose the mentor before the release that may open it. For a synthetic proof environment only: the
     * server logs a warning at start while it is set.
     */
    private boolean allowMentorBeforeAdviceErasure = false;

    /** The workspaces whose sealed reviews go to the mentor, when the author qualifies. */
    private Set<Long> mentorWorkspaceIds = new LinkedHashSet<>();
}
