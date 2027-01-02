package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.spy;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionRepository.CredentialToRotate;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.platform.security.EncryptionException;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import de.tum.cit.aet.hephaestus.platform.security.SecurityProperties;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;
import org.springframework.transaction.PlatformTransactionManager;

@Tag("unit")
class CredentialReencryptionJobTest extends BaseUnitTest {

    private static final String OLD_KEY = "0123456789abcdef0123456789abcdef";
    private static final String NEW_KEY = "ABCDEFabcdef0123ABCDEFabcdef0123";
    private static final BearerToken TOKEN = new BearerToken("glpat-rotate-me", null);
    private static final long WORKSPACE_ID = 7L;
    private static final Instant NOW = Instant.parse("2026-09-03T12:00:00Z");

    @Mock
    private ConnectionRepository connectionRepository;

    private CredentialBundleConverter oldConverter;
    private CredentialBundleConverter rotatingConverter;
    private CredentialReencryptionJob job;
    private SimpleMeterRegistry meterRegistry;

    @BeforeEach
    void setUp() {
        MockitoAnnotations.openMocks(this);
        oldConverter = new CredentialBundleConverter(OLD_KEY);
        rotatingConverter = new CredentialBundleConverter(NEW_KEY, 2, OLD_KEY, 1);
        SecurityProperties properties = new SecurityProperties(null, NEW_KEY, 2, OLD_KEY, 1, true, 25, null, false);
        meterRegistry = new SimpleMeterRegistry();
        when(connectionRepository.findWorkspaceIdsToReencrypt(2)).thenReturn(List.of(WORKSPACE_ID));
        job = new CredentialReencryptionJob(
                connectionRepository,
                rotatingConverter,
                properties,
                Clock.fixed(NOW, ZoneOffset.UTC),
                mock(PlatformTransactionManager.class),
                meterRegistry);
    }

    @Test
    void shouldReEncryptUnderTheActiveKeyAndStampItsVersionWhenABatchIsLocked() {
        var stale = stored(55L);
        when(connectionRepository.lockCredentialRotationBatch(WORKSPACE_ID, 2, 25))
                .thenReturn(List.of(stale));

        job.rotateBatch();

        byte[] rotated = reencrypted(55L);
        assertThat(rotated).isNotEqualTo(stale.ciphertext());
        // The rewritten blob must not need the prior key any more.
        CredentialBundleConverter activeOnly = new CredentialBundleConverter(NEW_KEY, 2, null, null);
        assertThat(activeOnly.decrypt(rotated, Connection.encryptionContextOf(stale, stale.kind()), 2))
                .isEqualTo(TOKEN);
    }

    /** As after a downgrade from a version with more tools. The check of the table refuses such a row in this version. */
    @Test
    void shouldReEncryptACredentialWhoseToolAndTypeThisVersionDoesNotKnow() {
        var json = "{\"type\":\"LATER\",\"secret\":\"s\"}".getBytes(StandardCharsets.UTF_8);
        var row = new Stored(62L, "LATER_TOOL", new byte[0], 1);
        var context = Connection.encryptionContextOf(row, row.kind());
        when(connectionRepository.lockCredentialRotationBatch(WORKSPACE_ID, 2, 25))
                .thenReturn(List.of(row.holding(oldConverter.encryptJson(json, context), 1), stored(63L)));

        job.rotateBatch();

        assertThat(rotatingConverter.decryptJson(reencrypted(62L), context, 2)).isEqualTo(json);
        assertThat(reencrypted(63L)).isNotEmpty();
        assertThat(failures()).isZero();
    }

    @Test
    void shouldStoreNothingWhenEveryCredentialAlreadyUsesTheActiveKey() {
        when(connectionRepository.lockCredentialRotationBatch(WORKSPACE_ID, 2, 25))
                .thenReturn(List.of());

        job.rotateBatch();

        verify(connectionRepository, never()).storeReencrypted(anyLong(), anyLong(), any(), any(), anyInt());
    }

    @Test
    void shouldQuarantineAnUndecryptableRowAndContinueTheBatch() {
        var corrupted = corrupted(57L);
        when(connectionRepository.lockCredentialRotationBatch(WORKSPACE_ID, 2, 25))
                .thenReturn(List.of(corrupted, stored(58L)));

        job.rotateBatch();

        verify(connectionRepository).markCredentialsUnreadable(57L, WORKSPACE_ID, corrupted.ciphertext(), NOW);
        verify(connectionRepository, never()).storeReencrypted(eq(57L), anyLong(), any(), any(), anyInt());
        assertThat(reencrypted(58L)).isNotEmpty();
        assertThat(failures()).isEqualTo(1);
    }

