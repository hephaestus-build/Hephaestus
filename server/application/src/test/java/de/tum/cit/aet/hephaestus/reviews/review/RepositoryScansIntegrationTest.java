package de.tum.cit.aet.hephaestus.reviews.review;

import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Tag;

/**
 * CI assigns a top-level class to one JVM. Keep the scans together so they share the gateway and
 * model server. The test profile disables background dispatch, so the fixture drives each scan explicitly.
 */
@Tag("integration")
class RepositoryScansIntegrationTest {

    @Nested
    class Scans extends ScanEndToEndIntegrationTest {}

    @Nested
    class RepositoryHistory extends RepositoryReviewHistoryIntegrationTest {}

    @Nested
    class SetupHistory extends SetupReviewHistoryIntegrationTest {}

    @Nested
    class SetupRequests extends SetupReviewRequestsIntegrationTest {}
}
