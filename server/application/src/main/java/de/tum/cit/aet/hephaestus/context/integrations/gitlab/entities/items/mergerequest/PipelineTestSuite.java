package de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.mergerequest;

import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.pullrequest.HeadPipelineDetails;
import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;

/** One suite of the test report of the head pipeline. */
@Embeddable
record PipelineTestSuite(
        @Column(name = "name", nullable = false, columnDefinition = "TEXT")
        String name,

        @Column(name = "total", nullable = false) int total,
        @Column(name = "passed", nullable = false) int passed,
        @Column(name = "failed", nullable = false) int failed,
        @Column(name = "skipped", nullable = false) int skipped,
        @Column(name = "errors", nullable = false) int errors) {

    static PipelineTestSuite of(HeadPipelineDetails.Suite suite) {
        var counts = suite.counts();
        return new PipelineTestSuite(
                suite.name(), counts.total(), counts.passed(), counts.failed(), counts.skipped(), counts.errors());
    }

    HeadPipelineDetails.Suite suite() {
        return new HeadPipelineDetails.Suite(
                name, new HeadPipelineDetails.Counts(total, passed, failed, skipped, errors));
    }
}
