package de.tum.cit.aet.hephaestus.connections.connection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.connections.provider.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.connections.provider.slack.SlackConfig;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.core.task.TaskExecutor;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

@Tag("unit")
class CredentialReaderTest extends BaseUnitTest {

    private static final String KEY_A = "0123456789abcdef0123456789abcdef";
    private static final String KEY_B = "ABCDEFabcdef0123ABCDEFabcdef0123";
    private static final Instant NOW = Instant.parse("2026-09-05T12:00:00Z");
    private static final String TEAM_ID = "T0974LHQU7K";
    private static final BearerToken TOKEN = new BearerToken("xoxb-stored-under-key-a", null);

    private final ConnectionRepository connectionRepository = mock(ConnectionRepository.class);
    private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
    private Connection connection;

    @BeforeEach
    void setUp() {
        when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        connection = new Connection(7L, IntegrationKind.SLACK, new SlackConfig(TEAM_ID, "hephaestus-test", null));
        ReflectionTestUtils.setField(connection, "id", 55L);
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
    }

    /** Runs each record where the assertion can see it; the pool that runs it in production is wiring. */
    private CredentialReader readerWith(CredentialBundleConverter converter) {
        return readerWith(converter, new SyncTaskExecutor());
    }

    private CredentialReader readerWith(CredentialBundleConverter converter, TaskExecutor recorder) {
        return new CredentialReader(
                connectionRepository, converter, transactionManager, recorder, Clock.fixed(NOW, ZoneOffset.UTC));
    }

    @Test
    void shouldHandTheRecordToItsExecutorRatherThanRunItInline() {
        connection.setCredentials(TOKEN, new CredentialBundleConverter(KEY_A));
        List<Runnable> handedOver = new ArrayList<>();

        assertThatThrownBy(() -> readerWith(new CredentialBundleConverter(KEY_B), handedOver::add)
                        .credentialsOf(connection))
                .isInstanceOf(CredentialUnreadableException.class);

        // The caller has its answer before anything is written, so a stalled database cannot delay it.
        verify(connectionRepository, never()).markCredentialsUnreadable(any(), any(), any(), any());
        handedOver.forEach(Runnable::run);
        verify(connectionRepository)
                .markCredentialsUnreadable(eq(55L), eq(7L), eq(connection.getCredentialsEncrypted()), eq(NOW));
    }

    @Test
    void shouldLeaveCredentialReadabilityUnchangedDuringARestoreRead() {
        var recorder = mock(TaskExecutor.class);
        var converter = new CredentialBundleConverter(KEY_A);
        connection.setCredentials(TOKEN, converter);
        ReflectionTestUtils.setField(connection, "credentialsReencryptionFailedAt", NOW);

        assertThat(readerWith(converter, recorder).readWithoutRecording(connection))
                .contains(TOKEN);
        assertThatThrownBy(() -> readerWith(new CredentialBundleConverter(KEY_B), recorder)
                        .readWithoutRecording(connection))
                .isInstanceOf(CredentialUnreadableException.class);
        verifyNoInteractions(recorder);
    }

    /** The lane production writes the record on: one worker, a queue of 64, and a discard beyond that. */
    private static ThreadPoolTaskExecutor productionRecorder() {
        ThreadPoolTaskExecutor recorder =
                (ThreadPoolTaskExecutor) new CredentialReadabilityConfiguration().credentialReadabilityExecutor();
        recorder.initialize();
        return recorder;
    }

    @Test
    @Timeout(10)
    void shouldStillAnswerAtOnceWhenTheRecorderIsStalledAndItsQueueIsFull() throws InterruptedException {
        connection.setCredentials(TOKEN, new CredentialBundleConverter(KEY_A));
        CountDownLatch recording = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        doAnswer(invocation -> {
                    recording.countDown();
                    release.await(10, TimeUnit.SECONDS);
                    return 1;
                })
                .when(connectionRepository)
                .markCredentialsUnreadable(any(), any(), any(), any());
        ThreadPoolTaskExecutor recorder = productionRecorder();
        try {
            CredentialReader reader = readerWith(new CredentialBundleConverter(KEY_B), recorder);
            int queueCapacity = recorder.getQueueCapacity();

            // The first record occupies the only worker until released; the next fill the queue.
            assertThatThrownBy(() -> reader.credentialsOf(connection))
                    .isExactlyInstanceOf(CredentialUnreadableException.class);
            assertThat(recording.await(10, TimeUnit.SECONDS)).isTrue();
            for (int i = 0; i < queueCapacity + 1; i++) {
                assertThatThrownBy(() -> reader.credentialsOf(connection))
                        .isExactlyInstanceOf(CredentialUnreadableException.class);
            }

            // The recorder is still stalled and its queue full: the answer neither waits nor changes.
            assertThatThrownBy(() -> reader.credentialsOf(connection))
                    .isExactlyInstanceOf(CredentialUnreadableException.class);
            assertThat(recorder.getThreadPoolExecutor().getQueue()).hasSize(queueCapacity);
            assertThat(release.getCount()).isEqualTo(1);
        } finally {
            release.countDown();
            recorder.shutdown();
        }
    }

