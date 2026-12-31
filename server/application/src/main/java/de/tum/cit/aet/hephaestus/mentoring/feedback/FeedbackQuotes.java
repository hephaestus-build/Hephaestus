package de.tum.cit.aet.hephaestus.mentoring.feedback;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.result.QuoteAccess;
import de.tum.cit.aet.hephaestus.reviews.result.QuotesInText;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** The words of stored feedback without the quotes that its reader may not open now. */
@Component
@ConditionalOnServerRole
@RequiredArgsConstructor
public class FeedbackQuotes {
    private final FeedbackBasisRepository basis;
    private final QuotesInText quotes;

    /** What the reader may see of the words of each piece and of its copies on the work. */
    public Map<UUID, QuotesInText.Words> of(long workspaceId, Collection<UUID> feedbackIds, QuoteAccess access) {
        if (feedbackIds.isEmpty()) return Map.of();
        var results = new HashMap<UUID, List<UUID>>();
        feedbackIds.forEach(id -> results.put(id, new ArrayList<>()));
        basis.findReadRows(workspaceId, feedbackIds)
                .forEach(edge ->
                        Objects.requireNonNull(results.get(edge.feedbackId())).add(edge.resultId()));
        return quotes.of(workspaceId, results, access);
    }
}
