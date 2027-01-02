package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.core.domain.JavaAccess.Predicates.target;
import static com.tngtech.archunit.core.domain.JavaAccess.Predicates.targetOwner;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.resideInAnyPackage;
import static com.tngtech.archunit.core.domain.properties.HasName.Predicates.name;
import static com.tngtech.archunit.core.domain.properties.HasOwner.Predicates.With.owner;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.slack.api.Slack;
import com.slack.api.methods.AsyncMethodsClient;
import com.slack.api.methods.MethodsClient;
import com.slack.api.util.http.SlackHttpClient;
import de.tum.cit.aet.hephaestus.context.commands.action.ActionAdapter;
import de.tum.cit.aet.hephaestus.context.commands.action.SlackMessageAdapter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle;
import de.tum.cit.aet.hephaestus.context.integrations.slack.commands.messaging.SlackInteractiveReplyAdapter;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.messaging.SlackMessageService;
import org.junit.jupiter.api.Test;

/** Enforces the effect boundary owned by {@code docs/contributor/outbox.mdx#effect-boundary}. */
class SlackWriteBoundaryArchTest extends HephaestusArchitectureTest {
    @Test
    void shouldDeliverDurableSlackWritesOnlyThroughOutboxAdapters() {
        noClasses()
                .that()
                .areNotAssignableTo(ActionAdapter.class)
                .should()
                .accessTargetWhere(
                        target(owner(assignableTo(SlackMessageService.class))).and(target(name("joinPublicChannel"))))
                .because("durable Slack effects need the outbox's idempotency, fence and retry state")
                .check(classes);
    }

    @Test
    void shouldSendThePreparedMessageOnlyFromTheSlackAdapter() {
        noClasses()
                .that()
                .areNotAssignableTo(SlackMessageAdapter.Owner.class)
                .should()
                .accessTargetWhere(
                        target(owner(assignableTo(SlackMessageService.class))).and(target(name("postAdmitted"))))
                .check(classes);
        noClasses()
                .that()
                .areNotAssignableTo(SlackMessageAdapter.class)
                .should()
                .callMethodWhere(target(owner(assignableTo(SlackMessageAdapter.Owner.class)))
                        .and(target(name("confirmAnnouncement")))
                        .or(target(owner(assignableTo(SlackMessageAdapter.Post.class)))
                                .and(target(name("send")))))
                .check(classes);
    }

    @Test
    void shouldCreateSlackClientsOnlyInTheTransport() {
        noClasses()
                .that()
                .doNotHaveFullyQualifiedName(
                        "de.tum.cit.aet.hephaestus.context.integrations.slack.connections.client.SlackTransport")
                .should()
                .accessTargetWhere(targetOwner(assignableTo(Slack.class).or(assignableTo(SlackHttpClient.class)))
                        .and(target(name("<init>").or(name("getInstance")).or(name("buildSlackHttpClient"))))
                        .or(targetOwner(assignableTo(MethodsClient.class).or(assignableTo(AsyncMethodsClient.class)))
                                .and(target(name("<init>")))))
                .because("Slack SDK clients must use the transport that checks admission at the HTTP write boundary")
                .check(classes);
    }

    @Test
    void shouldKeepTheSlackTokenInsideConnections() {
        noClasses()
                .that()
                .resideInAnyPackage(
                        "..hephaestus.mentoring..",
                        "..hephaestus.profile..",
                        "..context.integrations.slack.[access|commands|declaration|entities|privacy|queries|sync]..",
                        "..context.integrations.slack.connections.messaging..")
                .should()
                .dependOnClassesThat(assignableTo(CredentialBundle.class)
                        .or(resideInAnyPackage(
                                "..context.integrations.slack.connections.credential..",
                                "..context.integrations.slack.connections.client..")))
                .because("the caller names a connection, and SlackCalls reads its token for each call")
                .check(classes);
    }

    @Test
    void shouldKeepDirectSlackRepliesInsideTheNamedInteractiveAdapter() {
        noClasses()
                .that()
                .doNotHaveFullyQualifiedName(SlackInteractiveReplyAdapter.class.getName())
                .should()
                .callMethodWhere(target(owner(assignableTo(SlackMessageService.class)))
                        .and(target(name("sendEphemeralForWorkspace")
                                .or(name("sendEphemeralForTeam"))
                                .or(name("publishHomeView")))))
                .because("the direct path is limited to replies to the acting user's own interaction")
                .check(classes);
    }
}
