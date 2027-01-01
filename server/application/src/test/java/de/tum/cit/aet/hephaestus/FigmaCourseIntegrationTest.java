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
            "hephaestus.auth.login-providers.figma.base-url=https://www.figma.com",
            "hephaestus.auth.login-providers.figma.client-id=course",
            "hephaestus.auth.login-providers.figma.client-secret=course-client-secret"
        })
@ActiveProfiles("e2e")
class FigmaCourseIntegrationTest {
    private static final ApplicationCourse COURSE =
            new ApplicationCourse("figma", Set.of("www.figma.com", "api.figma.com", "images.figma.com"));

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        COURSE.configure(registry);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class RecordedFigma extends ApplicationCourse.Recording {
        RecordedFigma() {
            super(COURSE);
        }
    }

    @LocalServerPort
    private int server;

    @Test
    void reviewsAFrameAndCorrectsTheFeedbackInItsThread(@TempDir Path directory)
            throws IOException, InterruptedException {
        COURSE.assertCourseCompletes(server, directory, Map.of());
    }
}
