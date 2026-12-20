package de.tum.cit.aet.hephaestus.delivery.spi;

import de.tum.cit.aet.hephaestus.connections.spi.CopyNotSentReason;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record CopyReceipt(
        UUID copyId,
        CopyDisposition disposition,
        @Nullable String externalRef,
        @Nullable String externalUrl,
        @Nullable Boolean writeMayHaveStarted,
        @Nullable CopyForm actualKind,
        @Nullable String threadRef,
        @Nullable CopyNotSentReason notSentReason) {
    public CopyReceipt {
        if ((disposition == CopyDisposition.FAILED && Boolean.FALSE.equals(writeMayHaveStarted))
                != (notSentReason != null))
            throw new IllegalArgumentException("Only a failed copy known to be unsent needs a reason.");
    }

    public CopyReceipt(
            UUID copyId,
            CopyDisposition disposition,
            @Nullable String externalRef,
            @Nullable String externalUrl,
            @Nullable Boolean writeMayHaveStarted,
            @Nullable CopyForm actualKind,
            @Nullable String threadRef) {
        this(copyId, disposition, externalRef, externalUrl, writeMayHaveStarted, actualKind, threadRef, null);
    }

    public CopyReceipt(
            UUID copyId,
            CopyDisposition disposition,
            @Nullable String externalRef,
            @Nullable String externalUrl,
            @Nullable Boolean writeMayHaveStarted,
            @Nullable CopyForm actualKind) {
        this(copyId, disposition, externalRef, externalUrl, writeMayHaveStarted, actualKind, null);
    }

    public boolean acknowledged() {
        return disposition != CopyDisposition.FAILED && externalRef != null && !externalRef.isBlank();
    }

    public boolean unconfirmed() {
        return !acknowledged() && !Boolean.FALSE.equals(writeMayHaveStarted);
    }

    public static CopyReceipt notSent(UUID copyId, CopyNotSentReason reason) {
        return new CopyReceipt(copyId, CopyDisposition.FAILED, null, null, false, null, null, reason);
    }

    public static CopyReceipt attempted(UUID copyId) {
        return new CopyReceipt(copyId, CopyDisposition.FAILED, null, null, true, null);
    }
}
