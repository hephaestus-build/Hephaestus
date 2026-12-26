package de.tum.cit.aet.hephaestus.reviews.review;

import de.tum.cit.aet.hephaestus.accounts.audit.spi.ConfigAuditSnapshot;
import de.tum.cit.aet.hephaestus.workspaces.settings.WorkspaceReviewScope;
import java.util.List;
import java.util.Map;

record ReviewSnapshot(WorkspaceReviewScope reviewScope, Map<String, List<String>> generatedPaths)
        implements ConfigAuditSnapshot {}
