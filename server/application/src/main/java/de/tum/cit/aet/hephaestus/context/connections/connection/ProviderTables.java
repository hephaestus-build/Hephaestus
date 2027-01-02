package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
@ConditionalOnServerRole
@RequiredArgsConstructor
class ProviderTables {
    private final JdbcClient jdbc;

    List<String> names(String provider) {
        return jdbc.sql("""
                SELECT n.nspname||'.'||c.relname FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace
                WHERE c.relkind IN ('r','p') AND NOT c.relispartition AND n.nspname=?
                """)
                .param(provider)
                .query((row, index) -> Objects.requireNonNull(row.getString(1)))
                .list();
    }
}
