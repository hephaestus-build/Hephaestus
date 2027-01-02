package de.tum.cit.aet.hephaestus.platform.privacy;

import de.tum.cit.aet.hephaestus.platform.privacy.PersonDataRequest.WaitingFor;
import java.time.Instant;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/** The preview or erasure receipt that the requester can inspect. */
public interface PersonRequest {
    UUID getId();

    PersonDataRequest.State getState();

    @Nullable
    Long getAdministratorAccountId();

    @Nullable
    String getScopeJson();

    @Nullable
    String getSelectionsJson();

    String getCountsJson();

    String getCompletedJson();

    @Nullable
    String getListedCopiesJson();

    @Nullable
    String getFailureCode();

    @Nullable
    WaitingFor getWaitingFor();

    @Nullable
    Instant getWaitingSince();

    @Nullable
    Instant getNextCheckAt();

    @Nullable
    Instant getSelectedAgainAt();

    @Nullable
    String getOpenWritesBound();

    Instant getExpiresAt();

    @Nullable
    Instant getDeliveredAt();

    /** Whether the person gets an email when the erasure ends. The address itself stays in the engine. */
    boolean isNoticeFollowing();

    /** Only the delivery transaction locks a preview for delivery. */
    interface Delivery extends PersonRequest {
        boolean deliver(Instant now);
    }
}
