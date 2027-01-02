package de.tum.cit.aet.hephaestus.reviews.runs.host;

import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import org.springframework.test.context.TestPropertySource;

/** A test whose people sign in as developers and pair an editor. Its subclasses share one server. */
@TestPropertySource(properties = "hephaestus.auth.dev-login-enabled=true")
public abstract class AbstractHostSessionIntegrationTest extends RealAuthIntegrationTest {}
