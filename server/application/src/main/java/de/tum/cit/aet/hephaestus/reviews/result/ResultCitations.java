package de.tum.cit.aet.hephaestus.reviews.result;

import de.tum.cit.aet.hephaestus.reviews.model.DeliveryProof;
import de.tum.cit.aet.hephaestus.reviews.model.DeliveryResult;
import de.tum.cit.aet.hephaestus.reviews.model.Problem;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;

/** Authorization includes result, problem, example and open-question sources. */
public final class ResultCitations {

    private ResultCitations() {}

    public static List<JsonNode> own(@Nullable JsonNode evidence, List<Problem> problems) {
        Set<JsonNode> problemPlaces = new HashSet<>();
        problems.forEach(problem -> problem.getCitations().forEach(problemPlaces::add));
        List<JsonNode> own = new ArrayList<>();
        if (evidence != null) {
            for (JsonNode citation : evidence.path("citations")) {
                if (!problemPlaces.contains(citation)) own.add(citation);
            }
        }
        return List.copyOf(own);
    }

    public static List<JsonNode> all(DeliveryResult result, List<Problem> problems) {
        var citations = new ArrayList<>(DeliveryProof.citations(result));
        problems.forEach(problem -> problem.getCitations().forEach(citations::add));
        return List.copyOf(citations);
    }
}
