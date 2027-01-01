package de.tum.cit.aet.hephaestus;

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
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/** Requires the browser suite's installed Node dependencies and a real workerd executable. */
@Tag("live")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "spring.config.additional-location=classpath:application-test.yml,classpath:application-e2e.yml",
            "hephaestus.background-work.enabled=true",
            "hephaestus.workspace.creation-policy=ADMIN_ONLY",
            "hephaestus.integration.outline.enabled=true",
            "hephaestus.integration.outline.allowed-origins=https://outline.example.test",
            "hephaestus.auth.login-providers.outline.base-url=https://outline.example.test",
            "hephaestus.auth.login-providers.outline.client-id=course",
            "hephaestus.auth.login-providers.outline.client-secret=course-client-secret",
            "HEPHAESTUS_EVIDENCE_BUCKET=evidence",
            "HEPHAESTUS_EVIDENCE_REGION=us-east-1",
            "HEPHAESTUS_EVIDENCE_ACCESS_KEY=stand-in",
            "HEPHAESTUS_EVIDENCE_SECRET_KEY=stand-in"
        })
@ActiveProfiles("e2e")
class OutlineCourseIntegrationTest {
    private static final ApplicationCourse COURSE = new ApplicationCourse("outline", Set.of("outline.example.test"));

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        COURSE.configure(registry);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class RecordedOutline extends ApplicationCourse.Recording {
        RecordedOutline() {
            super(COURSE);
        }
    }

    @LocalServerPort
    private int server;

    @Test
    void followsAnObjectionFromCollectionToTheAuthorsPrivatePage(@TempDir Path directory)
            throws IOException, InterruptedException {
        COURSE.run(server, directory, Map.of());
    }
}
