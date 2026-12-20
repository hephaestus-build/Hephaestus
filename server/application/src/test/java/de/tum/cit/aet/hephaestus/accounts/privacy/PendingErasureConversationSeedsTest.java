package de.tum.cit.aet.hephaestus.accounts.privacy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import de.tum.cit.aet.hephaestus.accounts.privacy.spi.ConversationRedactionSeed;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import tools.jackson.databind.json.JsonMapper;

/** #5668 row 11: without an active request, the export reads one query and asks no store for a seed. */
@Tag("unit")
class PendingErasureConversationSeedsTest {
    @Test
    @SuppressWarnings("unchecked")
    void shouldAskNoStoreWithoutAnActiveRequest() {
        var jdbc = mock(JdbcTemplate.class);
        doReturn(List.of()).when(jdbc).query(anyString(), any(RowMapper.class));
        var registry = mock(PersonDataRegistry.class);

        var seed = new PendingErasureConversationSeeds(
                        jdbc, JsonMapper.builder().build(), registry)
                .pendingConversationRedaction(42L);

        assertThat(seed).isEqualTo(ConversationRedactionSeed.NONE);
        verify(jdbc).query(anyString(), any(RowMapper.class));
        verifyNoInteractions(registry);
    }
}
