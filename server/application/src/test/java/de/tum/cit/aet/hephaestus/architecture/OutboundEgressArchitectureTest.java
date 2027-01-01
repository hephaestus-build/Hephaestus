package de.tum.cit.aet.hephaestus.architecture;

import static com.tngtech.archunit.base.DescribedPredicate.describe;
import static com.tngtech.archunit.core.domain.JavaAccess.Predicates.target;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.assignableTo;
import static com.tngtech.archunit.core.domain.JavaClass.Predicates.type;
import static com.tngtech.archunit.core.domain.properties.HasName.Predicates.name;
import static com.tngtech.archunit.core.domain.properties.HasOwner.Predicates.With.owner;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.base.DescribedPredicate;
import com.tngtech.archunit.core.domain.AccessTarget;
import com.tngtech.archunit.core.domain.JavaAccess;
import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaConstructor;
import com.tngtech.archunit.core.domain.JavaMethodCall;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.lang.ArchRule;
import de.tum.cit.aet.hephaestus.actions.action.ActionAdapter;
import de.tum.cit.aet.hephaestus.actions.action.ActionExecutor;
import de.tum.cit.aet.hephaestus.actions.egress.OutboundEgressGuard;
import de.tum.cit.aet.hephaestus.actions.notification.email.EmailAdapter;
import de.tum.cit.aet.hephaestus.actions.scm.feedback.GraphQlWrite;
import de.tum.cit.aet.hephaestus.actions.spi.InlineCommentWriter;
import de.tum.cit.aet.hephaestus.actions.spi.OutboundEgressGateway;
import de.tum.cit.aet.hephaestus.actions.spi.ScmCommentReplySink;
import de.tum.cit.aet.hephaestus.actions.spi.SummaryCommentWriter;
import de.tum.cit.aet.hephaestus.actions.spi.ThreadResolutionWriter;
import de.tum.cit.aet.hephaestus.connections.contract.ProviderWriteGuard;
import de.tum.cit.aet.hephaestus.connections.integrations.Requests;
import de.tum.cit.aet.hephaestus.connections.integrations.github.GitHubCalls;
import de.tum.cit.aet.hephaestus.connections.integrations.github.client.GitHubAppCalls;
import de.tum.cit.aet.hephaestus.connections.integrations.github.client.GitHubUserTokens;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.GitLabCalls;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.credential.GitLabTokenRotationClient;
import de.tum.cit.aet.hephaestus.connections.integrations.gitlab.webhook.GitLabWebhookClient;
import de.tum.cit.aet.hephaestus.mentoring.integrations.slack.messaging.SlackMessageService;
import de.tum.cit.aet.hephaestus.platform.provider.EgressExempt;
import jakarta.mail.Transport;
import java.net.HttpURLConnection;
import java.time.Duration;
import java.util.Set;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.springframework.graphql.client.GraphQlClientInterceptor;
import org.springframework.graphql.client.HttpGraphQlClient;
import org.springframework.graphql.client.RSocketGraphQlClient;
import org.springframework.graphql.client.WebSocketGraphQlClient;
import org.springframework.http.HttpMethod;
import org.springframework.mail.MailSender;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestTemplate;
import org.springframework.web.reactive.function.client.WebClient;

class OutboundEgressArchitectureTest extends HephaestusArchitectureTest {

    /** Package-private, so named here by its fully qualified name. */
    private static final String GITLAB_NOTES_API =
            "de.tum.cit.aet.hephaestus.actions.integrations.gitlab.feedback.GitLabNotesApi";

    /** Package-private, like the notes API. */
    private static final String PRODUCT_FEEDBACK_API =
            "de.tum.cit.aet.hephaestus.actions.integrations.github.productfeedback.GitHubProductFeedbackApi";

    private static final DescribedPredicate<JavaMethodCall> ASKS = DescribedPredicate.describe(
            "ask the writer's guard",
            call -> call.getTargetOwner().isAssignableTo(ProviderWriteGuard.class)
                    && call.getName().equals("requireAllowed"));

