package de.tum.cit.aet.hephaestus;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;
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
            "hephaestus.git.enabled=true",
            "recording.git.origin=https://gitlab.com/course/queue.git",
            "logging.level.de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabChecks=DEBUG",
            "logging.level.de.tum.cit.aet.hephaestus.context.integrations.gitlab.entities.items.GitLabDiscussionReads=DEBUG",
            "hephaestus.auth.login-providers.gitlab.client-id=course",
            "hephaestus.auth.login-providers.gitlab.client-secret=course-client-secret",
            "hephaestus.workspace.creation-policy=ADMIN_ONLY",
            "hephaestus.integration.gitlab.enabled=true",
            "hephaestus.integration.gitlab.default-server-url=https://gitlab.com",
            "hephaestus.auth.login-providers.gitlab.base-url=https://gitlab.com"
        })
@ActiveProfiles("e2e")
@Import(RecordedGit.class)
class GitLabCourseIntegrationTest {

    private static final ApplicationCourse COURSE = new ApplicationCourse("gitlab", Set.of("gitlab.com"));

    @TempDir
    static Path directory;

    @Autowired
    private RecordedGit git;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) {
        COURSE.configure(registry);
        registry.add("hephaestus.fabric.root", () -> directory.resolve("fabric").toString());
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
    void reviewsTheFailedTestOfTheMergeResultAndCorrectsItsAnswer() throws IOException, InterruptedException {
        COURSE.assertCourseCompletes(
                server, directory, Map.of("COURSE_GIT_HEAD", git.head, "COURSE_GIT_BASE", git.base));
    }
}
