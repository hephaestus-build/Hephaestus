package de.tum.cit.aet.hephaestus.connections.outline.connect;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.ConnectionRepository;
import de.tum.cit.aet.hephaestus.connections.connection.CredentialReader;
import de.tum.cit.aet.hephaestus.connections.outline.client.OutlineAccess.Grant;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationAttention;
import de.tum.cit.aet.hephaestus.connections.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceLocks;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.dao.CannotAcquireLockException;

class OutlineConnectionResolverTest extends BaseUnitTest {

    private static final Grant GRANT =
            new Grant(new IntegrationRef(IntegrationKind.OUTLINE, 7L, "team", 3L), "https://wiki.example.com", 1L, 1L);

    private final IntegrationAttention attention = mock(IntegrationAttention.class);
    private final OutlineConnectionResolver resolver = new OutlineConnectionResolver(
            mock(ConnectionRepository.class), mock(CredentialReader.class), mock(WorkspaceLocks.class), attention);

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void shouldRecordWhetherOutlineAcceptsTheKeyAndNeverReplaceItsAnswer(boolean refused) {
        doThrow(new CannotAcquireLockException("busy"))
                .when(attention)
                .observeCredential(IntegrationKind.OUTLINE, 7L, "ol_api_key", refused);

        assertThatCode(() -> resolver.observeKey(GRANT, "ol_api_key", refused)).doesNotThrowAnyException();

        verify(attention).observeCredential(IntegrationKind.OUTLINE, 7L, "ol_api_key", refused);
    }
}