    /** A client of a provider writes for others. It asks the writer's guard, and the writer is the gateway. */
    private static final DescribedPredicate<JavaClass> ASKS_THE_WRITER = DescribedPredicate.describe(
            "ask the writer's guard",
            candidate -> candidate.getMethodCallsFromSelf().stream().anyMatch(ASKS));

    /**
     * The classes that may build a GraphQL client. Each is named, because a class that asks the guard for a REST write
     * could send a mutation over a GraphQL client of its own unasked. Both are package-private.
     */
    private static final Set<String> GRAPHQL_CLIENTS = Set.of(
            "de.tum.cit.aet.hephaestus.connections.integrations.github.client.GitHubGraphQlClients",
            "de.tum.cit.aet.hephaestus.connections.integrations.gitlab.client.GitLabGraphQl");

    private static final DescribedPredicate<JavaClass> BUILDS_GRAPHQL_CLIENTS = DescribedPredicate.describe(
            "be a GraphQL client of a provider that asks the writer's guard",
            candidate -> GRAPHQL_CLIENTS.contains(candidate.getName()) && ASKS_THE_WRITER.test(candidate));

    private static final Set<String> REST_WRITES = Set.of("post", "put", "patch", "delete", "method");

    /** The method that writes must ask itself, so that a second method of the same client cannot write unasked. */
    private static final DescribedPredicate<JavaMethodCall> WRITES_UNASKED = DescribedPredicate.describe(
            "write over REST in a method that does not ask the writer's guard",
            call -> call.getTargetOwner().isAssignableTo(WebClient.class)
                    && REST_WRITES.contains(call.getName())
                    && call.getOrigin().getMethodCallsFromSelf().stream().noneMatch(ASKS));

    @Test
    void shouldDeclareEveryScmWriterAsGateway() {
        ArchRule rule = classes()
                .that()
                .areAssignableTo(SummaryCommentWriter.class)
                .or()
                .areAssignableTo(InlineCommentWriter.class)
                .or()
                .areAssignableTo(ScmCommentReplySink.class)
                .or()
                .areAssignableTo(ThreadResolutionWriter.class)
                .and()
                .areNotInterfaces()
                .should()
                .beAnnotatedWith(OutboundEgressGateway.class)
                .because("every SCM feedback writer must be inventoried as an enforced egress gateway");

        rule.check(classes);
    }

    @Test
    void shouldRequireEveryGatewayToConsultSharedGuard() {
        ArchRule rule = classes()
                .that()
                .areAnnotatedWith(OutboundEgressGateway.class)
                .and()
                .areNotInterfaces()
                .should()
                .callMethod(OutboundEgressGuard.class, "requireDeliveryAllowed", String.class)
                // The same fail-closed decision, for a gateway that defers a write instead of throwing.
                .orShould()
                .callMethod(OutboundEgressGuard.class, "deliveryAllowed", String.class)
                .because("a declared gateway without the shared fail-closed guard can bypass Silent Mode");

        rule.check(classes);
    }

    @Test
    void shouldRestrictGatewaysToDeclaredClientSurfaces() {
        ArchRule rule = classes()
                .that()
                .areAnnotatedWith(OutboundEgressGateway.class)
                .should()
                .beAssignableTo(SummaryCommentWriter.class)
                .orShould()
                .beAssignableTo(InlineCommentWriter.class)
                .orShould()
                .beAssignableTo(ScmCommentReplySink.class)
                .orShould()
                .beAssignableTo(ThreadResolutionWriter.class)
                // The REST exchange that GitLab's line note and thread resolution writers share; it holds every write.
                .orShould()
                .haveFullyQualifiedName(GITLAB_NOTES_API)
                // The App transport that files product feedback; it defers a write that the guard refuses.
                .orShould()
                .haveFullyQualifiedName(PRODUCT_FEEDBACK_API)
                // The calls of the declared actions in each tool. Package-private, so named by their full names.
                .orShould()
                .haveFullyQualifiedName("de.tum.cit.aet.hephaestus.actions.integrations.github.GitHubReviewThreadCalls")
                .orShould()
                .haveFullyQualifiedName("de.tum.cit.aet.hephaestus.actions.integrations.gitlab.GitLabThreadCalls")
                .orShould()
                .haveFullyQualifiedName("de.tum.cit.aet.hephaestus.actions.integrations.outline.OutlineCommentCalls")
                .orShould()
                .haveFullyQualifiedName(SlackMessageService.class.getName())
                .orShould()
                .haveFullyQualifiedName(EmailAdapter.class.getName())
                .because(
                        "gateway status is limited to the reviewed SPI, GitLab notes, product feedback, declared action, Slack and email client surfaces");

        rule.check(classes);
    }

