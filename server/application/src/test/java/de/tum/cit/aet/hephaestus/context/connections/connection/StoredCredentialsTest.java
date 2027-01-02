package de.tum.cit.aet.hephaestus.context.connections.connection;

import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitHubApp;
import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.gitLab;
import static de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnectionFixtures.withGrant;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectedWorkspaces.Row;
import de.tum.cit.aet.hephaestus.context.connections.contract.Connection;
import de.tum.cit.aet.hephaestus.context.connections.contract.ConnectionPurpose;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.BearerToken;
import de.tum.cit.aet.hephaestus.context.connections.integrations.CredentialBundle.OAuthToken;
import de.tum.cit.aet.hephaestus.context.integrations.figma.connections.connection.FigmaConfig;
import de.tum.cit.aet.hephaestus.context.integrations.outline.connections.connection.OutlineConfig;
import de.tum.cit.aet.hephaestus.context.integrations.slack.connections.SlackConfig;
import de.tum.cit.aet.hephaestus.testconfig.BaseUnitTest;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

class StoredCredentialsTest extends BaseUnitTest {
    private static final String SERVER = "https://gitlab.example.test";
    private static final BearerToken STORED = new BearerToken("stored", null);

    private final ConnectedWorkspaces workspaces = new ConnectedWorkspaces();

    @ParameterizedTest
    @EnumSource(ConnectionPurpose.class)
    void shouldReadOnlyTheRequestedToolWhenTwoSourcesAreActive(ConnectionPurpose purpose) {
        workspaces.connect(17L, gitLab(1L, 41L, SERVER), "first");
        workspaces.connectBeside(17L, gitHubApp(2L, 77L));

        assertThat(workspaces
                        .find(17L, IntegrationKind.GITLAB, purpose)
                        .orElseThrow()
                        .token())
                .isEqualTo(new BearerToken("first", null));
        assertThat(workspaces.tokenReads()).isOne();
    }

    @Test
    void shouldRequireTheConnectionIdBeforeReadingATokenWhenTheKindIsAmbiguous() {
        workspaces.connect(17L, gitLab(1L, 41L, SERVER), "first");
        workspaces.connectBeside(17L, gitLab(2L, 42L, SERVER));
        assertThat(workspaces.find(17L, IntegrationKind.GITLAB, ConnectionPurpose.WORK))
                .isEmpty();
        assertThat(workspaces.find(17L, 1L, IntegrationKind.GITHUB, ConnectionPurpose.WORK))
                .isEmpty();
        assertThat(workspaces.find(18L, 1L, IntegrationKind.GITLAB, ConnectionPurpose.WORK))
                .isEmpty();
        assertThat(workspaces.tokenReads()).isZero();

        assertThat(workspaces
                        .find(17L, 1L, IntegrationKind.GITLAB, ConnectionPurpose.WORK)
                        .orElseThrow()
                        .token())
                .isEqualTo(new BearerToken("first", null));
        assertThat(workspaces
                        .find(17L, 2L, IntegrationKind.GITLAB, ConnectionPurpose.WORK)
                        .orElseThrow()
                        .token())
                .isNull();
    }

    @Test
    void shouldRefuseAnotherClientBeforeReadingAndAnotherDestinationBeforeReturningTheCredential() {
        var connection = gitLab(1L, 41L, SERVER);
        workspaces.connect(17L, connection, "first");
        var purpose = ConnectionPurpose.WORK;
        assertThatThrownBy(() -> workspaces.require(17L, 1L, IntegrationKind.GITHUB, purpose))
                .isInstanceOf(ConnectionEndedException.class);
        assertThatThrownBy(() -> workspaces.require(17L, connection.fencingToken(), IntegrationKind.GITHUB, purpose))
                .isInstanceOf(ConnectionEndedException.class);
        assertThat(workspaces.tokenReads()).isZero();

        var current = workspaces.require(17L, 1L, IntegrationKind.GITLAB, purpose);
        assertThatThrownBy(() -> current.at(
                        source -> source.config().sourceAccess().orElseThrow().isAt("https://another.example.test")))
                .isInstanceOf(ConnectionEndedException.class);
        assertThat(current.at(
                        source -> source.config().sourceAccess().orElseThrow().isAt(SERVER)))
                .isSameAs(current);
    }