    @Test
    void shouldStillAnswerWithTheUnreadableCredentialWhenTheRecorderHasShutDown() {
        connection.setCredentials(TOKEN, new CredentialBundleConverter(KEY_A));
        ThreadPoolTaskExecutor recorder = productionRecorder();
        recorder.shutdown();

        assertThatThrownBy(() -> readerWith(new CredentialBundleConverter(KEY_B), recorder)
                        .credentialsOf(connection))
                .isExactlyInstanceOf(CredentialUnreadableException.class);
        // A record submitted after shutdown is discarded, not run and not thrown.
        verify(connectionRepository, never()).markCredentialsUnreadable(any(), any(), any(), any());
    }

    @Test
    void shouldReturnTheCredentialWhenTheKeyReadsIt() {
        CredentialBundleConverter converter = new CredentialBundleConverter(KEY_A);
        connection.setCredentials(TOKEN, converter);

        assertThat(readerWith(converter).credentialsOf(connection)).contains(TOKEN);
        verify(connectionRepository, never()).markCredentialsReadable(any(), any(), any());
    }

    @Test
    void shouldReadTheTokenOnlyWhileTheConnectionIsTheOneThatWasRead() {
        var converter = new CredentialBundleConverter(KEY_A);
        connection.setCredentials(TOKEN, converter);
        var reader = readerWith(converter);
        var read = readBefore();

        assertThat(reader.findBearerToken(read)).contains(TOKEN);
        assertThat(reader.findBearerTokenWithoutRecording(read)).contains(TOKEN);

        connection.setCredentials(new BearerToken("replacing-token", null), converter);
        assertThat(reader.findBearerToken(read)).isEmpty();
        assertThat(reader.findBearerTokenWithoutRecording(read)).isEmpty();

        var replaced = readBefore();
        ConnectionFixtures.reachState(connection, ConnectionState.DISCONNECTED);
        assertThat(reader.findBearerToken(replaced)).isEmpty();
        assertThat(reader.findBearerTokenWithoutRecording(replaced)).isEmpty();
    }

    @Test
    void shouldRecordAnUnreadableTokenOfAConnectionThatWasReadExceptForARestore() {
        connection.setCredentials(TOKEN, new CredentialBundleConverter(KEY_A));
        var reader = readerWith(new CredentialBundleConverter(KEY_B));
        var read = readBefore();

        assertThatThrownBy(() -> reader.findBearerTokenWithoutRecording(read))
                .isInstanceOf(CredentialUnreadableException.class);
        verify(connectionRepository, never()).markCredentialsUnreadable(any(), any(), any(), any());

        assertThatThrownBy(() -> reader.findBearerToken(read)).isInstanceOf(CredentialUnreadableException.class);
        verify(connectionRepository)
                .markCredentialsUnreadable(eq(55L), eq(7L), eq(connection.getCredentialsEncrypted()), eq(NOW));
    }

    /** What an adapter holds after it read the settings. */
    private StoredConnectionQuery.StoredConnection readBefore() {
        when(connectionRepository.findByIdAndWorkspaceId(55L, 7L)).thenReturn(Optional.of(connection));
        when(connectionRepository.findActive(7L, IntegrationKind.SLACK)).thenReturn(Optional.of(connection));
        return new StoredConnectionQuery(connectionRepository)
                .findActive(7L, IntegrationKind.SLACK)
                .orElseThrow();
    }

    @Test
    void shouldMarkTheConnectionAndNameItWhenTheKeyCannotReadTheCredential() {
        connection.setCredentials(TOKEN, new CredentialBundleConverter(KEY_A));

        assertThatThrownBy(
                        () -> readerWith(new CredentialBundleConverter(KEY_B)).credentialsOf(connection))
                .isInstanceOf(CredentialUnreadableException.class)
                .satisfies(e -> {
                    CredentialUnreadableException unreadable = (CredentialUnreadableException) e;
                    assertThat(unreadable.connectionId()).isEqualTo(55L);
                    assertThat(unreadable.kind()).isEqualTo(IntegrationKind.SLACK);
                })
                .hasMessageContaining("connection 55")
                .hasMessageContaining("Replace the credential");
        // Bound to the ciphertext that failed, so a credential replaced since is left alone.
        verify(connectionRepository)
                .markCredentialsUnreadable(eq(55L), eq(7L), eq(connection.getCredentialsEncrypted()), eq(NOW));
    }

    @Test
    void shouldClearTheRecordWhenAMarkedCredentialReadsAgain() {
        CredentialBundleConverter converter = new CredentialBundleConverter(KEY_A);
        connection.setCredentials(TOKEN, converter);
        connection.markCredentialRotationFailed(NOW.minusSeconds(60));

        assertThat(readerWith(converter).credentialsOf(connection)).contains(TOKEN);
        verify(connectionRepository).markCredentialsReadable(eq(55L), eq(7L), eq(connection.getCredentialsEncrypted()));
    }

    @Test
    void shouldLetAMissingKeyVersionThroughWithoutMarking() {
        // Written under key version 2; a server that only holds version 1 has an instance fault,
        // not a credential to give up on.
        connection.setCredentials(TOKEN, new CredentialBundleConverter(KEY_A, 2, null, null));

        assertThatThrownBy(
                        () -> readerWith(new CredentialBundleConverter(KEY_A)).credentialsOf(connection))
                .isInstanceOf(MissingCredentialKeyException.class);
        verify(connectionRepository, never()).markCredentialsUnreadable(any(), any(), any(), any());
    }
}