    @Test
    void shouldCarryOutEveryActionThroughTheOneExecutor() {
        noClasses()
                .that()
                .doNotHaveFullyQualifiedName(ActionExecutor.class.getName())
                .should()
                .callMethodWhere(
                        target(owner(assignableTo(ActionAdapter.class))).and(target(name("execute"))))
                .because("an action carried out outside the executor has no lease, no fence and no recorded outcome")
                .check(classes);
    }

    private static final ArchRule ONLY_EMAIL_ADAPTER_SENDS = noClasses()
            .that()
            .doNotHaveFullyQualifiedName(EmailAdapter.class.getName())
            .should()
            .callMethodWhere(target(owner(assignableTo(MailSender.class).or(assignableTo(Transport.class))))
                    .and(target(name("send").or(name("sendMessage")))))
            .because("SMTP sends must pass through the email adapter's write fence");

    @Test
    void shouldRejectASecondMailSenderEvenInADeclaredGateway() {
        var imported = new ClassFileImporter().importClasses(OtherMailGateway.class);

        assertThat(ONLY_EMAIL_ADAPTER_SENDS
                        .evaluate(imported)
                        .getFailureReport()
                        .getDetails())
                .singleElement()
                .asString()
                .contains(OtherMailGateway.class.getSimpleName());
    }

    @OutboundEgressGateway
    private record OtherMailGateway(MailSender sender, SimpleMailMessage message) implements Runnable {
        @Override
        public void run() {
            sender.send(message);
        }
    }

    @Test
    void shouldKeepSmtpWritesInsideDeclaredGateway() {
        ONLY_EMAIL_ADAPTER_SENDS.check(classes);

        noClasses()
                .that()
                .resideOutsideOfPackage("..actions.notification.email..")
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage("org.springframework.mail..", "jakarta.mail..")
                .because(
                        "the notification.email package is the only home of the mail API; everything else hands it an EmailMessage")
                .check(classes);
    }

    @Test
    void shouldRestrictExemptionsToReviewedControlPlanePackages() {
        ArchRule rule = classes()
                .that()
                .areAnnotatedWith(EgressExempt.class)
                .should()
                .resideInAnyPackage(
                        "..connections.integrations.github.credential..",
                        "..connections.integrations.github.webhook..",
                        "..work.integrations.github.app..",
                        "..connections.integrations.slack..")
                .orShould()
                .haveFullyQualifiedName(GitHubUserTokens.class.getName())
                .orShould()
                .haveFullyQualifiedName(GitHubAppCalls.class.getName())
                .orShould()
                .haveFullyQualifiedName(GitLabWebhookClient.class.getName())
                .orShould()
                .haveFullyQualifiedName(GitLabTokenRotationClient.class.getName())
                .because("delivery writers must not self-exempt outside the declared control-plane allowlist");

        rule.check(classes);
    }

    @Test
    void shouldKeepSlackSdkWritesInsideDeclaredGateway() {
        ArchRule rule = noClasses()
                .that()
                .areNotAnnotatedWith(OutboundEgressGateway.class)
                .and()
                .areNotAnnotatedWith(EgressExempt.class)
                .and()
                .areNotInterfaces()
                .should()
                .dependOnClassesThat()
                .resideInAnyPackage("com.slack.api.methods..")
                .because(
                        "Slack SDK access must stay behind Silent Mode unless a writer declares a reviewed control-plane exemption");

        rule.check(classes);
    }