    /** A source is still asked whether a write that already left reached it, and nothing else. */
    @Test
    void shouldGiveASourceItsTokenInAWorkspaceThatIsNotActiveOnlyForAStartedWrite() {
        workspaces.connect(17L, gitLab(1L, 41L, SERVER), "stored");
        workspaces.suspend(17L);

        assertThat(workspaces.find(17L, IntegrationKind.GITLAB, ConnectionPurpose.STARTED_WRITE))
                .isPresent();
        assertThat(workspaces
                        .follow(17L, IntegrationKind.GITLAB, 1L, 0L, ConnectionPurpose.STARTED_WRITE)
                        .token())
                .isNotNull();
    }

    /** A comment that holds data of an erased person goes, whether or not an admin paused the connection. */
    @ParameterizedTest
    @EnumSource(ConnectionPurpose.class)
    void shouldTakeBackWhatHephaestusWroteThroughAPausedSourceAndNothingElse(ConnectionPurpose purpose) {
        workspaces.connect(17L, gitLab(1L, 41L, SERVER), "stored");
        workspaces.pause(17L);

        boolean asked = purpose == ConnectionPurpose.PERSON_ERASURE || purpose == ConnectionPurpose.STARTED_WRITE;

        assertThat(workspaces.find(17L, IntegrationKind.GITLAB, purpose).isPresent())
                .isEqualTo(asked);
        workspaces.suspend(17L);
        assertThat(workspaces.find(17L, IntegrationKind.GITLAB, purpose).isPresent())
                .as("the workspace is not active either")
                .isEqualTo(purpose == ConnectionPurpose.STARTED_WRITE);
    }

    @ParameterizedTest
    @EnumSource(ConnectionPurpose.class)
    void shouldGiveTheCredentialOfAPausedConnectionOnlyForWhatAPausedWorkspaceMayAsk(ConnectionPurpose purpose) {
        var slack = new ConnectionFencingToken(1L, IntegrationKind.SLACK, 3L, 1L);
        workspaces.connect(17L, new Row(slack, new SlackConfig("T1", null, null), STORED));
        workspaces.pause(17L);

        boolean asked =
                new SlackConfig("T1", null, null).purposesWhileInactive().contains(purpose);

        assertThat(workspaces.find(17L, IntegrationKind.SLACK, purpose).isPresent())
                .isEqualTo(asked);
        assertThat(workspaces.isCurrent(17L, slack, purpose)).isEqualTo(asked);
        assertThat(workspaces.tokenReads()).isEqualTo(asked ? 1 : 0);
    }

    @ParameterizedTest
    @EnumSource(value = ConnectionPurpose.class, names = "STARTED_WRITE", mode = EnumSource.Mode.EXCLUDE)
    void shouldGiveASourceNothingInAWorkspaceThatIsNotActive(ConnectionPurpose purpose) {
        workspaces.connect(17L, gitLab(1L, 41L, SERVER), "stored");
        workspaces.suspend(17L);

        assertThat(workspaces.find(17L, IntegrationKind.GITLAB, purpose)).isEmpty();
        assertThatThrownBy(() -> workspaces.follow(17L, IntegrationKind.GITLAB, 1L, 0L, purpose))
                .isInstanceOf(ConnectionEndedException.class);

        assertThat(workspaces.tokenReads()).isZero();
    }

    /** Slack is still asked for what a person is owed and for what a restore must know. */
    @ParameterizedTest
    @EnumSource(value = ConnectionPurpose.class, names = "STARTED_WRITE", mode = EnumSource.Mode.EXCLUDE)
    void shouldAskSlackInAWorkspaceThatIsNotActiveForAnythingButWork(ConnectionPurpose purpose) {
        var fence = new ConnectionFencingToken(1L, IntegrationKind.SLACK, 3L, 1L);
        workspaces.connect(17L, new Row(fence, new SlackConfig("T1", null, null), STORED));
        workspaces.suspend(17L);

        boolean asked = purpose != ConnectionPurpose.WORK;

        assertThat(workspaces.find(17L, IntegrationKind.SLACK, purpose).isPresent())
                .isEqualTo(asked);
        assertThat(workspaces.isCurrent(17L, fence, purpose)).isEqualTo(asked);
        assertThat(workspaces.tokenReads()).isEqualTo(asked ? 1 : 0);
    }

    @ParameterizedTest
    @EnumSource(ConnectionPurpose.class)
    void shouldAskOutlineNothingInAWorkspaceThatIsNotActive(ConnectionPurpose purpose) {
        var fence = outline(3L, 1L);
        workspaces.suspend(17L);

        assertThat(workspaces.find(17L, IntegrationKind.OUTLINE, purpose)).isEmpty();
        assertThatThrownBy(() -> workspaces.require(17L, fence, purpose)).isInstanceOf(ConnectionEndedException.class);
        assertThat(workspaces.isCurrent(17L, fence, purpose)).isFalse();
        assertThat(workspaces.tokenReads()).isZero();
    }

