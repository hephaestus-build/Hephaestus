package de.tum.cit.aet.hephaestus.reviews.workflows;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

/** Workflow changes of an instance wait for each other. */
@Component
@ConditionalOnServerRole
class CatalogLock {
    @PersistenceContext
    private @Nullable EntityManager entityManager;

    void acquire() {
        Objects.requireNonNull(entityManager)
                .createNativeQuery("SELECT pg_advisory_xact_lock(hashtext('hephaestus'), hashtext('practice-catalog'))")
                .getSingleResult();
    }
}
