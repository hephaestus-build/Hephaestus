package de.tum.cit.aet.hephaestus.organizations.workspaces;

import org.springframework.test.context.TestPropertySource;

/** The application of an instance that turned Slack and Outline off. Its tests share one application context. */
@TestPropertySource(
        properties = {"hephaestus.integration.slack.enabled=false", "hephaestus.integration.outline.enabled=false"})
public abstract class AbstractSlackAndOutlineOffIntegrationTest extends AbstractWorkspaceIntegrationTest {}
