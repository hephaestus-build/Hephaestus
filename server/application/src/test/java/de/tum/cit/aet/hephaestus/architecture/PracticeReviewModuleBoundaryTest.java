package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static de.tum.cit.aet.hephaestus.architecture.ArchitectureTestConstants.BASE_PACKAGE;
import static de.tum.cit.aet.hephaestus.architecture.HephaestusArchitectureTest.classes;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

@Tag("architecture")
class PracticeReviewModuleBoundaryTest {
    @Test
    void shouldKeepDomainAndProviderTypesOutOfCoreProducts() {
        noClasses()
                .that()
                .resideInAnyPackage(
                        BASE_PACKAGE + ".[accounts.core|core|operations.core]..",
                        BASE_PACKAGE
                                + ".[work.workspace..|workspaces|workspaces.adapter..|workspaces.audit..|workspaces.authorization..|workspaces.context..|workspaces.dto..|workspaces.events..|workspaces.exception..|workspaces.mcp..|workspaces.metrics..|workspaces.onboarding..|workspaces.settings..|workspaces.spi..|workspaces.validation..]",
                        BASE_PACKAGE
                                + ".[agentruns.practices|calibration.practices|delivery.practices|mentor.practices|operations.practices|practices|reviews.practices|workspaces.practices]..",
                        BASE_PACKAGE
                                + ".[agentruns|agentruns.adapter..|agentruns.attempt..|agentruns.catalog..|agentruns.config..|agentruns.context..|agentruns.conversation..|agentruns.gateway..|agentruns.job..|agentruns.metrics..|agentruns.practice..|agentruns.proxy..|agentruns.run..|agentruns.runtime..|agentruns.sandbox..|agentruns.task..|agentruns.usage..|aimodels..|mentor.agent..|reviews.agent..|work.agent..]",
                        BASE_PACKAGE + ".work.evidence..",
                        BASE_PACKAGE + ".[mentor.conversation|operations.conversation]..",
                        BASE_PACKAGE
                                + ".[agentruns.integration.core|connections.integration.core|delivery.integration.core|integration.core|reviews.integration.core|work.integration.core|workspaces.integration.core]..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(
                        "[..integration.scm..|de.tum.cit.aet.hephaestus.connections.scm..|de.tum.cit.aet.hephaestus.delivery.scm..|de.tum.cit.aet.hephaestus.mentor.scm..|de.tum.cit.aet.hephaestus.reviews.scm..|de.tum.cit.aet.hephaestus.work.scm..|de.tum.cit.aet.hephaestus.workspaces.scm..]",
                        "[..work.integration.chat..|de.tum.cit.aet.hephaestus.work.chat..]",
                        "[..work.integration.docs..|de.tum.cit.aet.hephaestus.work.docs..]",
                        "[..integration.slack..|de.tum.cit.aet.hephaestus.connections.slack..|de.tum.cit.aet.hephaestus.mentor.slack..|de.tum.cit.aet.hephaestus.work.slack..]",
                        "[..integration.outline..|de.tum.cit.aet.hephaestus.connections.outline..|de.tum.cit.aet.hephaestus.mentor.outline..|de.tum.cit.aet.hephaestus.reviews.outline..|de.tum.cit.aet.hephaestus.work.outline..]",
                        "[..integration.apollon..|de.tum.cit.aet.hephaestus.work.apollon..]",
                        "[..integration.figma..|de.tum.cit.aet.hephaestus.connections.figma..|de.tum.cit.aet.hephaestus.work.figma..]",
                        "..integration.submission..")
                .because("domain adapters resolve provider identity and evidence through neutral ports")
                .check(classes);
    }

    @Test
    void shouldKeepSharedReviewPortsFreeOfPersistenceAndOrchestration() {
        noClasses()
                .that()
                .resideInAPackage(
                        BASE_PACKAGE
                                + ".[agentruns.practices.spi|delivery.practices.spi|mentor.practices.spi|practices.spi|reviews.practices.spi|workspaces.practices.spi]..")
                .and()
                .haveSimpleNameNotEndingWith("package-info")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage(
                        "jakarta.persistence..",
                        "org.springframework..",
                        BASE_PACKAGE
                                + ".[agentruns|agentruns.adapter..|agentruns.attempt..|agentruns.catalog..|agentruns.config..|agentruns.context..|agentruns.conversation..|agentruns.gateway..|agentruns.job..|agentruns.metrics..|agentruns.practice..|agentruns.proxy..|agentruns.run..|agentruns.runtime..|agentruns.sandbox..|agentruns.task..|agentruns.usage..|aimodels..|mentor.agent..|reviews.agent..|work.agent..]")
                .check(classes);
    }

    @Test
    void shouldKeepAdmissionAndFeedbackTextIndependentOfAgentJobs() {
        noClasses()
                .that()
                .resideInAnyPackage(
                        BASE_PACKAGE + ".reviews.review.admission..",
                        BASE_PACKAGE + ".mentor.feedback.text..")
                .should()
                .dependOnClassesThat()
                .resideInAPackage(
                        BASE_PACKAGE
                                + ".[agentruns|agentruns.adapter..|agentruns.attempt..|agentruns.catalog..|agentruns.config..|agentruns.context..|agentruns.conversation..|agentruns.gateway..|agentruns.job..|agentruns.metrics..|agentruns.practice..|agentruns.proxy..|agentruns.run..|agentruns.runtime..|agentruns.sandbox..|agentruns.task..|agentruns.usage..|aimodels..|mentor.agent..|reviews.agent..|work.agent..]")
                .because(
                        "the runtime supplies evidence and owns the attempt, while practices decides what a result means")
                .check(classes);
    }

    @Test
    void shouldKeepProductProofIndependentOfRetainedJobs() {
        noClasses()
                .that()
                .haveNameMatching(".*\\.(Result|Feedback)")
                .should()
                .dependOnClassesThat()
                .resideInAPackage(
                        BASE_PACKAGE
                                + ".[agentruns|agentruns.adapter..|agentruns.attempt..|agentruns.catalog..|agentruns.config..|agentruns.context..|agentruns.conversation..|agentruns.gateway..|agentruns.job..|agentruns.metrics..|agentruns.practice..|agentruns.proxy..|agentruns.run..|agentruns.runtime..|agentruns.sandbox..|agentruns.task..|agentruns.usage..|aimodels..|mentor.agent..|reviews.agent..|work.agent..]")
                .because("results and feedback retain their review after runtime jobs expire")
                .check(classes);
    }
}