    @Test
    @SuppressWarnings("removal") // The rule must keep naming the deprecated class.
    void shouldKeepScmRestWritesInsideGatewaysOrExemptions() {
        noClasses()
                .that()
                .resideInAnyPackage("..scm..", "..integrations.github..", "..integrations.gitlab..")
                .and()
                .areNotAnnotatedWith(OutboundEgressGateway.class)
                .and()
                .areNotAnnotatedWith(EgressExempt.class)
                .should()
                .callMethodWhere(WRITES_UNASKED)
                .because(
                        "SCM REST writes must use a declared delivery gateway, a control-plane exemption or a client that asks the writer")
                .check(classes);

        noClasses()
                .that()
                .resideInAnyPackage("..scm..", "..integrations.github..", "..integrations.gitlab..")
                .and()
                .areNotAnnotatedWith(OutboundEgressGateway.class)
                .and()
                .areNotAnnotatedWith(EgressExempt.class)
                .should()
                .dependOnClassesThat()
                .areAssignableTo(RestClient.class)
                .because("SCM REST access must use the inventoried WebClient surface")
                .check(classes);

        noClasses()
                .that()
                .resideInAnyPackage("..scm..", "..integrations.github..", "..integrations.gitlab..")
                .and()
                .areNotAnnotatedWith(OutboundEgressGateway.class)
                .and()
                .areNotAnnotatedWith(EgressExempt.class)
                .should()
                .dependOnClassesThat()
                .areAssignableTo(RestTemplate.class)
                .because("SCM REST access must not introduce an unreviewed legacy transport")
                .check(classes);
    }

    private static final DescribedPredicate<JavaAccess<?>> TAKES_A_WRITING_GRAPHQL_CLIENT = DescribedPredicate.describe(
            "take the GraphQL client of a provider that can write",
            access -> (access.getTargetOwner().isAssignableTo(GitLabCalls.Access.class)
                            || access.getTargetOwner().isAssignableTo(GitHubCalls.Access.class))
                    && access.getTarget() instanceof AccessTarget.CodeUnitAccessTarget method
                    && method.getName().equals("graphQl")
                    && method.getRawParameterTypes().stream()
                            .anyMatch(type -> type.isEquivalentTo(ProviderWriteGuard.class)));

    /**
     * The client of a provider asks the guard that the caller hands over, so the caller must be one that owns the
     * answer. The access of the client itself only hands the guard on.
     */
    private static final ArchRule ONLY_WRITERS_WRITE_TO_A_PROVIDER = noClasses()
            .that()
            .areNotAnnotatedWith(OutboundEgressGateway.class)
            .and()
            .areNotAnnotatedWith(EgressExempt.class)
            .and()
            .areNotAssignableTo(GitHubCalls.Access.class)
            .and()
            .doNotHaveFullyQualifiedName(Requests.WritePermit.class.getName())
            .should()
            .callMethodWhere(target(owner(assignableTo(Requests.RestWrite.class)
                            .or(assignableTo(GitHubCalls.Rest.class))
                            .or(assignableTo(GitHubAppCalls.class))))
                    .and(target(name("send"))))
            .because(
                    "a write to GitLab or GitHub is feedback of a declared gateway or a reviewed control-plane exemption");

    @Test
    void shouldWriteToAProviderOnlyFromAFeedbackWriter() {
        ONLY_WRITERS_WRITE_TO_A_PROVIDER.check(classes);
    }

