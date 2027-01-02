package de.tum.cit.aet.hephaestus.ai.models;

import de.tum.cit.aet.hephaestus.platform.audit.spi.AdminAction;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecretOwner;
import de.tum.cit.aet.hephaestus.platform.security.SystemSecrets;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.web.errors.EntityNotFoundException;
import java.util.List;
import java.util.Objects;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.util.StringUtils;

/**
 * CRUD for instance-owned LLM connections.
 */
@Service
@RequiredArgsConstructor
@WorkspaceAgnostic("Instance LLM connection catalog is global (app_admin-owned), not tenant-scoped")
@ConditionalOnServerRole
public class LlmConnectionService implements SystemSecretOwner {

    private final LlmConnectionRepository connectionRepository;
    private final LlmModelRepository modelRepository;
    private final EgressPolicy egressPolicy;
    private final AuditLog llmConnectionAudit;
    private final SystemSecrets secrets;
    private final TransactionTemplate transactions;
    private final ApplicationEventPublisher events;

    public record KeyReplaced(long connectionId) {}

    @Transactional(readOnly = true)
    public List<LlmConnection> list() {
        return connectionRepository.findAll();
    }

    /** Resolves the host before the transaction opens, so a slow DNS answer never holds a pooled connection. */
    public LlmConnection create(CreateLlmConnectionRequestDTO request) {
        egressPolicy.validate(request.baseUrl());
        return Objects.requireNonNull(transactions.execute(status -> insert(request)));
    }

    private LlmConnection insert(CreateLlmConnectionRequestDTO request) {
        String slug = connectionSlug(request.slug(), request.displayName());
        if (StringUtils.hasText(request.slug())
                && connectionRepository.findBySlug(slug).isPresent()) {
            throw new LlmConnectionSlugConflictException(slug);
        }

        LlmConnection connection = new LlmConnection();
        connection.setSlug(slug);
        connection.setDisplayName(request.displayName());
        connection.setConnectionPlatform(request.connectionPlatform());
        connection.setBaseUrl(request.baseUrl().trim());
        connection.setApiProtocol(request.apiProtocol());
        connection.setAuthMode(request.authMode() != null ? request.authMode() : LlmAuthMode.BEARER);
        if (StringUtils.hasText(request.apiKey())) {
            connection.replaceApiKey(request.apiKey(), secrets);
        }
        if (request.enabled() != null) {
            connection.setEnabled(request.enabled());
        }

        LlmConnection saved;
        try {
            saved = connectionRepository.save(connection);
        } catch (DataIntegrityViolationException e) {
            throw new LlmConnectionSlugConflictException(slug, e);
        }
        llmConnectionAudit.adminAction(new AdminAction.ConnectionCreated(saved.getId(), saved.getSlug()));
        return saved;
    }

    private String connectionSlug(@Nullable String requested, String displayName) {
        return CatalogSlug.unique(
                requested,
                displayName,
                slug -> connectionRepository.findBySlug(slug).isPresent());
    }

    /**
     * Saves the connection. After a new key commits, its models are tested again with that key. Each keeps its earlier
     * result until a test finishes: whether a model can be required to call a tool belongs to the endpoint and the
     * model, not the key.
     */
    public LlmConnection update(Long id, UpdateLlmConnectionRequestDTO request) {
        LlmConnection saved = Objects.requireNonNull(transactions.execute(status -> save(id, request)));
        if (request.replacesApiKey()) events.publishEvent(new KeyReplaced(id));
        return saved;
    }

    private LlmConnection save(Long id, UpdateLlmConnectionRequestDTO request) {
        LlmConnection connection = connectionRepository
                .findByIdForUpdate(id)
                .orElseThrow(() -> new EntityNotFoundException("LlmConnection", id));

        if (request.displayName() != null) {
            connection.setDisplayName(request.displayName());
        }
        if (Boolean.TRUE.equals(request.clearConnectionPlatform())) {
            connection.setConnectionPlatform(null);
        } else if (request.connectionPlatform() != null) {
            connection.setConnectionPlatform(request.connectionPlatform());
        }
        if (Boolean.TRUE.equals(request.clearApiKey())) {
            connection.replaceApiKey(null, secrets);
        } else if (request.apiKey() != null) {
            connection.replaceApiKey(request.apiKey(), secrets);
        }
        if (request.enabled() != null) {
            connection.setEnabled(request.enabled());
        }

        LlmConnection saved = connectionRepository.save(connection);
        llmConnectionAudit.adminAction(new AdminAction.ConnectionUpdated(saved.getId(), saved.getSlug()));
        return saved;
    }

    @Transactional
    public void delete(Long id) {
        LlmConnection connection =
                connectionRepository.findById(id).orElseThrow(() -> new EntityNotFoundException("LlmConnection", id));
        if (modelRepository.existsByConnectionId(id)) {
            throw new LlmConnectionInUseException(id);
        }
        connectionRepository.delete(connection);
        llmConnectionAudit.adminAction(new AdminAction.ConnectionDeleted(connection.getId(), connection.getSlug()));
    }

    @Override
    @Transactional
    public int resealWithActiveKey(SystemSecrets secrets) {
        int resealed = 0;
        for (var row : connectionRepository.lockAllForKeyRotation()) {
            if (row.resealWithActiveKey(secrets)) resealed++;
        }
        return resealed;
    }
}