    @Test
    void shouldGiveNothingWhenTheWorkspaceStopsWhileTheConnectionIsRead() {
        var row = new Row(gitLab(1L, 41L, SERVER), STORED);
        workspaces.connect(17L, () -> {
            workspaces.suspend(17L);
            return row;
        });

        assertThat(workspaces.find(17L, IntegrationKind.GITLAB, ConnectionPurpose.WORK))
                .isEmpty();
        assertThat(workspaces.tokenReads()).isZero();
    }

    @Test
    void returnsTheOAuthGrantFromTheFencedRowAndRefusesEitherReplacementBeforeDecryption() {
        var app = UUID.randomUUID();
        var grant = new OAuthToken(app, "access", "renew", Instant.MAX);
        var expected = new ConnectionFencingToken(1L, IntegrationKind.FIGMA, 3L, 2L);
        workspaces.connect(17L, new Row(expected, new FigmaConfig(app, "account", false, null), grant));

        var stored = workspaces.require(17L, expected, IntegrationKind.FIGMA, ConnectionPurpose.WORK);
        assertThat(stored.connection().fencingToken()).isEqualTo(expected);
        assertThat(stored.token()).isSameAs(grant);
        for (var stale : List.of(
                new ConnectionFencingToken(1L, IntegrationKind.FIGMA, 2L, 2L),
                new ConnectionFencingToken(1L, IntegrationKind.FIGMA, 3L, 1L))) {
            assertThatThrownBy(() -> workspaces.require(17L, stale, IntegrationKind.FIGMA, ConnectionPurpose.WORK))
                    .isInstanceOf(ConnectionEndedException.class);
        }
        assertThat(workspaces.tokenReads()).isOne();
    }

    @Test
    void shouldGiveTheCredentialThatACallBeganWith() {
        var fence = outline(3L, 1L);

        assertThat(workspaces.require(17L, fence, ConnectionPurpose.WORK).token())
                .isEqualTo(STORED);
        assertThatCode(() -> workspaces.requireCurrent(17L, fence, ConnectionPurpose.WORK))
                .doesNotThrowAnyException();
    }

    /** The call began with the first credential of the third life. */
    @ParameterizedTest
    @CsvSource({"3, 2", "4, 1"})
    void shouldEndACallThatNeedsItsFirstCredentialWhenAnotherIsStored(long lifecycle, long credential) {
        var began = outline(3L, 1L);
        outline(lifecycle, credential);

        assertThatThrownBy(() -> workspaces.require(17L, began, ConnectionPurpose.WORK))
                .isInstanceOf(ConnectionEndedException.class);
        assertThatThrownBy(() -> workspaces.requireCurrent(17L, began, ConnectionPurpose.WORK))
                .isInstanceOf(ConnectionEndedException.class);
        assertThat(workspaces.tokenReads()).isZero();
    }

    private ConnectionFencingToken outline(long lifecycle, long credential) {
        var fence = new ConnectionFencingToken(1L, IntegrationKind.OUTLINE, lifecycle, credential);
        workspaces.connect(17L, new Row(fence, new OutlineConfig("https://wiki.example.test", "team-1"), STORED));
        return fence;
    }

    @Test
    void shouldGiveNothingOfAnotherTool() {
        workspaces.connect(17L, gitLab(1L, 41L, SERVER), "stored");

        assertThat(workspaces.find(17L, IntegrationKind.GITHUB, ConnectionPurpose.WORK))
                .isEmpty();
        assertThatThrownBy(() -> workspaces.follow(17L, IntegrationKind.GITHUB, 1L, 0L, ConnectionPurpose.WORK))
                .isInstanceOf(ConnectionEndedException.class);
        assertThat(workspaces.tokenReads()).isZero();
    }

    /** The token would go to the server that the settings of the other tool name. */
    @Test
    void shouldGiveNothingWhenTheRowHoldsTheSettingsOfAnotherTool() {
        workspaces.connect(17L, new Row(fence(1L, 3L, 1L), new SlackConfig("T1", null, null), STORED));

        assertThat(workspaces.find(17L, IntegrationKind.GITLAB, ConnectionPurpose.WORK))
                .isEmpty();
        assertThat(workspaces.tokenReads()).isZero();
    }

