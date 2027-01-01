package de.tum.cit.aet.hephaestus.accounts.privacy;

import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

/** Facts that a single-organization fixture recorded, before the unbound recovery starts. */
final class RecoveryTestManifest {
    private RecoveryTestManifest() {}

    static String owned(ObjectMapper mapper, String content) {
        long owner = OrganizationJobs.requireCurrent().id();
        var manifest = mapper.readTree(content.replace("ORG_ID", Long.toString(owner)));
        for (var fact : manifest.path("facts")) {
            if (fact instanceof ObjectNode object && !object.has("organizationId")) object.put("organizationId", owner);
        }
        return mapper.writeValueAsString(manifest);
    }
}
