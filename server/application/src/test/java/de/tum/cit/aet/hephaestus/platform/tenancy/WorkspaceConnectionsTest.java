package de.tum.cit.aet.hephaestus.platform.tenancy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.Set;
import javax.sql.DataSource;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;

class WorkspaceConnectionsTest extends BaseUnitTest {
    private static final String UNGUARDED = "SELECT title FROM practice";
    private static final String GUARDED = UNGUARDED + " WHERE workspace_id = ?";

    @Test
    void shouldRefuseUnguardedJdbcBeforeTheDriverReceivesIt() throws SQLException {
        var pool = mock(DataSource.class);
        var connection = mock(Connection.class);
        var statement = mock(Statement.class);
        var prepared = mock(PreparedStatement.class);
        when(pool.getConnection()).thenReturn(connection);
        when(connection.createStatement()).thenReturn(statement);
        when(connection.prepareStatement(GUARDED)).thenReturn(prepared);
        var tables = mock(WorkspaceScopedTables.class);
        when(tables.scopedTables()).thenReturn(Set.of("practice"));
        when(tables.isScoped("practice")).thenReturn(true);
        try (var context = new AnnotationConfigApplicationContext()) {
            context.register(TenancyConfiguration.class);
            context.registerBean("dataSource", DataSource.class, () -> pool);
            context.registerBean(WorkspaceScopedTables.class, () -> tables);
            context.registerBean(SimpleMeterRegistry.class, SimpleMeterRegistry::new);
            context.refresh();
            var source = context.getBean(DataSource.class);
            var jdbc = JdbcClient.create(source);
            assertThatThrownBy(() -> jdbc.sql(UNGUARDED).query(String.class).list())
                    .isInstanceOf(TenancyViolationException.class);
            verify(connection, never()).prepareStatement(UNGUARDED);
            try (var checked = source.getConnection();
                    var plain = checked.createStatement()) {
                assertThatThrownBy(() -> checked.prepareCall(UNGUARDED)).isInstanceOf(TenancyViolationException.class);
                assertThatThrownBy(() -> plain.executeQuery(UNGUARDED)).isInstanceOf(TenancyViolationException.class);
                assertThatThrownBy(() -> plain.addBatch(UNGUARDED)).isInstanceOf(TenancyViolationException.class);
                assertThatThrownBy(() -> plain.execute("RESET lock_timeout; " + UNGUARDED))
                        .isInstanceOf(TenancyViolationException.class);
                verifyNoInteractions(statement);
                plain.execute("RESET lock_timeout");
                verify(statement).execute("RESET lock_timeout");
                assertThat(checked.prepareStatement(GUARDED)).isSameAs(prepared);
            }
            // One checkout for JdbcClient and one for the plain statement. The wrapper holds no session.
            verify(pool, times(2)).getConnection();
            verify(connection, times(2)).close();
        }
    }
}