    @Test
    void shouldFollowARenewedToken() {
        workspaces.connect(17L, withGrant(gitLab(1L, 41L, SERVER), fence(1L, 3L, 1L)), "old");
        workspaces.connect(17L, withGrant(gitLab(1L, 41L, SERVER), fence(1L, 3L, 2L)), "new");

        var now = workspaces.follow(17L, IntegrationKind.GITLAB, 1L, 3L, ConnectionPurpose.WORK);

        assertThat(now.token()).isEqualTo(new BearerToken("new", null));
        assertThat(now.connection().fencingToken()).isEqualTo(fence(1L, 3L, 2L));
    }

    /** The disconnect ended the third life, so the row stands in its fourth and still holds the credential. */
    @ParameterizedTest
    @EnumSource(ConnectionPurpose.class)
    void shouldGiveNothingOfADisconnectedConnection(ConnectionPurpose purpose) {
        outline(3L, 1L);
        workspaces.disconnect(17L);
        var row = new ConnectionFencingToken(1L, IntegrationKind.OUTLINE, 4L, 1L);

        assertThatThrownBy(() -> workspaces.follow(17L, IntegrationKind.OUTLINE, 1L, 4L, purpose))
                .isInstanceOf(ConnectionEndedException.class);
        assertThatThrownBy(() -> workspaces.require(17L, row, purpose)).isInstanceOf(ConnectionEndedException.class);
        assertThat(workspaces.isCurrent(17L, row, purpose)).isFalse();
        assertThat(workspaces.find(17L, IntegrationKind.OUTLINE, purpose)).isEmpty();
        assertThat(workspaces.tokenReads()).isZero();
    }

    /** The call began on connection 1 in its third life. */
    @ParameterizedTest
    @CsvSource({"1, 4", "2, 3"})
    void shouldEndACallWhoseConnectionIsNoLongerTheSame(long connectionId, long lifecycleGeneration) {
        var other = fence(connectionId, lifecycleGeneration, 1L);
        workspaces.connect(17L, withGrant(gitLab(connectionId, 41L, SERVER), other), "of another connection");

        assertThatThrownBy(() -> workspaces.follow(17L, IntegrationKind.GITLAB, 1L, 3L, ConnectionPurpose.WORK))
                .isInstanceOf(ConnectionEndedException.class);

        assertThat(workspaces.tokenReads()).isZero();
    }

    @Test
    void shouldRecordWhetherATokenIsReadableExceptAfterARestore() {
        workspaces.connect(17L, gitLab(1L, 41L, SERVER), "stored");

        assertThat(workspaces.find(17L, IntegrationKind.GITLAB, ConnectionPurpose.RESTORE_READBACK))
                .isPresent();
        assertThat(workspaces.recorded()).isFalse();

        assertThat(workspaces.find(17L, IntegrationKind.GITLAB, ConnectionPurpose.WORK))
                .isPresent();
        assertThat(workspaces.recorded()).isTrue();
    }

    @Test
    void shouldReadNoTokenOfAnApp() {
        workspaces.connect(17L, gitHubApp(1L, 77L), "only names the installation");

        assertThat(workspaces.find(17L, IntegrationKind.GITHUB, ConnectionPurpose.WORK))
                .hasValueSatisfying(app -> assertThat(app.token()).isNull());
        assertThat(workspaces.tokenReads()).isZero();
    }

    @Test
    void shouldRejectADifferentDestinationBeforeReadingTheCredential() {
        var source = new Connection(17L, 1L, IntegrationKind.GITLAB.path(), null);
        var grant = new Connection.Grant(source, 3L, 1L);
        workspaces.connect(17L, withGrant(gitLab(1L, 41L, SERVER), fence(1L, 3L, 1L)), "stored");

        assertThatThrownBy(() ->
                        workspaces.requireToken(grant, IntegrationKind.GITLAB, ConnectionPurpose.WORK, _ -> false))
                .isInstanceOf(ConnectionEndedException.class);
        assertThat(workspaces.tokenReads()).isZero();
        assertThat(workspaces.requireToken(grant, IntegrationKind.GITLAB, ConnectionPurpose.WORK, _ -> true))
                .contains(STORED);
        assertThat(workspaces.tokenReads()).isOne();
    }

    private static ConnectionFencingToken fence(long connectionId, long lifecycle, long credential) {
        return new ConnectionFencingToken(connectionId, IntegrationKind.GITLAB, lifecycle, credential);
    }
}
