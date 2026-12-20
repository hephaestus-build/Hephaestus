package de.tum.cit.aet.hephaestus.reviews.agent.adapter;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.work.integration.core.fabric.FabricLayout;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.dao.QueryTimeoutException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import tools.jackson.databind.json.JsonMapper;

class EvidenceReceiptsErasureCheckTest extends BaseUnitTest {

    @Test
    void shouldLetAFailedRestrictionReadPropagateInsteadOfReportingTheInputsGone() throws SQLException {
        var receipt = mock(ResultSet.class);
        when(receipt.getString(1)).thenReturn("READY");
        when(receipt.getString(2))
                .thenReturn("{\"identities\":[{\"providerType\":\"GITLAB\","
                        + "\"providerOrigin\":\"https://erased.example\",\"subject\":\"9\"}]}");
        when(receipt.getBoolean(3)).thenReturn(true);
        when(receipt.getBoolean(4)).thenReturn(true);
        var jdbc = new JdbcTemplate() {
            @Override
            public <T extends @Nullable Object> List<T> query(
                    String sql, RowMapper<T> rowMapper, @Nullable Object @Nullable ... args) {
                if (sql.contains("FROM person_evidence_copy")) {
                    try {
                        return List.of(Objects.requireNonNull(rowMapper.mapRow(receipt, 0)));
                    } catch (SQLException unexpected) {
                        throw new AssertionError(unexpected);
                    }
                }
                throw new QueryTimeoutException("identity_restriction read timed out");
            }
        };
        var receipts = new EvidenceReceipts(
                new FabricLayout("/unused"), jdbc, new JsonMapper(), mock(PersonDataCopyFence.class));

        assertThatThrownBy(() -> receipts.originalCopy(UUID.randomUUID(), UUID.randomUUID(), 1, 0))
                .as("an unread restriction must not report a possible erasure as lost inputs")
                .isInstanceOf(QueryTimeoutException.class);
    }
}
