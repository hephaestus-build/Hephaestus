package de.tum.cit.aet.hephaestus;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import org.awaitility.Awaitility;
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
            "hephaestus.item-event-ledger.quiet-window=12s",
            "hephaestus.workspace.creation-policy=ADMIN_ONLY",
            "hephaestus.integration.outline.enabled=true",
            "hephaestus.integration.outline.allowed-origins=https://outline.example.test",
            "hephaestus.auth.login-providers.outline.base-url=https://outline.example.test",
            "hephaestus.auth.login-providers.outline.client-id=course",
            "hephaestus.auth.login-providers.outline.client-secret=course-client-secret"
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
        COURSE.assertCourseCompletes(server, directory, Map.of());
        var jdbc = COURSE.database();
        Awaitility.await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> {
            assertThat(jdbc.queryForObject("""
                    SELECT count(*) FROM item_connection
                    WHERE words @@ plainto_tsquery('simple', 'capacity rehearsal')
                    """, Long.class)).isZero();
            assertThat(jdbc.queryForList("""
                    SELECT name FROM item_event WHERE name LIKE 'outline.document.%'
                    ORDER BY occurred_at, recorded_at
                    """, String.class))
                    .containsExactly(
                            "outline.document.updated",
                            "outline.document.published",
                            "outline.document.updated",
                            "outline.document.archived");
            assertThat(jdbc.queryForList("""
                    SELECT state FROM review_occasion WHERE name IN ('outline.document.published','outline.document.updated')
                    ORDER BY occurred_at
                    """, String.class)).containsExactly("STARTED", "WITHHELD", "WITHHELD");
            assertThat(jdbc.queryForList("""
                    SELECT reason FROM review_occasion WHERE name IN ('outline.document.published','outline.document.updated')
                    AND state='WITHHELD'
                    """, String.class)).containsExactly("ITEM_CLOSED", "ITEM_CLOSED");
        });
    }
}
