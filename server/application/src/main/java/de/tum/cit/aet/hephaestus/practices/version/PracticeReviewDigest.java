package de.tum.cit.aet.hephaestus.practices.version;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.modulith.NamedInterface;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@NamedInterface(name = "version", propagate = false)
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PracticeReviewDigest {
    private final JsonMapper mapper;
    private final PracticeVersionRepository versions;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    public String of(PracticeDefinition definition) {
        return of(mapper.valueToTree(definition));
    }

    public String of(JsonNode definition) {
        return (String) Objects.requireNonNull(entityManager)
                .createNativeQuery("SELECT practice_review_digest(CAST(:definition AS jsonb))", String.class)
                .setParameter("definition", mapper.writeValueAsString(definition))
                .getSingleResult();
    }

    /** The digest of each definition, in one query. */
    public Map<PracticeDefinition, String> ofEach(Collection<PracticeDefinition> definitions) {
        if (definitions.isEmpty()) return Map.of();
        var asked = List.copyOf(definitions);
        @SuppressWarnings("unchecked") // the query selects one text column
        List<String> digests = Objects.requireNonNull(entityManager)
                .createNativeQuery("""
                        SELECT practice_review_digest(asked.definition)
                        FROM jsonb_array_elements(CAST(:definitions AS jsonb)) WITH ORDINALITY AS asked(definition, position)
                        ORDER BY asked.position
                        """, String.class)
                .setParameter("definitions", mapper.writeValueAsString(asked))
                .getResultList();
        var digestOf = new HashMap<PracticeDefinition, String>();
        for (int i = 0; i < asked.size(); i++) digestOf.put(asked.get(i), digests.get(i));
        return digestOf;
    }

    /**
     * Which versions of these practices ask for the same review. The key of a version is the lowest ID among the
     * versions of its practice with its review digest.
     */
    public PracticeReviewKeys keysOf(long workspaceId, Collection<Long> practiceIds) {
        if (practiceIds.isEmpty()) return new PracticeReviewKeys(Map.of());
        var rows = versions.findReviewDigests(workspaceId, practiceIds);
        var lowest = new HashMap<String, Long>();
        for (var row : rows) lowest.merge(digestOf(row), row.versionId(), Math::min);
        var keys = new HashMap<Long, Long>();
        for (var row : rows) keys.put(row.versionId(), lowest.getOrDefault(digestOf(row), row.versionId()));
        return new PracticeReviewKeys(keys);
    }

    // A version without a digest asks for a review of its own.
    private static String digestOf(PracticeVersionRepository.ReviewDigestRow row) {
        var digest = row.reviewDigest();
        return digest == null ? "version:" + row.versionId() : row.practiceId() + ":" + digest;
    }
}
