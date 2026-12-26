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
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class PracticeReviewDigest {
    private final JsonMapper mapper;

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
}
