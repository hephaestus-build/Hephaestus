package de.tum.cit.aet.hephaestus.organizations.workspaces.context;

import de.tum.cit.aet.hephaestus.organizations.workspaces.dto.WorkspaceDTO.EmergencyVisitDTO;
import java.time.Instant;
import java.util.function.Supplier;

/** A request that the filter admitted with emergency access, for a test that calls a service without one. */
public final class EmergencyVisits {
    private EmergencyVisits() {}

    public static <T> T during(long workspaceId, long grantId, Supplier<T> request) {
        WorkspaceElevationContext.set(
                workspaceId,
                new EmergencyVisitDTO(grantId, 1L, "Organization", Instant.now().plusSeconds(3600)));
        try {
            return request.get();
        } finally {
            WorkspaceElevationContext.clear();
        }
    }
}
