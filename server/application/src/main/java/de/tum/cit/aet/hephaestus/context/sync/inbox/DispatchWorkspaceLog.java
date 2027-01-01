package de.tum.cit.aet.hephaestus.context.sync.inbox;

import de.tum.cit.aet.hephaestus.platform.telemetry.logging.StructuredLogKeys;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.MDC;

/** Adds the workspace of a delivery to its log entries. */
record DispatchWorkspaceLog(@Nullable Long workspaceId) {
    <T extends @Nullable Object> T call(Supplier<T> work) {
        String previousWorkspaceId = MDC.get(StructuredLogKeys.WORKSPACE_ID);
        if (workspaceId == null) MDC.remove(StructuredLogKeys.WORKSPACE_ID);
        else MDC.put(StructuredLogKeys.WORKSPACE_ID, workspaceId.toString());
        try {
            return work.get();
        } finally {
            if (previousWorkspaceId == null) MDC.remove(StructuredLogKeys.WORKSPACE_ID);
            else MDC.put(StructuredLogKeys.WORKSPACE_ID, previousWorkspaceId);
        }
    }
}
