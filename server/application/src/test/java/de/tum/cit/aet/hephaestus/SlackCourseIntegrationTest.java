package de.tum.cit.aet.hephaestus;

import static org.mockito.Mockito.doAnswer;

import de.tum.cit.aet.hephaestus.accounts.auth.provider.LoginProviderClientRegistrationRepository;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;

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
                            .tokenUri(COURSE.recordingUrl() + "/api/openid.connect.token")
                            .jwkSetUri(COURSE.recordingUrl() + "/openid/connect/keys")
                            .userInfoUri(COURSE.recordingUrl() + "/api/openid.connect.userInfo")
                            .build();
                })
                .when(registrations)
                .findByRegistrationId("slack");

        COURSE.assertCourseCompletes(server, directory, Map.of());
    }
}
