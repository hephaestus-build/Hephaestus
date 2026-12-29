package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.practices.contract.Practices;
import de.tum.cit.aet.hephaestus.practices.contract.VersionFacts;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.hibernate.Session;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

/** Binds Practices facts to Reviews predicates in the page's snapshot. */
@Component
@RequiredArgsConstructor
public class ReviewPracticeFilters {
    // A pin can cover many results. Bound the distinct keys to 32 KiB of bigint values and probe one
    // extra key. Truncation would misclassify current results as stale and change counts across pages.
    static final int MAX_CANDIDATE_PINS = 4096;
    static final String SELECTION_TOO_LARGE =
            "The selection covers more than " + MAX_CANDIDATE_PINS + " practice versions. Narrow the selection.";
    public static final String CURRENT_MEANING = "r.practice_version_id=ANY(CAST(:currentPins AS bigint[]))";

    private final Practices practices;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    public void bySlug(
            long workspaceId,
            @Nullable String practice,
            @Nullable String group,
            String column,
            StringBuilder where,
            Map<String, Object> params) {
        if (practice == null && group == null) return;
        params.put("practiceIds", array(practices.bySlug(workspaceId, practice, group)));
        where.append(" AND ").append(column).append("=ANY(CAST(:practiceIds AS bigint[]))");
    }

    /** The caller supplies the same scoped joins and predicates as the page, before ordering and paging. */
    public void bindCurrentPins(long workspaceId, String from, StringBuilder where, Map<String, Object> params) {
        var pins = Objects.requireNonNull(entityManager)
                .unwrap(Session.class)
                .createNativeQuery(
                        "SELECT DISTINCT r.practice_version_id" + from + where
                                + " AND r.practice_version_id IS NOT NULL LIMIT " + (MAX_CANDIDATE_PINS + 1),
                        Long.class)
                .setProperties(params)
                .getResultList();
        if (pins.size() > MAX_CANDIDATE_PINS)
            throw new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, SELECTION_TOO_LARGE);
        var current = practices.versions(workspaceId, Set.copyOf(pins)).values().stream()
                .filter(version -> Objects.equals(version.meaningKey(), version.currentMeaningKey()))
                .map(VersionFacts::id)
                .collect(Collectors.toSet());
        params.put("currentPins", array(current));
    }

    // Hibernate setProperties expands Java arrays as parameter lists. Bind one PostgreSQL array, even for no matches.
    private static String array(Set<Long> ids) {
        return ids.stream().map(Object::toString).collect(Collectors.joining(",", "{", "}"));
    }
}
