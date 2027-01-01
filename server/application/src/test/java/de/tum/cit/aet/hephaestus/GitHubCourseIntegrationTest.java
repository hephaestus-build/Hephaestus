package de.tum.cit.aet.hephaestus;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.List;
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
            "recording.git.origin=https://github.com/course/repo.git",
            "hephaestus.auth.login-providers.github.client-id=course",
            "hephaestus.auth.login-providers.github.client-secret=course-client-secret",
            "hephaestus.workspace.creation-policy=ADMIN_ONLY",
            "hephaestus.integration.github.app.id=1",
            "hephaestus.integration.github.app.installation-url=https://github.com/apps/course/installations/new",
            "hephaestus.integration.github.app.client-id=course",
            "hephaestus.integration.github.app.client-secret=course-client-secret"
        })
@ActiveProfiles("e2e")
@Import(RecordedGit.class)
class GitHubCourseIntegrationTest {

    private static final ApplicationCourse COURSE =
            new ApplicationCourse("github", Set.of("github.com", "api.github.com"));
    private static final String SECRET = "course-webhook-credential-for-an-isolated-test";

    @TempDir
    static Path directory;

    @Autowired
    private RecordedGit git;

    @DynamicPropertySource
    static void configure(DynamicPropertyRegistry registry) throws GeneralSecurityException {
        COURSE.configure(registry);
        registry.add("hephaestus.fabric.root", () -> directory.resolve("fabric").toString());
        var key = KeyPairGenerator.getInstance("RSA").generateKeyPair().getPrivate();
        var pem = "-----BEGIN PRIVATE KEY-----\n" + Base64.getMimeEncoder().encodeToString(key.getEncoded())
                + "\n-----END PRIVATE KEY-----";
        registry.add("hephaestus.integration.github.app.private-key", () -> pem);
        registry.add("hephaestus.integration.github.webhook-secret", () -> SECRET);
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class RecordedGitHub extends ApplicationCourse.Recording {
        RecordedGitHub() {
            super(COURSE);
        }
    }

    @LocalServerPort
    private int server;

    @Test
    void followsAnObjectionFromInstallationToTheAuthorsPrivatePage() throws IOException, InterruptedException {
        COURSE.assertCourseCompletes(
                server,
                directory,
                Map.of(
                        "GITHUB_RECORDING_SECRET",
                        SECRET,
                        "COURSE_GIT_HEAD",
                        git.head,
                        "COURSE_GIT_BASE",
                        git.base,
                        "COURSE_GIT_PUSHES",
                        String.join(",", git.pushes)));
        // The words are in scripts/github-course.ts, which proved that the first comment follows them.
        assertThat(tablesWith("Give me one sentence and no example")).containsExactly("feedback_preference");
        assertThat(tablesWith("make me nervous")).isEmpty();
    }

    /** Every table of the application that holds this text: shared records, traces, exports and saved Cases. */
    private static List<String> tablesWith(String words) {
        var jdbc = COURSE.database();
        return jdbc
                .queryForList(
                        "SELECT quote_ident(schemaname) || '.' || quote_ident(tablename) FROM pg_tables"
                                + " WHERE schemaname NOT IN ('pg_catalog', 'information_schema') ORDER BY 1",
                        String.class)
                .stream()
                .filter(table -> Boolean.TRUE.equals(jdbc.queryForObject(
                        "SELECT EXISTS (SELECT FROM " + table + " one WHERE strpos(one::text, ?) > 0)",
                        Boolean.class,
                        words)))
                .map(table -> table.replaceFirst("^public\\.", ""))
                .toList();
    }
}