    @Test
    void shouldSeeAClassThatWritesToAProviderWithAGuardOfItsOwn() {
        var imported = new ClassFileImporter()
                .importClasses(
                        WritesToGitLab.class, WritesToGitHub.class, WritesAsTheGitHubApp.class, ReadsGitLab.class);

        assertThat(ONLY_WRITERS_WRITE_TO_A_PROVIDER
                        .evaluate(imported)
                        .getFailureReport()
                        .getDetails())
                .hasSize(3)
                .anyMatch(found -> found.contains(WritesAsTheGitHubApp.class.getSimpleName()))
                .anyMatch(found -> found.contains(WritesToGitLab.class.getSimpleName()))
                .anyMatch(found -> found.contains(WritesToGitHub.class.getSimpleName()));
    }

    private record WritesToGitLab(GitLabCalls.Access gitlab) implements Runnable {
        @Override
        public void run() {
            gitlab.send(
                    Duration.ofSeconds(1), operation -> {}, "note", HttpMethod.POST, null, String.class, "/projects");
        }
    }

    private record WritesToGitHub(GitHubCalls.Rest github) implements Runnable {
        @Override
        public void run() {
            github.send(Duration.ofSeconds(1), operation -> {}, "issue", HttpMethod.POST, "", String.class, "/repos");
        }
    }

    private record WritesAsTheGitHubApp(GitHubAppCalls github) implements Runnable {
        @Override
        public void run() {
            github.send(Duration.ofSeconds(1), HttpMethod.DELETE, String.class, "/app/installations/1");
        }
    }

    private record ReadsGitLab(GitLabCalls.Access gitlab) implements Runnable {
        @Override
        public void run() {
            gitlab.read(Duration.ofSeconds(1), String.class, "/projects");
        }
    }

    @Test
    void shouldNotTakeAClassForAClientThatAsksBecauseItHoldsAGuard() {
        var imported = new ClassFileImporter().importClasses(AsksTheGuard.class, OnlyHoldsTheGuard.class);

        assertThat(ASKS_THE_WRITER.test(imported.get(AsksTheGuard.class))).isTrue();
        assertThat(ASKS_THE_WRITER.test(imported.get(OnlyHoldsTheGuard.class))).isFalse();
    }

    @Test
    void shouldNotLetAClassBuildAGraphQlClientBecauseItAsksTheGuard() {
        var asks = new ClassFileImporter().importClass(AsksTheGuard.class);

        assertThat(BUILDS_GRAPHQL_CLIENTS.test(asks)).isFalse();
    }

    @Test
    void shouldSeeAMethodThatWritesUnaskedBesideOneThatAsks() {
        var client = new ClassFileImporter().importClass(WritesTwice.class);

        assertThat(client.getMethodCallsFromSelf().stream().filter(WRITES_UNASKED))
                .extracting(call -> call.getOrigin().getName())
                .containsExactly("unasked");
    }

    record WritesTwice(WebClient http, ProviderWriteGuard guard) {
        WebClient.RequestBodyUriSpec asked() {
            guard.requireAllowed("operation");
            return http.post();
        }

        WebClient.RequestBodyUriSpec unasked() {
            return http.method(HttpMethod.POST);
        }
    }

    private record AsksTheGuard(ProviderWriteGuard guard) implements Runnable {
        @Override
        public void run() {
            guard.requireAllowed("operation");
        }
    }

    private record OnlyHoldsTheGuard(ProviderWriteGuard guard) {}

