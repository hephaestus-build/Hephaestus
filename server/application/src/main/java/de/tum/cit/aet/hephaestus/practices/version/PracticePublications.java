package de.tum.cit.aet.hephaestus.practices.version;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.OwnerScope;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** The only writer of publications and of the meaning keys that they set. The caller holds the practice. */
@Service
@ConditionalOnServerRole
@OwnerScope.StoredOwnerOperation
@RequiredArgsConstructor
public class PracticePublications {
    private final PracticePublicationRepository rows;
    private final PracticeVersionRepository versions;
    private final OwnerScope owners;
    private final Clock clock;

    @PersistenceContext
    private @Nullable EntityManager entityManager;

    /**
     * {@link PracticeVersionRepository#findHistory} in the scope of the workspace. Outside it the database shows no
     * publication, and a version that waits for its first use is missing without an error.
     */
    @Transactional
    public List<PracticeVersion> history(long workspaceId, long practiceId) {
        owners.ofWorkspaceJob(workspaceId);
        return versions.findHistory(workspaceId, practiceId);
    }

    /** The publication of each version that has one. */
    @Transactional
    public Map<Long, PracticePublication> of(long workspaceId, Set<Long> versionIds) {
        if (versionIds.isEmpty()) return Map.of();
        owners.ofWorkspaceJob(workspaceId);
        return rows.findByWorkspaceIdAndPracticeVersionIdIn(workspaceId, versionIds).stream()
                .collect(Collectors.toUnmodifiableMap(PracticePublication::getPracticeVersionId, Function.identity()));
    }

    /**
     * Publishes a version that {@link Publication#refusal} lets through, and gives it the meaning that the answer says.
     *
     * @param compared the version in use; null for the first one of a practice
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public PracticePublication publish(
            PracticeVersion version,
            @Nullable PracticeVersion compared,
            Publication.Outcome outcome,
            PracticePublication.Channel channel,
            @Nullable Long accountId) {
        long workspaceId = version.getWorkspaceId();
        long versionId = Objects.requireNonNull(version.getId());
        owners.ofWorkspaceJob(workspaceId);
        long key = switch (Publication.meaning(outcome.change(), outcome.expectation())) {
            case KEPT -> Objects.requireNonNull(compared).getMeaningKey();
            case BY_DIGEST ->
                rows.lastMeaningOfTheSameCheck(workspaceId, versionId).orElse(versionId);
            case NEW -> versionId;
        };
        var entities = Objects.requireNonNull(entityManager);
        // The guard of the versions permits the key only until the publication exists.
        if (key != version.getMeaningKey()) {
            rows.setMeaningKey(workspaceId, versionId, key);
            version.publishedWithKey(key);
        }
        boolean asked = outcome.change() == PracticeChange.CHECK;
        var publication = new PracticePublication(
                workspaceId,
                version.getPractice().getId(),
                versionId,
                compared == null ? null : compared.getId(),
                clock.instant().truncatedTo(ChronoUnit.MICROS),
                accountId,
                channel,
                outcome.testState(),
                asked ? outcome.expectation() : null,
                asked ? Objects.requireNonNull(outcome.reason()).strip() : null);
        entities.persist(publication);
        entities.flush();
        return publication;
    }
}
