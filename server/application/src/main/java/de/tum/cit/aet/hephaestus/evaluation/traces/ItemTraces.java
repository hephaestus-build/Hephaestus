package de.tum.cit.aet.hephaestus.evaluation.traces;

import de.tum.cit.aet.hephaestus.context.entities.items.spi.ItemKind;
import de.tum.cit.aet.hephaestus.evaluation.traces.dto.ItemTraceDTO;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackMode;
import de.tum.cit.aet.hephaestus.learning.contract.FeedbackModeQuery;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries.PracticeFacts;
import de.tum.cit.aet.hephaestus.learning.spi.ReviewPracticeQueries.PracticeVersionFacts;
import de.tum.cit.aet.hephaestus.learning.version.ReviewOn;
import de.tum.cit.aet.hephaestus.organizations.workspaces.spi.AboutRole;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.reviews.runs.ItemReviews;
import de.tum.cit.aet.hephaestus.reviews.runs.ReviewSummaryQueryService.ItemReview;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ItemTraces {
    private final ItemReviews records;
    private final ReviewPracticeQueries practices;
    private final FeedbackModeQuery feedbackModes;
    private final JsonMapper json;

    public ItemTraceDTO trace(long ws, long itemId) {
        var item = records.requireItem(ws, itemId);
        var history = records.history(ws, itemId);
        var practiceRows = practices.inUseForKind(ws, new ItemKind(item.kind()));
        var versionIds = history.stream()
                .flatMap(review -> review.assignments().values().stream())
                .map(assignment -> assignment.versionId())
                .filter(Objects::nonNull)
                .collect(Collectors.toSet());
        var versionById = practices.versions(ws, versionIds);
        var modes = feedbackModes.effectiveModes(
                ws, practiceRows.stream().map(PracticeFacts::id).toList());
        var trace = practiceRows.stream()
                .map(p -> {
                    var review = history.stream()
                            .filter(r -> r.assignments().containsKey(p.id()))
                            .findFirst()
                            .orElse(null);
                    var assigned = review == null ? null : review.assignments().get(p.id());
                    var version = assigned == null
                            ? p.current()
                            : PracticeVersionFacts.pinned(versionById, p.id(), assigned.versionId());
                    var raw = version == null ? null : version.definition();
                    boolean known = raw != null
                            && raw.has("about")
                            && raw.path("reviewOn").isObject();
                    var reviewOn = raw != null && raw.path("reviewOn").isObject()
                            ? json.convertValue(raw.path("reviewOn"), ReviewOn.class)
                            : new ReviewOn(List.of(), Map.of());
                    var about = raw != null && raw.path("about").isString()
                            ? json.convertValue(raw.path("about"), AboutRole.class)
                            : null;
                    return PracticeTraceDeriver.derive(new TraceInputs(
                            p.slug(),
                            reviewOn,
                            about,
                            known,
                            modes.getOrDefault(p.id(), FeedbackMode.OFF),
                            review == null ? null : review.review(),
                            assigned));
                })
                .toList();
        return new ItemTraceDTO(
                item,
                records.events(ws, itemId, PageRequest.ofSize(100)).getContent(),
                history.stream().map(ItemReview::review).toList(),
                trace);
    }
}