    @Test
    void shouldBuildAGraphQlClientOnlyWhereTheWriteGuardIsAsked() {
        noClasses()
                .that(DescribedPredicate.not(BUILDS_GRAPHQL_CLIENTS))
                .should()
                .callMethod(HttpGraphQlClient.class, "builder")
                .orShould()
                .callMethod(HttpGraphQlClient.class, "builder", WebClient.class)
                .orShould()
                .callMethod(HttpGraphQlClient.class, "builder", WebClient.Builder.class)
                .orShould()
                .callMethod(HttpGraphQlClient.class, "create", WebClient.class)
                .because(
                        "the GraphQL client of a provider recognizes a mutation and asks the write guard before it leaves")
                .check(classes);

        noClasses()
                .that()
                .resideInAnyPackage("..scm..", "..integrations.github..", "..integrations.gitlab..")
                .should()
                .dependOnClassesThat()
                .areAssignableTo(WebSocketGraphQlClient.class)
                .orShould()
                .dependOnClassesThat()
                .areAssignableTo(RSocketGraphQlClient.class)
                .because("alternate GraphQL transports are outside the audited egress boundary")
                .check(classes);

        noClasses()
                .that(DescribedPredicate.not(BUILDS_GRAPHQL_CLIENTS))
                .should()
                .callMethod(HttpGraphQlClient.class, "mutate")
                .orShould()
                .callMethod(HttpGraphQlClient.Builder.class, "webClient", Consumer.class)
                .because("only the client that asks the writer may derive or customize another one")
                .check(classes);

        noClasses()
                .that(DescribedPredicate.not(BUILDS_GRAPHQL_CLIENTS))
                .should()
                .callMethod(HttpGraphQlClient.Builder.class, "interceptor", GraphQlClientInterceptor[].class)
                .orShould()
                .callMethod(HttpGraphQlClient.Builder.class, "interceptors", Consumer.class)
                .because("only the client that asks the writer may configure the GraphQL interceptor chain")
                .check(classes);

        noClasses()
                .that()
                .areNotAnnotatedWith(OutboundEgressGateway.class)
                .should()
                .callMethodWhere(TAKES_A_WRITING_GRAPHQL_CLIENT)
                .because("only a declared delivery gateway may take a client that can send a mutation")
                .check(classes);

        classes()
                .that(new DescribedPredicate<>("take a client that can send a mutation") {
                    @Override
                    public boolean test(JavaClass type) {
                        return type.getMethodCallsFromSelf().stream().anyMatch(TAKES_A_WRITING_GRAPHQL_CLIENT);
                    }
                })
                .and()
                // It holds its own write as ProductFeedbackIssues.Held, which carries no feedback about a person's
                // work.
                .doNotHaveFullyQualifiedName(PRODUCT_FEEDBACK_API)
                .should()
                .callMethodWhere(target(owner(type(GraphQlWrite.class))).and(target(name("send"))))
                .because("a refused write must reach its record as held, not as a failed transport")
                .check(classes);
    }

    private static final Set<String> STATIC_CONSTRUCTORS = Set.of("builder", "create");

    @Test
    void shouldBuildEveryHttpClientFromAnInjectedSpringBuilder() {
        // Accesses, not calls: a method reference such as RestClient::create builds the same client.
        noClasses()
                .should()
                .accessTargetWhere(describe(
                        "WebClient or RestClient built without the injected builder",
                        (JavaAccess<?> access) -> STATIC_CONSTRUCTORS.contains(access.getName())
                                && (access.getTargetOwner().isEquivalentTo(WebClient.class)
                                        || access.getTargetOwner().isEquivalentTo(RestClient.class))))
                .because("a client built from the static builder misses the application's codecs and observation")
                .check(classes);
    }

    @Test
    @SuppressWarnings("removal") // The rule must keep naming the deprecated class.
    void shouldBuildEveryRestTemplateFromTheInjectedBuilder() {
        noClasses()
                .should()
                .accessTargetWhere(describe(
                        "a RestTemplate constructor",
                        (JavaAccess<?> access) -> access.getTargetOwner().isEquivalentTo(RestTemplate.class)
                                && access.getName().equals(JavaConstructor.CONSTRUCTOR_NAME)))
                .because("a RestTemplate created directly misses the application's converters and observation")
                .check(classes);
    }

    @Test
    void shouldReachHttpOnlyThroughSpringClients() {
        noClasses()
                .should()
                .dependOnClassesThat()
                .resideInAPackage("java.net.http..")
                .orShould()
                .dependOnClassesThat()
                .areAssignableTo(HttpURLConnection.class)
                .because("java.net requests bypass the application's codecs, observation and customizers")
                .check(classes);
    }
}
