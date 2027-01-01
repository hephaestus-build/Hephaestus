package de.tum.cit.aet.hephaestus;

import static org.mockito.Mockito.doAnswer;

import de.tum.cit.aet.hephaestus.accounts.auth.provider.IntegrationApp;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProvider.ProviderType;
import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProviderClientRegistrationRepository;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import jakarta.persistence.EntityManager;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.support.TransactionTemplate;

/** Requires the browser suite's installed Node dependencies and a real workerd executable. */
@Tag("live")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.config.additional-location=classpath:application-test.yml,classpath:application-e2e.yml",
            "hephaestus.background-work.enabled=true",
            "hephaestus.workspace.creation-policy=ADMIN_ONLY",
            "hephaestus.integration.slack.enabled=true",
            "hephaestus.auth.login-providers.slack.client-id=course",
            "hephaestus.auth.login-providers.slack.client-secret=course-client-secret",
            "HEPHAESTUS_EVIDENCE_BUCKET=evidence",
            "HEPHAESTUS_EVIDENCE_REGION=us-east-1",
            "HEPHAESTUS_EVIDENCE_ACCESS_KEY=stand-in",
            "HEPHAESTUS_EVIDENCE_SECRET_KEY=stand-in"
        })
@ActiveProfiles("e2e")
class SlackCourseIntegrationTest {
    private static final ApplicationCourse COURSE = new ApplicationCourse("slack", Set.of("slack.com"));

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        COURSE.configure(registry);
        registry.add("hephaestus.integration.slack.api-base-url", COURSE::recordingUrl);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class RecordedSlack extends ApplicationCourse.Recording {
        RecordedSlack() {
            super(COURSE);
        }
    }

    @LocalServerPort
    private int server;

    @Autowired
    private EntityManager entities;

    @Autowired
    private TransactionTemplate transactions;

    @Autowired
    private SystemSecrets secrets;

    @MockitoSpyBean
    private LoginProviderClientRegistrationRepository registrations;

    @Test
    void answersInTheThreadAndInTheMembersPersonalConversation(@TempDir Path directory)
            throws IOException, InterruptedException {
        // Spring's OIDC decoder and user profile client have their own HTTP clients.
        doAnswer(call -> {
                    ClientRegistration login = (ClientRegistration) call.callRealMethod();
                    if (login == null) return null;
                    return ClientRegistration.withClientRegistration(login)
                            .jwkSetUri(COURSE.recordingUrl() + "/openid/connect/keys")
                            .userInfoUri(COURSE.recordingUrl() + "/api/openid.connect.userInfo")
                            .build();
                })
                .when(registrations)
                .findByRegistrationId("slack");

        var key = UUID.randomUUID().toString();
        var app = IntegrationApp.offer(ProviderType.SLACK, "https://slack.com");
        app.setClientId("slack-course");
        app.replaceClientSecret("recording-only", secrets);
        app.configureSigning("A0TURNROLL", key, secrets);
        app.setScopes(
                "chat:write reactions:read reactions:write files:read im:write im:history channels:history groups:history channels:read channels:join groups:read users:read");
        transactions.executeWithoutResult(status -> entities.persist(app));
        COURSE.run(
                server,
                directory,
                Map.of("SLACK_RECORDING_REGISTRATION", app.getId().toString(), "SLACK_RECORDING_SECRET", key));
    }
}
