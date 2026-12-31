package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import org.springframework.test.context.TestPropertySource;

/** The application with Outline and Slack offered, started once for the tests that connect them. */
@TestPropertySource(
        properties = {
            "hephaestus.integration.outline.enabled=true",
            "hephaestus.integration.slack.client-id=test-slack-client-id-not-real"
        })
abstract class OfferedToolsIntegrationTest extends AbstractWorkspaceIntegrationTest {}
