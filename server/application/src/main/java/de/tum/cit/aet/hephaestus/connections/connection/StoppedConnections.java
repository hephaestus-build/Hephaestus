package de.tum.cit.aet.hephaestus.connections.connection;

import de.tum.cit.aet.hephaestus.connections.contract.HistoricalConnections;
import java.sql.Connection;
import java.util.List;
import java.util.Objects;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;
import org.springframework.modulith.NamedInterface;

/** Read the stored connection keys on the migration session. */
@NamedInterface(name = "connection", propagate = false)
public final class StoppedConnections implements HistoricalConnections {
    private final JdbcTemplate jdbc;

    public StoppedConnections(Connection session) {
        jdbc = new JdbcTemplate(new SingleConnectionDataSource(session, true));
    }

    @Override
    public List<Source> sources(long workspace) {
        return jdbc.query(
                "SELECT id,kind,origin FROM connection WHERE workspace_id=?",
                (rs, row) -> new Source(rs.getLong(1), Objects.requireNonNull(rs.getString(2)), rs.getString(3)),
                workspace);
    }
}
