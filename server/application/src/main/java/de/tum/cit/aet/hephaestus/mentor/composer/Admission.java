package de.tum.cit.aet.hephaestus.mentor.composer;

import static de.tum.cit.aet.hephaestus.mentor.composer.Js.isRecord;
import static de.tum.cit.aet.hephaestus.mentor.composer.Js.listOf;
import static de.tum.cit.aet.hephaestus.mentor.composer.Js.string;

import de.tum.cit.aet.hephaestus.practices.contract.FeedbackDestination;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * The admitted results of one review and the server's reads that route its private feedback, in the shape the
 * composers read them, with progress kept per private destination.
 *
 * @param results each admitted result with its citations lifted beside its evidence and each problem's id as
 *     {@code problemId}, in the key order the prompts show; a problem keeps the {@code identity} the server sent
 * @param decided the practices the review's prepared private pieces already decide, per private destination
 * @param deliveries the room those pieces used, per private destination
 * @param practicePageSupport the page support read, or null when it is missing or does not match the results
 * @param conversationEligibility the conversation routing read, or null when it is missing or does not match
 * @param privateHistory the bounded read of earlier private feedback, or null when it was not read
 * @param admittedPractices the practices whose results the seal recorded
 * @param publicPractices those of them with a result that may speak on the work
 * @param publicBasis the original public candidates, in admission order, for a withholding without copy
 * @param unavailablePrivate the original undecided basis per practice where routing could not be read
 * @param nothingNew the results for each withholding where no candidate remained at a destination
 */
