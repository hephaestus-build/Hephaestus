package de.tum.cit.aet.hephaestus.context.connections.connection;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionsOfOrganizationFixture.organization;
import static de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionsOfOrganizationFixture.places;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.integrations.gitlab.connections.connection.GitLabConfig;
import de.tum.cit.aet.hephaestus.platform.jobs.locks.ClusterLock;
import de.tum.cit.aet.hephaestus.platform.jobs.locks.ClusterLocks;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.dao.ConcurrencyFailureException;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;

@Tag("unit")
class SharedTokensTest extends BaseUnitTest {
    private static final String SERVER = "https://gitlab.com";
    private static final Instant NOW = Instant.parse("2026-12-22T03:00:00Z");

    private final CredentialBundleConverter converter =
            new CredentialBundleConverter("0123456789abcdef0123456789abcdef");
    private final CredentialBundleConverter lostKey = new CredentialBundleConverter("ABCDEFabcdef0123ABCDEFabcdef0123");
    private final ConnectionRepository connections = mock(ConnectionRepository.class);
    private final ConnectionProblemRecorder recorder = mock(ConnectionProblemRecorder.class);
    private final PlatformTransactionManager transactions = mock(PlatformTransactionManager.class);
    private final List<Connection> active = new ArrayList<>();

