package de.tum.cit.aet.hephaestus.context.connections.connection;

import static org.mockito.Mockito.mock;

import de.tum.cit.aet.hephaestus.context.connections.connection.encryption.CredentialBundleConverter;
import de.tum.cit.aet.hephaestus.organizations.workspaces.contract.Workspaces;
import java.time.Clock;
import org.springframework.core.task.SyncTaskExecutor;
import org.springframework.transaction.PlatformTransactionManager;

/**
 * Readers for unit tests of the callers that decrypt through one — the credential providers, the
 * connection services — rather than of the reader itself.
 */
public final class CredentialReaders {

    private CredentialReaders() {}

    /**
     * A reader whose records go nowhere: the repository is a mock, so no statement needs stubbing, and
     * the executor runs on the calling thread, so nothing is left in flight when the test ends.
     */
    static CredentialReader forTests(CredentialBundleConverter converter) {
        return new CredentialReader(
                mock(ConnectionRepository.class),
                converter,
                ConnectionsOfOrganizationFixture.places(),
                mock(PlatformTransactionManager.class),
                new SyncTaskExecutor(),
                Clock.systemUTC());
    }

    /** What an adapter of another package reads of these connections. */
    public static StoredConnectionQuery storedConnections(ConnectionRepository connections) {
        return new StoredConnectionQuery(
                connections,
                ConnectionsOfOrganizationFixture.organization(connections),
                mock(ConnectionWebhooks.class));
    }

    /** The real credentials of these connections, for a test of another package. */
    public static StoredCredentials storedCredentials(
            ConnectionRepository connections, CredentialBundleConverter converter, Workspaces workspaces) {
        return new StoredCredentials(connections, forTests(converter), workspaces);
    }
}