record Admission(
        List<ObjectNode> results,
        String digest,
        boolean publicReviewed,
        Map<String, Set<String>> decided,
        Map<String, Integer> deliveries,
        @Nullable JsonNode practicePageSupport,
        @Nullable JsonNode conversationEligibility,
        @Nullable JsonNode privateHistory,
        Set<String> admittedPractices,
        Set<String> publicPractices,
        List<UUID> publicBasis,
        Map<FeedbackDestination, List<List<UUID>>> unavailablePrivate,
        Map<FeedbackDestination, List<List<UUID>>> nothingNew) {
    private static final JsonNodeFactory JSON = JsonNodeFactory.instance;

    private static final List<String> PRACTICE_PAGE_DECISIONS = List.of(
            "ADMIT",
            "FEEDBACK_OFF",
            "GATE_REFUSED",
            "NO_EVIDENCE",
            "UNCORROBORATED",
            "BACKFILL_HELD",
            "RECENTLY_SURFACED",
            "UNATTRIBUTABLE_SUBJECT");

    private static final List<String> CONVERSATION_DECISIONS = List.of(
            "ADMIT",
            "FEEDBACK_OFF",
            "CONVERSATION_UNAVAILABLE",
            "GATE_REFUSED",
            "UNATTRIBUTABLE_SUBJECT",
            "REVIEWER_DEFERRED",
            "BACKFILL_QUIET");

    /**
     * Reads the admission answer as the server writes it.
     *
     * @param response the admission answer's JSON
     * @param decidedResults the admitted results each private destination's prepared pieces already decide
     */
    static Admission of(JsonNode response, Map<String, Set<String>> decidedResults) {
        var results = new ArrayList<ObjectNode>();
        for (JsonNode admitted : listOf(response.path("admitted"))) results.add(AdmittedResults.normalize(admitted));
        var decided = Map.<String, Set<String>>of(
                "PRACTICE_PAGE", practicesOf(results, decidedResults.getOrDefault("PRACTICE_PAGE", Set.of())),
                "CONVERSATION", practicesOf(results, decidedResults.getOrDefault("CONVERSATION", Set.of())));
        JsonNode progress = response.path("privateProgress");
        JsonNode history = response.path("privateHistory");
        var page = practicePageSupport(response.path("practicePageSupport"), results);
        var conversation = conversationEligibility(response.path("conversationEligibility"), results);
        var unavailable = new EnumMap<FeedbackDestination, List<List<UUID>>>(FeedbackDestination.class);
        unavailablePrivate(unavailable, FeedbackDestination.PRACTICE_PAGE, page, results, decided);
        unavailablePrivate(unavailable, FeedbackDestination.CONVERSATION, conversation, results, decided);
        return new Admission(
                results,
                Evidence.text(response.path("admissionDigest")),
                ReviewOnWork.isTrue(response.path("publicReviewed")),
                decided,
                Map.of(
                        "PRACTICE_PAGE", progress.path("practicePageDeliveries").asInt(0),
                        "CONVERSATION", progress.path("conversationDeliveries").asInt(0)),
                page,
                conversation,
                history.isObject() ? history : null,
                results.stream()
                        .map(result -> Evidence.text(result.path("practiceSlug")))
                        .collect(Collectors.toUnmodifiableSet()),
                results.stream()
                        .filter(result -> ReviewOnWork.isTrue(result.path("publicEligible")))
                        .map(result -> Evidence.text(result.path("practiceSlug")))
                        .collect(Collectors.toUnmodifiableSet()),
                results.stream()
                        .filter(ReviewOnWork::publicNotMet)
                        .map(Admission::resultId)
                        .toList(),
                Map.copyOf(unavailable),
                Map.of());
    }

    private static void unavailablePrivate(
            Map<FeedbackDestination, List<List<UUID>>> unavailable,
            FeedbackDestination destination,
            @Nullable JsonNode read,
            List<ObjectNode> results,
            Map<String, Set<String>> decided) {
        if (read != null && !"UNAVAILABLE".equals(string(read.path("state")))) return;
        var byPractice = new LinkedHashMap<String, List<UUID>>();
        for (var result : results) {
            String slug = Evidence.text(result.path("practiceSlug"));
            if ("NOT_MET".equals(string(result.path("outcome")))
                    && !decided.getOrDefault(destination.name(), Set.of()).contains(slug))
                byPractice.computeIfAbsent(slug, ignored -> new ArrayList<>()).add(resultId(result));
        }
        if (!byPractice.isEmpty())
            unavailable.put(
                    destination, byPractice.values().stream().map(List::copyOf).toList());
    }

    private static UUID resultId(ObjectNode result) {
        return UUID.fromString(Evidence.text(result.path("resultId")));
    }

    /** Narrows the covered admission to the problems this plan can use. The original rows stay at the seal. */
    Admission forComposition(Set<UUID> answered, Map<FeedbackDestination, List<UUID>> closedPrivateRoutes) {
        if (answered.isEmpty() && closedPrivateRoutes.isEmpty()) return this;
        var available = AdmittedResults.withoutAnswered(results, answered);
        var slugsById = new LinkedHashMap<UUID, String>();
        for (var result : results)
            if ("NOT_MET".equals(string(result.path("outcome"))))
                slugsById.put(resultId(result), Evidence.text(result.path("practiceSlug")));
        var survivingSlugs = Set.copyOf(Evidence.notMetPractices(available));
        var survivingIds = available.stream()
                .map(result -> Evidence.text(result.path("resultId")))
                .collect(Collectors.toSet());
        var pending = new EnumMap<FeedbackDestination, List<List<UUID>>>(FeedbackDestination.class);
        if (!publicBasis.isEmpty() && available.stream().noneMatch(ReviewOnWork::publicNotMet))
            pending.put(FeedbackDestination.ON_WORK, List.of(publicBasis));
        for (var route : closedPrivateRoutes.entrySet()) {
            var destination = route.getKey();
            var alreadyDecided = decided.getOrDefault(destination.name(), Set.of());
            var byPractice = new LinkedHashMap<String, List<UUID>>();
            for (var id : route.getValue()) {
                String slug = slugsById.get(id);
                if (slug != null
                        && !alreadyDecided.contains(slug)
                        && !(survivingSlugs.contains(slug) && routedTo(destination.name(), slug)))
                    byPractice
                            .computeIfAbsent(slug, ignored -> new ArrayList<>())
                            .add(id);
            }
            if (!byPractice.isEmpty())
                pending.put(
                        destination,
                        byPractice.values().stream().map(List::copyOf).toList());
        }
        var survivingDecisions = new LinkedHashMap<String, Set<String>>();
        decided.forEach((destination, slugs) -> survivingDecisions.put(
                destination, slugs.stream().filter(survivingSlugs::contains).collect(Collectors.toUnmodifiableSet())));
        return new Admission(
                List.copyOf(available),
                digest,
                publicReviewed,
                Map.copyOf(survivingDecisions),
                deliveries,
                narrowed(practicePageSupport, "practices", "practiceSlug", survivingSlugs),
                narrowed(conversationEligibility, "results", "resultId", survivingIds),
                privateHistory,
                admittedPractices,
                publicPractices,
                publicBasis,
                unavailablePrivate,
                Map.copyOf(pending));
    }

    /**
     * A read as a turn shows it. A piece may cite only {@link #results()}, so another result keeps its facts and loses
     * its {@code resultId}: with it, the model cites the result and the check refuses the piece.
     */
    JsonNode shown(JsonNode read) {
        var citable = results.stream()
                .map(result -> result.path("resultId").asString())
                .collect(Collectors.toSet());
        var shown = read.deepCopy();
        for (var source : shown.findParents("resultId"))
            if (!citable.contains(source.path("resultId").asString())) ((ObjectNode) source).remove("resultId");
        return shown;
    }

    private static @Nullable JsonNode narrowed(
            @Nullable JsonNode read, String entries, String key, Set<String> available) {
        if (!(read instanceof ObjectNode object) || !read.path(entries).isArray()) return read;
        var filtered = object.deepCopy();
        listOf(read.path(entries)).stream()
                .filter(entry -> available.contains(Evidence.text(entry.path(key))))
                .forEach(filtered.putArray(entries)::add);
        return filtered;
    }

    private static Set<String> practicesOf(List<ObjectNode> results, Set<String> resultIds) {
        var practices = new TreeSet<String>();
        for (var result : results)
            if (resultIds.contains(Evidence.text(result.path("resultId"))))
                practices.add(Evidence.text(result.path("practiceSlug")));
        return practices;
    }

    /** The page support read when it covers exactly the NOT_MET practices and admits only with occurrences. */
    private static @Nullable JsonNode practicePageSupport(JsonNode value, List<ObjectNode> results) {
        if (!isRecord(value) || !value.path("readAt").isString()) return null;
        String state = string(value.path("state"));
        if ("UNAVAILABLE".equals(state) || "REFUSED".equals(state)) return value;
        if (!"COMPLETE".equals(state) || !value.path("practices").isArray()) return null;
        var expected = new HashSet<String>();
        for (var result : results)
            if ("NOT_MET".equals(string(result.path("outcome"))))
                expected.add(Evidence.text(result.path("practiceSlug")));
        for (JsonNode practice : value.path("practices")) {
            String decision = string(practice.path("decision"));
            if (decision == null
                    || !PRACTICE_PAGE_DECISIONS.contains(decision)
                    || (decision.equals("GATE_REFUSED")
                            && practice.path("stopReason").isNull())
                    || !expected.remove(Evidence.text(practice.path("practiceSlug")))
                    || (!decision.equals("ADMIT")
                            && !practice.path("occurrences").isEmpty())) return null;
        }
        return expected.isEmpty() ? value : null;
    }

    /** The conversation routing read when it decides exactly the NOT_MET results. */
    private static @Nullable JsonNode conversationEligibility(JsonNode value, List<ObjectNode> results) {
        if (!isRecord(value) || !value.path("readAt").isString()) return null;
        String state = string(value.path("state"));
        if ("UNAVAILABLE".equals(state) || "REFUSED".equals(state)) {
            var closed = JSON.objectNode();
            closed.put("state", state);
            closed.set("readAt", value.path("readAt"));
            return closed;
        }
        if (!"COMPLETE".equals(state) || !value.path("results").isArray()) return null;
        var expected = new HashSet<String>();
        for (var result : results)
            if ("NOT_MET".equals(string(result.path("outcome")))) expected.add(Evidence.text(result.path("resultId")));
        for (JsonNode decision : value.path("results")) {
            String chosen = string(decision.path("decision"));
            if (chosen == null
                    || !CONVERSATION_DECISIONS.contains(chosen)
                    || (chosen.equals("GATE_REFUSED")
                            && decision.path("stopReason").isNull())
                    || !expected.remove(Evidence.text(decision.path("resultId")))) return null;
        }
        return expected.isEmpty() ? value : null;
    }

    boolean complete(String destination) {
        JsonNode read = destination.equals("PRACTICE_PAGE") ? practicePageSupport : conversationEligibility;
        return read != null && "COMPLETE".equals(string(read.path("state")));
    }

    /** Whether the server routes this practice's NOT_MET result to the destination. */
    boolean routedTo(String destination, String practiceSlug) {
        if (destination.equals("PRACTICE_PAGE"))
            return complete(destination)
                    && listOf(practicePageSupport == null ? JSON.missingNode() : practicePageSupport.path("practices"))
                            .stream()
                            .anyMatch(practice -> practiceSlug.equals(string(practice.path("practiceSlug")))
                                    && "ADMIT".equals(string(practice.path("decision"))));
        if (!complete(destination) || conversationEligibility == null) return false;
        var admitted = new HashSet<String>();
        for (JsonNode route : conversationEligibility.path("results"))
            if ("ADMIT".equals(string(route.path("decision")))) admitted.add(Evidence.text(route.path("resultId")));
        return results.stream()
                .anyMatch(result -> practiceSlug.equals(string(result.path("practiceSlug")))
                        && "NOT_MET".equals(string(result.path("outcome")))
                        && admitted.contains(Evidence.text(result.path("resultId"))));
    }

    /** Why the destination cannot carry this practice, for a refusal the composer can act on. */
    String destinationRefusal(String destination, String practiceSlug) {
        if (decided.getOrDefault(destination, Set.of()).contains(practiceSlug))
            return "already decided by private feedback an earlier attempt of this review prepared";
        if (destination.equals("PRACTICE_PAGE")) {
            if (!complete(destination) || practicePageSupport == null) return "not routed";
            return listOf(practicePageSupport.path("practices")).stream()
                    .filter(practice -> practiceSlug.equals(string(practice.path("practiceSlug"))))
                    .map(practice -> Evidence.text(practice.path("decision")))
                    .findFirst()
                    .orElse("not routed");
        }
        var ids = new HashSet<String>();
        for (var result : results)
            if (practiceSlug.equals(string(result.path("practiceSlug"))))
                ids.add(Evidence.text(result.path("resultId")));
        var decisions = new LinkedHashSet<String>();
        if (complete(destination) && conversationEligibility != null)
            for (JsonNode route : conversationEligibility.path("results"))
                if (ids.contains(Evidence.text(route.path("resultId"))))
                    decisions.add(Evidence.text(route.path("decision")));
        return decisions.isEmpty() ? "not routed" : String.join(", ", decisions);
    }

    /** The distinct pieces of work a new practice-page card for the practice may cite. */
    int negativePiecesOfWork(String practiceSlug) {
        if (!complete("PRACTICE_PAGE") || practicePageSupport == null) return 0;
        var pieces = new HashSet<String>();
        listOf(practicePageSupport.path("practices")).stream()
                .filter(practice -> practiceSlug.equals(string(practice.path("practiceSlug"))))
                .findFirst()
                .ifPresent(practice -> listOf(practice.path("occurrences"))
                        .forEach(occurrence -> pieces.add(Evidence.text(occurrence.path("itemKind")) + ":"
                                + Evidence.text(occurrence.path("itemId")))));
        return pieces.size();
    }

    /** The practices each private destination's prepared pieces already decide, together, sorted. */
    List<String> decidedPractices() {
        var all = new TreeSet<String>();
        decided.values().forEach(all::addAll);
        return List.copyOf(all);
    }
}