    @BeforeEach
    void storeWhatIsReported() {
        lenient().when(transactions.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
        lenient()
                .when(connections.findWorkspaceIds("GITLAB"))
                .thenAnswer(
                        call -> active.stream().map(Connection::getWorkspaceId).toList());
        lenient()
                .when(connections.findStoredTokens(anyLong(), eq("GITLAB")))
                .thenAnswer(call -> active.stream()
                        .filter(connection -> connection.getWorkspaceId() == call.<Long>getArgument(0))
                        .map(ConnectionFixtures::storedToken)
                        .toList());
        lenient()
                .when(connections.findByIdAndWorkspaceId(anyLong(), anyLong()))
                .thenAnswer(call -> active.stream()
                        .filter(connection -> connection.getId().equals(call.<Long>getArgument(0)))
                        .findFirst());
        lenient()
                .doAnswer(call -> {
                    Connection connection = active.stream()
                            .filter(stored -> stored.getId().equals(call.<Long>getArgument(0)))
                            .findFirst()
                            .orElseThrow();
                    if (call.<Boolean>getArgument(3))
                        connection.endProblems(call.<ConnectionProblemType>getArgument(2));
                    else connection.reportProblem(call.getArgument(2), NOW);
                    return null;
                })
                .when(recorder)
                .report(anyLong(), anyLong(), eq(ConnectionProblemType.CREDENTIAL_SHARED), anyBoolean());
    }

    @Test
    void shouldReportEachConnectionThatStoresTheSameTokenAndNoOther() {
        Connection first = stored(1, SERVER, "shared");
        Connection second = stored(2, SERVER, "shared");
        Connection third = stored(3, SERVER, "own");
        Connection elsewhere = stored(4, "https://gitlab.example.org", "shared");

        assertThat(compare()).containsExactlyInAnyOrder(3L, 4L);

        assertThat(List.of(first, second)).allMatch(SharedTokensTest::shared).noneMatch(Connection::isOnlyTokenHolder);
        assertThat(List.of(third, elsewhere))
                .noneMatch(SharedTokensTest::shared)
                .allMatch(Connection::isOnlyTokenHolder);
        assertThat(first.getTokenDigest()).isEqualTo(TokenDigest.of("shared"));
    }

    @Test
    void shouldEndTheReportOnBothWhenOneGotItsOwnToken() {
        Connection first = stored(1, SERVER, "shared");
        Connection second = stored(2, SERVER, "shared");
        compare();
        first.setCredentials(new BearerToken("own", null), converter);

        assertThat(compare()).containsExactlyInAnyOrder(1L, 2L);

        assertThat(List.of(first, second)).noneMatch(SharedTokensTest::shared).allMatch(Connection::isOnlyTokenHolder);
    }

    /** A server of the previous release stores a token and leaves the digest of the former one. */
    @Test
    void shouldNameTheTokenThatIsStoredNow() {
        Connection connection = stored(1, SERVER, "present");
        connection.recordTokenDigest(TokenDigest.of("former"));

        assertThat(compare()).containsExactly(1L);

        assertThat(connection.getTokenDigest()).isEqualTo(TokenDigest.of("present"));
    }

    @Test
    void shouldCompareATokenThatNoKeyReadsByItsDigest() {
        Connection readable = stored(1, SERVER, "shared");
        Connection unreadable = stored(2, SERVER, "own");
        unreadable.setCredentials(new BearerToken("shared", null), lostKey);
        Connection unnamed = stored(3, SERVER, "own");
        unnamed.setCredentials(new BearerToken("shared", null), lostKey);
        ReflectionTestUtils.setField(unnamed, "tokenDigest", null);

        assertThat(compare()).isEmpty();

        assertThat(List.of(readable, unreadable)).allMatch(SharedTokensTest::shared);
        assertThat(unnamed.isOnlyTokenHolder()).isFalse();
    }

    @Test
    void shouldLeaveAConnectionThatChangedSinceItsTokenWasRead() {
        stored(1, SERVER, "shared");
        Connection changed = stored(2, SERVER, "shared");
        lenient().when(connections.findByIdAndWorkspaceId(2L, 102L)).thenAnswer(call -> {
            changed.setCredentials(new BearerToken("own", null), converter);
            return Optional.of(changed);
        });

        compare();

        assertThat(shared(changed)).isFalse();
        assertThat(changed.getTokenDigest()).isEqualTo(TokenDigest.of("own"));
    }

    /** One bad row must not stop the renewal of every token of the server. */
    @Test
    void shouldWithholdTheRenewalOnlyFromAConnectionThatCannotBeWrittenAndThoseThatShareItsToken() {
        stored(1, SERVER, "shared");
        Connection sharer = stored(2, SERVER, "shared");
        stored(3, SERVER, "unwritable");
        Connection other = stored(4, SERVER, "own");
        doThrow(new ConcurrencyFailureException("busy")).when(connections).acquireLifecycleLock(1L, 101L);
        doThrow(new ConcurrencyFailureException("busy")).when(connections).acquireLifecycleLock(3L, 103L);

        assertThat(compare()).containsExactly(4L);

        assertThat(shared(sharer)).isTrue();
        assertThat(other.isOnlyTokenHolder()).isTrue();
    }

    @Test
    void shouldCompareTheOthersWhenOneStoredTokenCannotBeRead() {
        Connection broken = stored(1, SERVER, "broken");
        ReflectionTestUtils.setField(broken, "credentialsEncrypted", new byte[] {1});
        Connection other = stored(2, SERVER, "own");

        assertThat(compare()).containsExactly(2L);

        assertThat(other.isOnlyTokenHolder()).isTrue();
        assertThat(broken.isOnlyTokenHolder()).isFalse();
    }

    /** Until the next token check, a problem can stay wrong then, so the log must say it. */
    @Test
    @ExtendWith(OutputCaptureExtension.class)
    void shouldNameNoOnlyHolderAndSaySoWhileAnotherServerCompares(CapturedOutput output) {
        stored(1, SERVER, "own");

        assertThat(sharedTokens(ClusterLocks.held()).compare(IntegrationKind.GITLAB))
                .isEmpty();

        assertThat(output).contains("Did not compare the tokens").contains("kind=GITLAB");
        verifyNoInteractions(connections, recorder);
    }

    private Set<Long> compare() {
        return sharedTokens(ClusterLocks.free()).compare(IntegrationKind.GITLAB);
    }

    private SharedTokens sharedTokens(ClusterLock locks) {
        var reader = new CredentialReader(
                connections, converter, places(), transactions, new SyncTaskExecutor(), Clock.systemUTC());
        return new SharedTokens(new TokenHolders(connections, organization(connections), reader, recorder), locks);
    }

    private static boolean shared(Connection connection) {
        return connection.hasReported(ConnectionProblemType.CREDENTIAL_SHARED);
    }

    /** As the migration leaves it: the token is stored and nothing names it. */
    private Connection stored(long id, String server, String token) {
        var connection = new Connection(100 + id, IntegrationKind.GITLAB, new GitLabConfig(server, 42L, null));
        ReflectionTestUtils.setField(connection, "id", id);
        ConnectionFixtures.reachState(connection, ConnectionState.ACTIVE);
        connection.setCredentials(new BearerToken(token, null), converter);
        ReflectionTestUtils.setField(connection, "tokenDigest", null);
        active.add(connection);
        return connection;
    }
}
