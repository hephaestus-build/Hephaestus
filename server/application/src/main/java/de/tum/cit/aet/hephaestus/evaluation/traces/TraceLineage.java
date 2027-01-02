package de.tum.cit.aet.hephaestus.evaluation.traces;

import de.tum.cit.aet.hephaestus.evaluation.traces.dto.ReviewLineageDTO;
import de.tum.cit.aet.hephaestus.evaluation.traces.dto.ReviewLineageEdgeDTO;
import de.tum.cit.aet.hephaestus.evaluation.traces.dto.ReviewLineageNodeDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.reviews.checks.spi.LineageKind;
import de.tum.cit.aet.hephaestus.reviews.findings.reviewoutput.ReviewLineageFilterParams;
import de.tum.cit.aet.hephaestus.reviews.runs.reviewoutput.ReviewLineageService;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

@Service
@ConditionalOnServerRole
@RequiredArgsConstructor
class TraceLineage {
    private final ReviewLineageService records;

    ReviewLineageDTO graph(long ws, ReviewLineageFilterParams filter, long readerAccountId) {
        var facts = records.read(ws, filter, readerAccountId);
        var kind = filter.kind();
        var root = facts.root();
        var nodes = new LinkedHashMap<String, ReviewLineageNodeDTO>();
        var edges = new ArrayList<ReviewLineageEdgeDTO>();
        if (facts.item() != null) {
            nodes.put(
                    key(kind, root),
                    new ReviewLineageNodeDTO(key(kind, root), kind, facts.item(), null, null, null, null));
        }
        for (var review : facts.reviews()) {
            var id = review.id();
            var item = review.item();
            String itemKey = key(LineageKind.ITEM, item.id()), reviewKey = key(LineageKind.REVIEW, id);
            nodes.put(itemKey, new ReviewLineageNodeDTO(itemKey, LineageKind.ITEM, item, null, null, null, null));
            nodes.put(
                    reviewKey, new ReviewLineageNodeDTO(reviewKey, LineageKind.REVIEW, null, review, null, null, null));
            edges.add(new ReviewLineageEdgeDTO(itemKey, reviewKey, "REVIEWED_BY"));
        }
        for (var result : facts.results()) {
            var r = result.check();
            var checkKey = key(LineageKind.CHECK, r.id());
            nodes.put(checkKey, new ReviewLineageNodeDTO(checkKey, LineageKind.CHECK, null, null, r, null, null));
            edges.add(new ReviewLineageEdgeDTO(key(LineageKind.REVIEW, r.reviewId()), checkKey, "RECORDED"));
            for (var problem : result.problems()) {
                var childKey = key(LineageKind.PROBLEM, problem.id());
                // Each check that saw the problem leads to the same node. Show the first words reached.
                nodes.putIfAbsent(
                        childKey,
                        new ReviewLineageNodeDTO(childKey, LineageKind.PROBLEM, null, null, null, problem, null));
                edges.add(new ReviewLineageEdgeDTO(checkKey, childKey, "RECORDS"));
            }
        }
        for (var link : facts.feedback()) {
            var feedbackKey = key(LineageKind.FEEDBACK, link.feedback().id());
            nodes.put(
                    feedbackKey,
                    new ReviewLineageNodeDTO(
                            feedbackKey, LineageKind.FEEDBACK, null, null, null, null, link.feedback()));
            edges.add(new ReviewLineageEdgeDTO(key(LineageKind.CHECK, link.checkId()), feedbackKey, "BASIS"));
            edges.add(new ReviewLineageEdgeDTO(key(LineageKind.PROBLEM, link.problemId()), feedbackKey, "BASIS"));
        }
        if (kind == LineageKind.FEEDBACK && !nodes.containsKey(key(kind, root))) throw missing(root);
        return new ReviewLineageDTO(
                key(kind, root),
                List.copyOf(nodes.values()),
                edges.stream()
                        .filter(e -> nodes.containsKey(e.from()) && nodes.containsKey(e.to()))
                        .distinct()
                        .toList());
    }

    private static String key(LineageKind kind, Object id) {
        return kind.name().toLowerCase(Locale.ROOT) + ":" + id;
    }

    private static EntityNotFoundException missing(Object id) {
        return new EntityNotFoundException("Lineage", id.toString());
    }
}
