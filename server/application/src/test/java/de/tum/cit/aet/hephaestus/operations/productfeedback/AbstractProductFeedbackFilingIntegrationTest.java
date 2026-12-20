package de.tum.cit.aet.hephaestus.operations.productfeedback;

import de.tum.cit.aet.hephaestus.aimodels.agent.productfeedback.DraftReportRunFixture;
import de.tum.cit.aet.hephaestus.core.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.delivery.notification.email.CapturingMailTestConfiguration;
import de.tum.cit.aet.hephaestus.integration.scm.spi.ProductFeedbackIssueUpdates;
import de.tum.cit.aet.hephaestus.integration.scm.spi.ProductFeedbackIssues;
import de.tum.cit.aet.hephaestus.operations.core.settings.InstanceSettingsService;
import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

/** Report filing with the real draft run, captured email and a test-controlled GitHub destination. */
@Import({CapturingMailTestConfiguration.class, DraftReportRunFixture.class})
@TestPropertySource(properties = "hephaestus.email.from=noreply@hephaestus.test")
abstract class AbstractProductFeedbackFilingIntegrationTest extends BaseIntegrationTest {
    // One adapter implements both interfaces. Replace both so no call can reach the provider.
    @MockitoBean
    protected ProductFeedbackIssues issues;

    @MockitoBean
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
