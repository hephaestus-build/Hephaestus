package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.organizations.workspaces.AbstractWorkspaceIntegrationTest;
import org.springframework.test.context.TestPropertySource;

/** The application with Outline and Slack offered, started once for the tests that connect them. */
@TestPropertySource(properties = "hephaestus.integration.outline.enabled=true")
abstract class OfferedToolsIntegrationTest extends AbstractWorkspaceIntegrationTest {}