    @Test
    void shouldQuarantineTheOnlyRowInTheBatchWhenItCannotBeDecrypted() {
        var corrupted = corrupted(61L);
        when(connectionRepository.lockCredentialRotationBatch(WORKSPACE_ID, 2, 25))
                .thenReturn(List.of(corrupted));

        job.rotateBatch();

        verify(connectionRepository).markCredentialsUnreadable(61L, WORKSPACE_ID, corrupted.ciphertext(), NOW);
        assertThat(failures()).isEqualTo(1);
    }

    @Test
    void shouldAbortTheBatchWhenARowsKeyVersionHasNoConfiguredKey() {
        var orphaned = stored(59L);
        when(connectionRepository.lockCredentialRotationBatch(WORKSPACE_ID, 2, 25))
                .thenReturn(List.of(orphaned.holding(orphaned.ciphertext(), 99)));

        assertThatThrownBy(job::rotateBatch).isInstanceOf(MissingCredentialKeyException.class);

        assertNothingChanged();
    }

    @Test
    void shouldRotateTheNextWorkspaceAndThenReportTheFailureOfTheFirst() {
        var orphaned = stored(65L);
        when(connectionRepository.findWorkspaceIdsToReencrypt(2)).thenReturn(List.of(WORKSPACE_ID, 8L));
        when(connectionRepository.lockCredentialRotationBatch(WORKSPACE_ID, 2, 25))
                .thenReturn(List.of(orphaned.holding(orphaned.ciphertext(), 99)));
        when(connectionRepository.lockCredentialRotationBatch(8L, 2, 25)).thenReturn(List.of(stored(66L)));

        assertThatThrownBy(job::rotateBatch).isInstanceOf(MissingCredentialKeyException.class);

        assertThat(reencrypted(66L)).isNotEmpty();
    }

    @Test
    void shouldAbortInsteadOfQuarantiningWhenReEncryptionFails() {
        CredentialBundleConverter failingConverter = spy(rotatingConverter);
        doThrow(new EncryptionException("Credential encryption failed"))
                .when(failingConverter)
                .encryptJson(any(), any());
        SecurityProperties properties = new SecurityProperties(null, NEW_KEY, 2, OLD_KEY, 1, true, 25, null, false);
        job = new CredentialReencryptionJob(
                connectionRepository,
                failingConverter,
                properties,
                Clock.fixed(NOW, ZoneOffset.UTC),
                mock(PlatformTransactionManager.class),
                meterRegistry);
        when(connectionRepository.lockCredentialRotationBatch(WORKSPACE_ID, 2, 25))
                .thenReturn(List.of(stored(60L)));

        assertThatThrownBy(job::rotateBatch).isInstanceOf(EncryptionException.class);

        assertNothingChanged();
    }

    private void assertNothingChanged() {
        verify(connectionRepository, never()).markCredentialsUnreadable(any(), any(), any(), any());
        verify(connectionRepository, never()).storeReencrypted(anyLong(), anyLong(), any(), any(), anyInt());
        assertThat(failures()).isZero();
    }

    private double failures() {
        return meterRegistry
                .counter(ConnectionMetricNames.CREDENTIAL_ROTATION_FAILURES)
                .count();
    }

    /** What the job stored for the connection under the active key. */
    private byte[] reencrypted(long id) {
        var ciphertext = ArgumentCaptor.forClass(byte[].class);
        verify(connectionRepository)
                .storeReencrypted(
                        eq(id),
                        eq(WORKSPACE_ID),
                        ciphertext.capture(),
                        eq(CredentialBundleConverter.ALGORITHM_TAG),
                        eq(2));
        return ciphertext.getValue();
    }

    /** A row whose credential the old key encrypted. */
    private Stored stored(long id) {
        var empty = new Stored(id, IntegrationKind.GITHUB.name(), new byte[0], 1);
        return empty.holding(oldConverter.encrypt(TOKEN, Connection.encryptionContextOf(empty, empty.kind())), 1);
    }

    private Stored corrupted(long id) {
        var row = stored(id);
        byte[] ciphertext = row.ciphertext().clone();
        ciphertext[ciphertext.length - 1] ^= 1;
        return row.holding(ciphertext, 1);
    }

    @SuppressWarnings("ArrayRecordComponent") // A query result, compared by nobody.
    private record Stored(long id, String kind, byte[] ciphertext, Integer keyVersion) implements CredentialToRotate {
        Stored holding(byte[] other, int version) {
            return new Stored(id, kind, other, version);
        }

        @Override
        public long getId() {
            return id;
        }

        @Override
        public String getKind() {
            return kind;
        }

        @Override
        public long getWorkspaceId() {
            return WORKSPACE_ID;
        }

        @Override
        public byte[] getCiphertext() {
            return ciphertext;
        }

        @Override
        public Integer getKeyVersion() {
            return keyVersion;
        }

        @Override
        public String getCredentialsAssociatedData() {
            return "row-" + id;
        }
    }
}
