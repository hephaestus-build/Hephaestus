package de.tum.cit.aet.hephaestus.reviews.runs;

import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditSnapshot;
import de.tum.cit.aet.hephaestus.reviews.requests.WorkspaceReviewScope;
import java.util.List;
import java.util.Map;

record ReviewSnapshot(WorkspaceReviewScope reviewScope, Map<String, List<String>> generatedPaths)
        implements ConfigAuditSnapshot {}
