package de.tum.cit.aet.hephaestus.mentor.composer;

import de.tum.cit.aet.hephaestus.mentor.basis.PrivateSources;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Reads the ids before Admission.shown removes the ones the writer may see but cannot cite. */
final class PrivateRead {
    private PrivateRead() {}

    static PrivateSources of(
            Admission state,
            ComposerFiles files,
            PrivateFeedback.Request request,
            @Nullable UUID prior,
            boolean reviewOmitted,
            ObjectMapper mapper) {
        var results = new HashSet<UUID>();
        var feedback = new HashSet<UUID>();
        boolean complete = !state.results().isEmpty();
        for (var result : state.results()) complete &= add(results, result.path("resultId"));
        // A review filtered out for this person contributed no words. A missing review leaves the read uncertain.
        if (prior != null) feedback.add(prior);
        else if (state.publicReviewed() && !reviewOmitted) complete = false;
        if (request.open("PRACTICE_PAGE")) {
            var support = state.practicePageSupport();
            if (support == null || !state.complete("PRACTICE_PAGE") || !shown(files, ComposerFiles.SUPPORT))
                complete = false;
            else
                for (var practice : support.path("practices")) {
                    complete &= practice.path("occurrences").isArray();
                    for (var occurrence : practice.path("occurrences"))
                        complete &= add(results, occurrence.path("resultId"));
                }
        }
        var history = state.privateHistory();
        if (history == null) return new PrivateSources(results, feedback, false);
        var coverage = history.path("coverage");
        complete &= !coverage.path("hasMore").asBoolean(true)
                && coverage.path("omittedWithoutCopyAuthority").asInt(-1) == 0;
        complete &= texts(history.path("delivered"), "id", files, ComposerFiles.DELIVERED, mapper, feedback);
        complete &= texts(history.path("queued"), "feedbackId", files, ComposerFiles.PREPARED, mapper, feedback);
        if (files.exists(ComposerFiles.problems())) complete &= shown(files, ComposerFiles.problems());
        return new PrivateSources(results, feedback, complete);
    }

    private static boolean shown(ComposerFiles files, String path) {
        return files.text(path)
                .filter(text -> Js.trim(text).length() <= JsonText.BLOCK_LIMIT)
                .isPresent();
    }

    private static boolean texts(
            JsonNode entries, String key, ComposerFiles files, String path, ObjectMapper mapper, Set<UUID> read) {
        var staged = files.json(path, mapper).orElse(null);
        if (!entries.isArray()
                || staged == null
                || JsonText.stringify(staged, 1).length() > JsonText.BLOCK_LIMIT) return false;
        boolean complete = true;
        for (var entry : entries) {
            var body = entry.path("body");
            if (body.isString()) complete &= add(read, entry.path(key));
            else if (!body.isNull()) complete = false;
        }
        return complete;
    }

    private static boolean add(Set<UUID> ids, JsonNode id) {
        if (!id.isString()) return false;
        try {
            ids.add(UUID.fromString(id.asString()));
            return true;
        } catch (IllegalArgumentException invalid) {
            return false;
        }
    }
}
