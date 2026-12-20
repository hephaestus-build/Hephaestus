package de.tum.cit.aet.hephaestus.accounts.auth.audit;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.math.BigDecimal;
import org.junit.jupiter.api.Test;

class LlmCatalogAuditAdapterTest extends BaseUnitTest {

    /** The caller's transaction rolls back on the exception, so the change that has no audit row does not commit. */
    @Test
    void shouldRefuseAPersonalAiChangeThatItCannotAudit() {
        AuthEventWriter writer = mock(AuthEventWriter.class);
        when(writer.writeInCurrentTransaction(any())).thenReturn(false);
        LlmCatalogAuditAdapter adapter = new LlmCatalogAuditAdapter(new AuthEventLogger(writer));

        assertThatThrownBy(() -> adapter.personalAiChanged(null, 7L, BigDecimal.TEN, BigDecimal.ONE))
                .isInstanceOf(IllegalStateException.class);
    }
}
