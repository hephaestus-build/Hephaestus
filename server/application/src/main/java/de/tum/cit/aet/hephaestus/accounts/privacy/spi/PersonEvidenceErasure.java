package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

import java.util.Set;
import java.util.UUID;

/**
 * Server-owned evidence copies must be removed before their PostgreSQL job rows. The job-folder
 * implementation supplies a contributor for its own export/selection and implements this hook.
 * Implementations must await deletion of every attempt, including failed attempts, and prevent a
 * running attempt from recreating evidence. A failed acknowledgement stops erasure.
 */
public interface PersonEvidenceErasure extends PersonDataCatalog {
    /**
     * Every job whose inputs contain the exact subject, including developerless proof and copied
     * inputs. Selection uses retained custody even after the job row expires. Receipts remain until
     * physical cleanup is acknowledged.
     */
    Set<UUID> jobsContaining(PersonScope person);

    /** Every job of a review that is about the person, whether or not a copy holds the person's words. */
    Set<UUID> jobsNaming(PersonScope person);

    /**
     * The results of other developers that go with the person because they are about a change that the person wrote and
     * nothing tells who made the change that they read. A receipt or a copy record names nobody for them.
     */
    Set<UUID> resultsWithoutMakers(PersonScope person);

    void eraseJobEvidence(Set<UUID> jobIds);
}
