package de.tum.cit.aet.hephaestus.organizations.workspaces.context;

import de.tum.cit.aet.hephaestus.organizations.workspaces.dto.WorkspaceDTO.EmergencyVisitDTO;
import java.util.Optional;

/**
 * Instance administration uses the exact grant that the request entered with. The filter clears it
 * on every exit. It must not be inherited by background tasks.
 */
public final class WorkspaceElevationContext {
    private record Grant(long workspaceId, EmergencyVisitDTO visit) {}

    private static final ThreadLocal<Grant> CURRENT = new ThreadLocal<>();

    private WorkspaceElevationContext() {}

    static void set(long workspaceId, EmergencyVisitDTO visit) {
        CURRENT.set(new Grant(workspaceId, visit));
    }

    public static Optional<EmergencyVisitDTO> visit(long workspaceId) {
        return Optional.ofNullable(CURRENT.get())
                .filter(g -> g.workspaceId == workspaceId)
                .map(Grant::visit);
    }

    public static Optional<Long> grant(long workspaceId) {
        return visit(workspaceId).map(EmergencyVisitDTO::grantId);
    }

    public static boolean isElevated(long workspaceId) {
        return grant(workspaceId).isPresent();
    }

    static void clear() {
        CURRENT.remove();
    }
}
