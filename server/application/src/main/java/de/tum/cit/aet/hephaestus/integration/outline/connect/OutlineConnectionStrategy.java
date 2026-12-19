package de.tum.cit.aet.hephaestus.integration.outline.connect;

import de.tum.cit.aet.hephaestus.connections.integration.core.connection.ConnectionConfig;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.ApiCredentialProvider.BearerToken;
import de.tum.cit.aet.hephaestus.connections.integration.core.spi.ConnectionStrategy;
import de.tum.cit.aet.hephaestus.core.exception.InvalidInputException;
import de.tum.cit.aet.hephaestus.core.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.core.security.OutlineOriginPolicy;
import de.tum.cit.aet.hephaestus.core.security.SecurityUtils;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.integration.core.spi.IntegrationRef;
import de.tum.cit.aet.hephaestus.integration.outline.client.OutlineApiClient.OutlineIdentity;
import de.tum.cit.aet.hephaestus.integration.outline.client.OutlineTokenClient;
import de.tum.cit.aet.hephaestus.integration.outline.domain.OutlineCollectionRepository;
import de.tum.cit.aet.hephaestus.integration.outline.domain.OutlineDocumentErasure;
import de.tum.cit.aet.hephaestus.reviews.practices.spi.DocumentFeedbackErasure;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Outline connection lifecycle strategy.
 *
 * <p>Outline uses an API-token paste flow (no OAuth round-trip). The admin enters:
 * <ul>
 *   <li>{@code server_url} — Outline Cloud {@code https://app.getoutline.com} or a self-hosted host
 *   <li>{@code token} — an Outline API token (a dedicated bot-user token is recommended)
 * </ul>
 *
 * <p>{@link #initiate} validates the token by calling {@code auth.info} through the SSRF-guarded
 * client and returns {@link ConnectInitiation.Install} immediately — the resolved team id
 * becomes the Connection's instance key, so a workspace can connect more than one Outline instance.
 * There is no vendor redirect, so {@link #finalizeConnect} is not applicable.
 *
 * <p>Disconnect is a GDPR erase, not just a state flip: {@link #eraseLocalData} removes the workspace's
 * mirrored documents so no cached bodies outlive the connection (the workspace-purge path erases the
 * same rows for the full teardown), and The durable resource repair deletes the change-notification
 * subscription. The Outline API token itself is revoked from the owner's settings.
 */
@ConditionalOnServerRole
@ConditionalOnProperty(name = "hephaestus.integration.outline.enabled", havingValue = "true", matchIfMissing = false)
@Component
public class OutlineConnectionStrategy implements ConnectionStrategy {

    private static final Logger log = LoggerFactory.getLogger(OutlineConnectionStrategy.class);

    static final String INPUT_SERVER_URL = "server_url";
    static final String INPUT_TOKEN = "token";

    private final OutlineTokenClient outlineApiClient;
    private final OutlineDocumentErasure documentErasure;
    private final OutlineCollectionRepository outlineCollectionRepository;
    private final OutlineOriginPolicy originPolicy;
    private final DocumentFeedbackErasure documentFeedbackErasure;

    public OutlineConnectionStrategy(
            OutlineTokenClient outlineApiClient,
            OutlineDocumentErasure documentErasure,
            OutlineCollectionRepository outlineCollectionRepository,
            OutlineOriginPolicy originPolicy,
            DocumentFeedbackErasure documentFeedbackErasure) {
        this.outlineApiClient = outlineApiClient;
        this.documentErasure = documentErasure;
        this.outlineCollectionRepository = outlineCollectionRepository;
        this.originPolicy = originPolicy;
        this.documentFeedbackErasure = documentFeedbackErasure;
    }

    @Override
    public IntegrationKind kind() {
        return IntegrationKind.OUTLINE;
    }

    @Override
    public ConnectInitiation.Install initiate(InitiateRequest request) {
        Map<String, String> userInput = request.userInput();
        if (userInput == null) {
            throw new InvalidInputException("Outline needs 'server_url' and 'token' to connect.");
        }
        String serverUrl = userInput.get(INPUT_SERVER_URL);
        if (serverUrl == null || serverUrl.isBlank()) {
            throw new InvalidInputException("The required field “" + INPUT_SERVER_URL + "” is missing.");
        }
        if (!originPolicy.allows(serverUrl)) {
            throw new InvalidInputException(
                    "This Outline address is not approved on this instance. Ask your instance operator to approve it.");
        }
        String token = userInput.get(INPUT_TOKEN);
        if (token == null || token.isBlank()) {
            throw new InvalidInputException("The required field “" + INPUT_TOKEN + "” is missing.");
        }
        // Validates the token AND the (admin-supplied) server URL through the SSRF guard before anything
        // is persisted. A bad token or unreachable/blocked host throws, surfacing a structured error.
        OutlineIdentity identity = outlineApiClient.validateToken(serverUrl, token);
        log.info("Outline connect: validated token for team={} on {}", identity.teamId(), serverUrl);
        // The token is held in memory only for this call; the caller encrypts and persists it.
        var config = new ConnectionConfig.OutlineConfig(serverUrl, null, null, new HashSet<>());
        return new ConnectInitiation.Install(new BearerToken(token, null), identity.teamId(), config);
    }

    @Override
    public ConnectFinalization finalizeConnect(IntegrationRef ref, Map<String, String> callbackParams) {
        return new ConnectFinalization.Failed("Outline connects with an API token. It has no vendor callback.");
    }

    @Override
    @Transactional
    public void eraseLocalData(IntegrationRef ref) {
        erase(ref, true);
    }

    /** A purge erases the conversations itself, so it publishes no document erasure. */
    @Override
    @Transactional
    public void eraseLocalDataForPurge(IntegrationRef ref) {
        erase(ref, false);
    }

    private void erase(IntegrationRef ref, boolean eraseReaders) {
        // The documents are locked and, outside a purge, their readers erased first, under the workspace's context
        // fence. The results and feedback derived from them go next, while the items they name still exist, so a
        // disconnect erases the same rows as a workspace purge (ADR 0024). The registrations come before the documents,
        // as a mirror write shares one before it writes a document.
        outlineCollectionRepository.lockWorkspaceForRemoval(ref.workspaceId());
        List<Long> documents = eraseReaders
                ? documentErasure.lockAndAnnounceWorkspace(ref.workspaceId())
                : documentErasure.lockWorkspace(ref.workspaceId());
        int derived = documentFeedbackErasure.eraseAllDocumentsForWorkspace(ref.workspaceId());
        long erased = documentErasure.delete(ref.workspaceId(), documents);
        long collections = outlineCollectionRepository.deleteByWorkspaceId(ref.workspaceId());
        if (derived > 0 || erased > 0 || collections > 0) {
            log.info(
                    "outline.audit: disconnect erase — actor={} erased {} derived result and feedback row(s), {} mirrored document(s), and {} collection registration(s) for workspace={}",
                    SecurityUtils.getCurrentAccountId()
                            .map(id -> "account " + id)
                            .orElse("system"),
                    derived,
                    erased,
                    collections,
                    ref.workspaceId());
        }
    }
}
