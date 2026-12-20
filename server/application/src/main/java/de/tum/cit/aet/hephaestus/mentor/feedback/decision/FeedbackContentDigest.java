package de.tum.cit.aet.hephaestus.mentor.feedback.decision;

import de.tum.cit.aet.hephaestus.mentor.feedback.FeedbackQueryRepository;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.ObjectMapper;

@Component
@RequiredArgsConstructor
@ConditionalOnServerRole
@Transactional(readOnly = true)
public class FeedbackContentDigest {
    private final FeedbackQueryRepository queries;
    private final ObjectMapper mapper;

    public String current(long workspaceId, UUID feedbackId) {
        return queries.contentDigest(workspaceId, feedbackId)
                .orElseThrow(() -> new EntityNotFoundException("Feedback", feedbackId.toString()));
    }

    public String orderedPackageDigest(List<String> pieces) {
        return queries.orderedPackageDigest(mapper.writeValueAsString(pieces));
    }
}
