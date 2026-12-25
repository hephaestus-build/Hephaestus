package de.tum.cit.aet.hephaestus.reviews.project;

import de.tum.cit.aet.hephaestus.testconfig.MeetingTransactions;
import de.tum.cit.aet.hephaestus.testconfig.RealAuthIntegrationTest;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.TestPropertySource;

/** A test whose people sign in as developers and pair an editor. Its subclasses share one server. */
@TestPropertySource(properties = "hephaestus.auth.dev-login-enabled=true")
@Import(MeetingTransactions.class)
abstract class AbstractHostSessionIntegrationTest extends RealAuthIntegrationTest {}
