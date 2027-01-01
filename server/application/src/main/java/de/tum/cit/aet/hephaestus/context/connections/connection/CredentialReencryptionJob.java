package de.tum.cit.aet.hephaestus.context.connections.connection;

import static de.tum.cit.aet.hephaestus.platform.persistence.TransactionCallbacks.afterCommit;

import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository.CredentialToRotate;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.EncryptionException;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import de.tum.cit.aet.hephaestus.platform.security.SecurityProperties;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@ConditionalOnServerRole
@ConditionalOnProperty(prefix = "hephaestus.security", name = "credential-rotation-enabled", havingValue = "true")
public class CredentialReencryptionJob {

    private static final Logger log = LoggerFactory.getLogger(CredentialReencryptionJob.class);

    private final ConnectionRepository connectionRepository;
    private final CredentialBundleConverter converter;
    private final SecurityProperties properties;
    private final Clock clock;
    private final Counter failureCounter;

    public CredentialReencryptionJob(
            ConnectionRepository connectionRepository,
            CredentialBundleConverter converter,
            SecurityProperties properties,
            Clock clock,
            MeterRegistry meterRegistry) {
        this.connectionRepository = connectionRepository;
        this.converter = converter;
        this.properties = properties;
        this.clock = clock;
        this.failureCounter = Counter.builder(ConnectionMetricNames.CREDENTIAL_ROTATION_FAILURES)
                .description("Credentials newly quarantined because key rotation could not decrypt them")
                .register(meterRegistry);
    }

    @OrganizationJob(OrganizationJob.Scope.INCLUDING_SUSPENDED)
    @Scheduled(fixedDelayString = "${hephaestus.security.credential-rotation-delay:PT1S}")
    @Transactional
    @WorkspaceAgnostic("Rotates integration credentials across all workspaces")
    public void rotateBatch() {
        var batch = connectionRepository.lockCredentialRotationBatch(
                converter.activeKeyVersion(), properties.credentialRotationBatchSize());
        if (batch.isEmpty()) {
            return;
        }
        List<Quarantined> quarantined = new ArrayList<>();
        for (CredentialToRotate stored : batch) {
            var context = Connection.encryptionContextOf(stored, stored.getKind());
            byte[] credential;
            // The decrypt call is inside the try and the re-encrypt below is not: a failure to
            // re-encrypt is an instance fault and must roll the batch back.
            try {
                credential = converter.decryptJson(stored.getCiphertext(), context, stored.getKeyVersion());
            } catch (MissingCredentialKeyException unconfiguredKey) {
                // A key version this instance holds no key for is an instance fault as well; rolling
                // back leaves its rows unmarked for a later tick, once the key is configured.
                throw unconfiguredKey;
            } catch (EncryptionException undecryptable) {
                connectionRepository.markCredentialsUnreadable(
                        stored.getId(), stored.getWorkspaceId(), stored.getCiphertext(), clock.instant());
                quarantined.add(new Quarantined(
                        stored.getId(), stored.getWorkspaceId(), stored.getKind(), undecryptable.getMessage()));
                continue;
            }
            connectionRepository.storeReencrypted(
                    stored.getId(),
                    stored.getWorkspaceId(),
                    converter.encryptJson(credential, context),
                    CredentialBundleConverter.ALGORITHM_TAG,
                    converter.activeKeyVersion());
        }
        afterCommit(() -> report(batch.size() - quarantined.size(), quarantined));
    }

    private void report(int rotated, List<Quarantined> quarantined) {
        for (Quarantined row : quarantined) {
            failureCounter.increment();
            log.error(
                    "Credential key rotation quarantined undecryptable row: connectionId={}, workspaceId={}, kind={}, reason={}",
                    row.connectionId(),
                    row.workspaceId(),
                    row.kind(),
                    row.reason());
        }
        log.info(
                "Credential key rotation progress: rotated={}, quarantined={}, activeKeyVersion={}",
                rotated,
                quarantined.size(),
                converter.activeKeyVersion());
    }

    /** Carries only values, because the log line runs after the transaction. */
    private record Quarantined(
            Long connectionId,
            Long workspaceId,
            String kind,
            @Nullable String reason) {}
}
