package de.tum.cit.aet.hephaestus.operations.productfeedback;

import de.tum.cit.aet.hephaestus.context.commands.spi.ProductFeedbackIssueUpdates;
import de.tum.cit.aet.hephaestus.context.commands.spi.ProductFeedbackIssues;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.SilentModeRows;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;

/** Report filing with the real draft run and a test-controlled GitHub destination. */
abstract class AbstractProductFeedbackFilingIntegrationTest extends BaseIntegrationTest {
    @Autowired
    private FilingTestConfiguration filing;

    @Autowired
    protected ProductFeedbackIssues issues;

    @Autowired
    protected ProductFeedbackIssueUpdates updates;

    /** Another class in the database may leave Silent Mode on, which holds every email and every report. */
    @BeforeEach
    void startFiling() {
        filing.capture(true);
        setSilentMode(false);
    }

    @AfterEach
    void stopFiling() {
        filing.capture(false);
        setSilentMode(false);
    }

    protected void setSilentMode(boolean engaged) {
        SilentModeRows.set(fixtureSql, engaged);
    }
}
