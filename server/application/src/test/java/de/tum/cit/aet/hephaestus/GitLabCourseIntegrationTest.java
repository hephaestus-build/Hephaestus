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
            "logging.level.de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabChecks=DEBUG",
            "logging.level.de.tum.cit.aet.hephaestus.work.integrations.gitlab.GitLabDiscussionReads=DEBUG",
            "hephaestus.auth.login-providers.gitlab.client-id=course",
            "hephaestus.auth.login-providers.gitlab.client-secret=course-client-secret",
            "hephaestus.workspace.creation-policy=ADMIN_ONLY",
            "hephaestus.integration.gitlab.enabled=true",
            "hephaestus.integration.gitlab.default-server-url=https://gitlab.com",
            "hephaestus.auth.login-providers.gitlab.base-url=https://gitlab.com"
        })
@ActiveProfiles("e2e")
class GitLabCourseIntegrationTest {

    private static final ApplicationCourse COURSE = new ApplicationCourse("gitlab", Set.of("gitlab.com"));

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        COURSE.configure(registry);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class RecordedGitLab extends ApplicationCourse.Recording {
        RecordedGitLab() {
            super(COURSE);
        }
    }

    @LocalServerPort
    private int server;

    @Test
    void reviewsTheFailedTestOfTheMergeResultAndCorrectsItsAnswer(@TempDir Path directory)
            throws IOException, InterruptedException {
        COURSE.assertCourseCompletes(server, directory, Map.of());
    }
}
