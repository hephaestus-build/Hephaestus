package de.tum.cit.aet.hephaestus.operations.productfeedback;

import de.tum.cit.aet.hephaestus.delivery.spi.ProductFeedbackIssueUpdates;
import de.tum.cit.aet.hephaestus.delivery.spi.ProductFeedbackIssues;
import de.tum.cit.aet.hephaestus.operations.settings.InstanceSettingsService;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import de.tum.cit.aet.hephaestus.testconfig.OwnMock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.parallel.ResourceLock;
import org.springframework.beans.factory.annotation.Autowired;

/** Report filing with the real draft run, captured email and a test-controlled GitHub destination. */
@ResourceLock(AbstractProductFeedbackFilingIntegrationTest.DESTINATION)
abstract class AbstractProductFeedbackFilingIntegrationTest extends BaseIntegrationTest {
    /** The lock of the classes that change where reports go. A class that only sends reports takes it to read. */
    static final String DESTINATION = "the destination of product feedback";

    @OwnMock
    protected ProductFeedbackIssues issues;

    @OwnMock
    protected ProductFeedbackIssueUpdates updates;

    @Autowired
    private InstanceSettingsService instanceSettings;

    /** Another class in the database may leave Silent Mode on, which holds every email and every report. */
    @BeforeEach
    @AfterEach
    void turnOffSilentMode() {
        setSilentMode(false);
    }

    protected void setSilentMode(boolean engaged) {
        var current = instanceSettings.get();
        if (current.isSilentModeEngaged() != engaged) {
            instanceSettings.updateSilentMode(
                    engaged,
                    engaged ? "product feedback test" : null,
                    null,
                    EntityTagPrecondition.parse("\"" + current.getVersion() + "\""));
        }
    }
}
