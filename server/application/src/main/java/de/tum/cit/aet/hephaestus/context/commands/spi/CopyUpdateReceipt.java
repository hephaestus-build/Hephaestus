package de.tum.cit.aet.hephaestus.context.commands.spi;

import de.tum.cit.aet.hephaestus.context.connections.integrations.ProviderReply;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

public record CopyUpdateReceipt(
        UUID copyId,
        CopyUpdateKind kind,
        @Nullable String externalRef,
        @Nullable String externalUrl,
        @Nullable String reason) {
    public static CopyUpdateReceipt edited(UUID copyId, SummaryReceipt handle) {
        return new CopyUpdateReceipt(copyId, CopyUpdateKind.EDITED, handle.externalRef(), handle.url(), null);
    }

    public static CopyUpdateReceipt gone(UUID copyId, String reason) {
        return new CopyUpdateReceipt(copyId, CopyUpdateKind.GONE, null, null, reason);
    }

    public static CopyUpdateReceipt writtenByAnotherAccount(UUID copyId) {
        return new CopyUpdateReceipt(
                copyId,
                CopyUpdateKind.WRITTEN_BY_ANOTHER_ACCOUNT,
                null,
                null,
                "Another account than the current one wrote the existing copy");
    }

    public static CopyUpdateReceipt limited(UUID copyId) {
        return new CopyUpdateReceipt(
                copyId, CopyUpdateKind.LIMITED, null, null, "The provider's limit refused the change of the copy");
    }

    /** For a failure up to the change itself. Only a limit says that the change did not happen. */
    public static CopyUpdateReceipt failed(UUID copyId, RuntimeException failure, String reason) {
        return ProviderReply.causeOf(failure, ProviderReply.ThrottleException.class) == null
                ? transientFailure(copyId, reason)
                : limited(copyId);
    }

    public static CopyUpdateReceipt transientFailure(UUID copyId, String reason) {
        return new CopyUpdateReceipt(copyId, CopyUpdateKind.TRANSIENT, null, null, reason);
    }
}
