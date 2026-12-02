package de.tum.cit.aet.hephaestus.integration.outline.connect;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.core.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.integration.core.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.integration.core.spi.ConnectionStrategy.ConnectInitiation;
import de.tum.cit.aet.hephaestus.integration.core.spi.ConnectionStrategy.InitiateRequest;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.integration.outline.client.OutlineApiClient;
import de.tum.cit.aet.hephaestus.integration.outline.client.OutlineApiClient.OutlineIdentity;
import de.tum.cit.aet.hephaestus.integration.outline.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.integration.outline.domain.OutlineDocumentErasure;
import de.tum.cit.aet.hephaestus.integration.outline.lifecycle.OutlineWebhookRegistrar;
import de.tum.cit.aet.hephaestus.practices.spi.DocumentFeedbackErasure;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import de.tum.cit.aet.hephaestus.testconfig.OfflineNetwork;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.Mock;

class OutlineConnectionStrategyTest extends BaseUnitTest {

    @BeforeAll
    static void declarePublicHosts() {
        OfflineNetwork.answer("app.getoutline.com", OfflineNetwork.PUBLIC_ADDRESS);
    }

    @Mock
    private OutlineApiClient outlineApiClient;

    @Mock
    private OutlineWebhookRegistrar webhookRegistrar;

    @Mock
    private OutlineDocumentErasure documentErasure;

    @Mock
    private OutlineCollectionRepository outlineCollectionRepository;

    @Mock
    private DocumentFeedbackErasure documentFeedbackErasure;

    private OutlineConnectionStrategy strategy() {
        return new OutlineConnectionStrategy(
                outlineApiClient,
                documentErasure,
                outlineCollectionRepository,
                new OutlineOriginPolicy(Set.of("https://app.getoutline.com")),
                documentFeedbackErasure);
    }

    private InitiateRequest request(Map<String, String> userInput) {
        return new InitiateRequest(1L, IntegrationKind.OUTLINE, userInput, 42L);
    }

    @Test
    void initiate_validatesTokenAndAcceptsInlineWithTheTeamAsInstanceKey() {
        when(outlineApiClient.validateToken("https://app.getoutline.com", "tok-123"))
                .thenReturn(new OutlineIdentity("team-9", "Acme", "user-1"));
        OutlineConnectionStrategy strategy = strategy();

        ConnectInitiation result =
                strategy.initiate(request(Map.of("server_url", "https://app.getoutline.com", "token", "tok-123")));

        assertThat(result).isInstanceOf(ConnectInitiation.AcceptInline.class);
        ConnectInitiation.AcceptInline inline = (ConnectInitiation.AcceptInline) result;
        assertThat(inline.instanceKey()).isEqualTo("team-9");
        assertThat(inline.credentials()).isInstanceOf(BearerToken.class);
        assertThat(((BearerToken) inline.credentials()).token()).isEqualTo("tok-123");
    }

    @Test
    void initiate_rejectsMissingToken() {
        assertThatThrownBy(() -> strategy().initiate(request(Map.of("server_url", "https://app.getoutline.com"))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("token");
    }

    @Test
    void initiate_rejectsAnOriginOutsideTheOperatorAllowlist() {
        assertThatThrownBy(() -> strategy()
                        .initiate(request(Map.of("server_url", "https://outline.example.com", "token", "tok-123"))))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("is not approved");

        verifyNoInteractions(outlineApiClient);
    }

    @Test
    void eraseLocalData_erasesMirroredDocumentsWithoutCallingOutline() {
        when(documentErasure.lockAndAnnounceWorkspace(5L)).thenReturn(List.of(31L, 32L));

        strategy().eraseLocalData(new IntegrationRef(IntegrationKind.OUTLINE, 5L, "team-9", 7L));

        // The registrations, then the documents, are held and their readers erased first; the derived results and
        // feedback go before the documents they name.
        var order = inOrder(outlineCollectionRepository, documentErasure, documentFeedbackErasure);
        order.verify(outlineCollectionRepository).lockWorkspaceForRemoval(5L);
        order.verify(documentErasure).lockAndAnnounceWorkspace(5L);
        order.verify(documentFeedbackErasure).eraseAllDocumentsForWorkspace(5L);
        order.verify(documentErasure).delete(5L, List.of(31L, 32L));
        verify(outlineCollectionRepository).deleteByWorkspaceId(5L);
        // GDPR erase on disconnect covers the event log too — actor subjects are personal data.
        verifyNoInteractions(webhookRegistrar);
    }

    @Test
    void eraseLocalDataForPurge_erasesTheDocumentsWithoutTellingTheConversations() {
        when(documentErasure.lockWorkspace(5L)).thenReturn(List.of(31L));

        strategy().eraseLocalDataForPurge(new IntegrationRef(IntegrationKind.OUTLINE, 5L, "team-9", 7L));

        // The purge holds the workspace row and deletes the conversations itself.
        var order = inOrder(outlineCollectionRepository, documentErasure, documentFeedbackErasure);
        order.verify(outlineCollectionRepository).lockWorkspaceForRemoval(5L);
        order.verify(documentErasure).lockWorkspace(5L);
        order.verify(documentFeedbackErasure).eraseAllDocumentsForWorkspace(5L);
        order.verify(documentErasure).delete(5L, List.of(31L));
        verify(documentErasure, never()).lockAndAnnounceWorkspace(anyLong());
    }
}
