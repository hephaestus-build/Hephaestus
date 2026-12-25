package de.tum.cit.aet.hephaestus.agentruns.run;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import de.tum.cit.aet.hephaestus.testconfig.BaseIntegrationTest;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.jdbc.autoconfigure.DataSourceProperties;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * A hint that PostgreSQL sends while the listener has no connection is lost, as after a database failover. After the
 * listener connects again, each subscriber hears every kind once, so each claimer looks at the committed rows.
 */
@Isolated("a test ends every run listener of the instance")
class AgentRunNotificationsIntegrationTest extends BaseIntegrationTest {

    @Autowired
    private DataSourceProperties dataSource;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void shouldWakeEverySubscriberForEveryKindAfterTheListenerReconnects() {
        List<AgentRunKind> heard = new CopyOnWriteArrayList<>();
        var notifications = new AgentRunNotifications(dataSource);
        try {
            notifications.subscribe(heard::add);
            await().atMost(Duration.ofSeconds(10)).until(() -> heard.containsAll(List.of(AgentRunKind.values())));
            heard.clear();

            // The connection drops, as when the primary is lost; the listener connects again.
            jdbc.queryForObject(
                    "SELECT count(pg_terminate_backend(pid)) FROM pg_stat_activity"
                            + " WHERE datname = current_database() AND application_name = ?",
                    Long.class,
                    AgentRunNotifications.APPLICATION_NAME);

            await().atMost(Duration.ofSeconds(30)).until(() -> heard.containsAll(List.of(AgentRunKind.values())));
            assertThat(heard).containsAll(List.of(AgentRunKind.values()));
        } finally {
            notifications.destroy();
        }
    }
}
