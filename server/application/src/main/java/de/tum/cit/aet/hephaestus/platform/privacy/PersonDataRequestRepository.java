package de.tum.cit.aet.hephaestus.platform.privacy;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** The engine reads the scope without locking, then locks the accounts before the request. */
public interface PersonDataRequestRepository {
    record Admission(String state, @Nullable String scopeJson) {}

    record StepAdmission(
            @Nullable Long administratorAccountId, @Nullable String scopeJson) {}

    PersonDataRequest create();

    Optional<PersonDataRequest> findById(UUID id);

    Optional<PersonDataRequest> lock(UUID id);

    PersonDataRequest saveAndFlush(PersonDataRequest request);

    /** A waiting request rests until its next check, so ten waits never hold the others back. */
    List<UUID> dueForErasure();

    List<UUID> findInterruptedForPerson(@Nullable Long accountId, String identitiesJson);

    Optional<Admission> admission(UUID id);

    Optional<StepAdmission> stepAdmission(UUID id);

    Optional<Long> administratorOfErasure(UUID id);

    boolean hasOtherErasure(UUID id, long accountId);

    List<UUID> lockActive(long accountId);

    void expirePreviews();
}
