package de.tum.cit.aet.hephaestus.work.submission;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import de.tum.cit.aet.hephaestus.platform.logging.StructuredLogKeys;
import de.tum.cit.aet.hephaestus.testconfig.AuditedRequestCheck;
import de.tum.cit.aet.hephaestus.testconfig.WorkspaceTestFixtures;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.Membership.WorkspaceRole;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceRepository;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.reactive.server.WebTestClient;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Each change of a default project end records a privacy fact in its transaction, so a restore of an older backup sets
 * it again. The log line after the commit carries the whole fact and its entry ID, for a recovery without the journal
 * bucket.
 */
class TeamWorkRetentionJournalIntegrationTest extends AbstractWorkspaceIntegrationTest {

    private static final String ROUTE = "/workspaces/{slug}/admin/team-work/retention";

    @Autowired
    private WebTestClient client;

    @Autowired
    private JdbcTemplate jdbc;

    @Autowired
    private WorkspaceRepository workspaces;

    @Autowired
    private ObjectMapper mapper;

    private final ListAppender<ILoggingEvent> logged = new ListAppender<>();

    private Workspace course;
    private long admin;

    @BeforeEach
    void setUp() {
        logger().addAppender(logged);
        logged.start();
        Workspace workspace = WorkspaceTestFixtures.activeWorkspace(
                "journal-" + UUID.randomUUID().toString().substring(0, 8));
        workspace.setPublicActivityEnabled(false);
        course = workspaces.save(workspace);
        jdbc.update("UPDATE workspace SET team_mentor_enabled = true WHERE id = ?", id());
        admin = Objects.requireNonNull(persistAccount("Ada Admin").getId());
        workspaceMembershipService.createMembership(course, admin, WorkspaceRole.ADMIN);
    }

    @AfterEach
    void tearDown() {
        logger().detachAppender(logged);
    }

    @Test
    void shouldRecordEverySetAndEveryClearThatRemovedADefaultProjectEnd() {
        LocalDate defaultProjectEndsOn = LocalDate.of(2099, 2, 28);
        put(defaultProjectEndsOn);
        put(defaultProjectEndsOn);
        delete();
        delete();
        // The same date again, and a clear of nothing: neither changes the setting, so neither writes an audit row.
        AuditedRequestCheck.acceptUnchanged(TeamWorkRetentionController.class, "set");
        AuditedRequestCheck.acceptUnchanged(TeamWorkRetentionController.class, "clear");

        List<JsonNode> facts = facts();
        assertThat(facts).hasSize(3);
        for (JsonNode set : facts.subList(0, 2)) {
            assertThat(set.path("endScope").stringValue()).isEqualTo("WORKSPACE");
            assertThat(set.path("cleared").booleanValue()).isFalse();
            assertThat(set.path("endsOnDay").longValue()).isEqualTo(defaultProjectEndsOn.toEpochDay());
            assertThat(set.path("keepUntilDay").longValue())
                    .as("the keep-until of the default six months, as a day")
                    .isEqualTo(LocalDate.of(2099, 8, 29).toEpochDay());
        }
        assertThat(facts.get(2).path("endScope").stringValue()).isEqualTo("WORKSPACE");
        assertThat(facts.get(2).path("cleared").booleanValue()).isTrue();
        assertThat(facts.get(2).has("endsOnDay")).isFalse();
        assertThat(facts.get(2).has("keepUntilDay")).isFalse();
    }

    @Test
    void shouldLogTheWholeFactWithItsEntryIdAfterTheCommit() {
        LocalDate defaultProjectEndsOn = LocalDate.of(2099, 2, 28);
        put(defaultProjectEndsOn);
        delete();

        List<Map<String, Object>> lines = logged.list.stream()
                .filter(event -> event.getKeyValuePairs() != null
                        && event.getKeyValuePairs().stream()
                                .anyMatch(pair -> "event.name".equals(pair.key)
                                        && "team_work.retention.changed".equals(pair.value)))
                .map(TeamWorkRetentionJournalIntegrationTest::pairs)
                // A test beside this one can change the same setting of its own workspace.
                .filter(line -> Objects.equals(line.get(StructuredLogKeys.WORKSPACE_ID), id()))
                .toList();
        List<UUID> entryIds = jdbc.query(
                "SELECT entry_id FROM privacy_journal WHERE kind = 'TEAM_WORK_END_CHANGED'"
                        + " AND (refs ->> 'workspaceId')::bigint = ? ORDER BY id",
                (row, index) -> row.getObject(1, UUID.class),
                id());
        assertThat(lines).hasSize(2);
        // These fields only: the fact names no person, and nothing else belongs in the line.
        assertThat(lines.get(0))
                .containsOnlyKeys(
                        "event.name",
                        "privacy.journal.entry.id",
                        StructuredLogKeys.WORKSPACE_ID,
                        "team_work.end_scope",
                        "team_work.cleared",
                        "team_work.ends_on_day",
                        "team_work.keep_until_day",
                        "team_work.versions_shortened");
        assertThat(lines.get(0))
                .containsEntry("privacy.journal.entry.id", entryIds.get(0))
                .containsEntry("team_work.end_scope", "WORKSPACE")
                .containsEntry("team_work.cleared", false)
                .containsEntry("team_work.ends_on_day", defaultProjectEndsOn.toEpochDay())
                .containsEntry(
                        "team_work.keep_until_day", LocalDate.of(2099, 8, 29).toEpochDay());
        assertThat(lines.get(1))
                .containsEntry("privacy.journal.entry.id", entryIds.get(1))
                .containsEntry("team_work.cleared", true);
    }

    private List<JsonNode> facts() {
        return jdbc.query(
                "SELECT refs::text FROM privacy_journal WHERE kind = 'TEAM_WORK_END_CHANGED'"
                        + " AND (refs ->> 'workspaceId')::bigint = ? ORDER BY id",
                (row, index) -> mapper.readTree(row.getString(1)),
                id());
    }

    private static Map<String, Object> pairs(ILoggingEvent event) {
        Map<String, Object> pairs = new HashMap<>();
        for (var pair : event.getKeyValuePairs()) {
            if (pair.value != null) pairs.put(pair.key, pair.value);
        }
        return pairs;
    }

    private void put(LocalDate defaultProjectEndsOn) {
        Map<String, Object> body = new HashMap<>();
        body.put("defaultProjectEndsOn", defaultProjectEndsOn.toString());
        body.put("confirm", true);
        client.put()
                .uri(ROUTE, course.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + admin))
                .bodyValue(body)
                .exchange()
                .expectStatus()
                .isOk()
                .expectBody(Void.class);
    }

    private void delete() {
        client.delete()
                .uri(ROUTE, course.getWorkspaceSlug())
                .headers(headers -> headers.setBearerAuth("mock-jwt-member-" + admin))
                .exchange()
                .expectStatus()
                .isNoContent()
                .expectBody(Void.class);
    }

    private long id() {
        return Objects.requireNonNull(course.getId());
    }

    private static Logger logger() {
        return (Logger) LoggerFactory.getLogger(TeamWorkRetentionService.class);
    }
}
