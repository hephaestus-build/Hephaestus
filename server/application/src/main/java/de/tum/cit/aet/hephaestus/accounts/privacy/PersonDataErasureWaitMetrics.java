package de.tum.cit.aet.hephaestus.accounts.privacy;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.telemetry.metrics.CoreMetrics;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

/**
 * How long erasures wait for the writes that were open at their admission (#6793) or for Slack to answer their reply
 * deletes (#5447 C1), what keeps a delete waiting, and how long the oldest request has waited for the copy fence. One
 * aggregate read per scrape window; no request, workspace or reply enters a label.
 */
@Component
@ConditionalOnServerRole
class PersonDataErasureWaitMetrics {
    private final JdbcTemplate jdbc;
    private final Cache<String, Map<String, Double>> samples = Caffeine.newBuilder()
            .maximumSize(1)
            .expireAfterWrite(Duration.ofSeconds(10))
            .build();

    PersonDataErasureWaitMetrics(JdbcTemplate jdbc, MeterRegistry meters) {
        this.jdbc = jdbc;
        Gauge.builder(CoreMetrics.PERSON_DATA_ERASURE_WAITING, this, owner -> owner.sample("waiting"))
                .description(
                        "Erasing requests that wait for open writes to end, for Slack to answer their reply deletes or for the"
                                + " mentor's post removals")
                .register(meters);
        Gauge.builder(CoreMetrics.PERSON_DATA_ERASURE_WAITING_OLDEST, this, owner -> owner.sample("oldest"))
                .description("Seconds since the oldest waiting erasure started to wait; 0 when none waits")
                .register(meters);
        Gauge.builder(CoreMetrics.PERSON_DATA_COPY_FENCE_WAITING_OLDEST, this, owner -> owner.sample("fence"))
                .description("Seconds since the oldest request for the copy fence started to wait; 0 when none waits")
                .register(meters);
    }

    private double sample(String key) {
        Map<String, Double> sample = samples.get("all", ignored -> {
            Map<String, Double> values = new HashMap<>();
            jdbc.query("""
                    SELECT count(*), COALESCE(EXTRACT(EPOCH FROM clock_timestamp()-min(waiting_since)),0)
                    FROM person_data_request WHERE state='ERASING' AND waiting_for IS NOT NULL
                    """, rs -> {
                values.put("waiting", rs.getDouble(1));
                values.put("oldest", rs.getDouble(2));
            });
            // A capture or an erasure waits for the other side for seconds; a wait that does not end is a defect.
            jdbc.query("""
                    SELECT COALESCE(EXTRACT(EPOCH FROM clock_timestamp()-min(waitstart)),0) FROM pg_locks
                    WHERE locktype='advisory' AND classid=2165 AND objid=1 AND objsubid=2 AND NOT granted
                      AND database=(SELECT oid FROM pg_database WHERE datname=current_database())
                    """, rs -> {
                values.put("fence", rs.getDouble(1));
            });
            return values;
        });
        return sample.getOrDefault(key, 0.0);
    }
}
