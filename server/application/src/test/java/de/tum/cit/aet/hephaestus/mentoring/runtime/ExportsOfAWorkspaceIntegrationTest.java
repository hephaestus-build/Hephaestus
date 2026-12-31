package de.tum.cit.aet.hephaestus.mentoring.runtime;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;

import de.tum.cit.aet.hephaestus.accounts.auth.export.AccountExportService;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonActFixture;
import de.tum.cit.aet.hephaestus.ai.runtime.RuntimeClient;
import de.tum.cit.aet.hephaestus.mentoring.together.Sessions;
import de.tum.cit.aet.hephaestus.testconfig.PostgreSQLTestContainer;
import de.tum.cit.aet.hephaestus.testconfig.ReadyExportFence;
import de.tum.cit.aet.hephaestus.workspaces.AbstractWorkspaceIntegrationTest;
import de.tum.cit.aet.hephaestus.workspaces.AccountType;
import de.tum.cit.aet.hephaestus.workspaces.Workspace;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceLifecycleService;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** A download that a person already has ends with the words in it, also while the runtime is away. */
class ExportsOfAWorkspaceIntegrationTest extends AbstractWorkspaceIntegrationTest {
    @Autowired
    private AccountExportService exports;

    @Autowired
    private ToolDisconnects sources;

    @Autowired
    private WorkspaceLifecycleService lifecycle;

    @Autowired
    private RuntimeClient runtime;

    @Autowired
    private PlatformTransactionManager transactions;

    private final JdbcTemplate owner = PostgreSQLTestContainer.ownerJdbc();

    private Workspace affected;
    private Download first;
    private Download second;
    private Download elsewhere;

    private record Download(long account, long export) {}

    @BeforeEach
    void offerTheDownloads() {
        affected = createWorkspace(
                "affected-space", "Affected", "affected-org", AccountType.ORG, persistUser("affected-owner"));
        var other = createWorkspace("other-space", "Other", "other-org", AccountType.ORG, persistUser("other-owner"));
        first = download(affected, "First");
        second = download(affected, "Second");
        elsewhere = download(other, "Elsewhere");
        assertThat(isOffered(first)).isTrue();
        assertThat(isOffered(second)).isTrue();
        doThrow(new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE))
                .when(runtime)
                .post(anyString(), eq(affected.getId()), anyString(), anyString(), anyString(), any());
    }

    /** The message has no known sender, so it can be in the export of each person with a Mentor there. */
    @Test
    void shouldEndTheDownloadsOfTheWorkspaceWhenAMessageWithoutAKnownSenderIsDeleted() {
        new TransactionTemplate(transactions)
                .executeWithoutResult(status -> sources.forgetMessage(
                        affected.getId(), "T", "D7", "1767225600.000001", Instant.parse("2026-01-01T00:00:00Z")));
        assertOnlyTheOtherWorkspaceKeepsItsDownload();
    }

    @Test
    void shouldEndTheDownloadsOfTheMembersWhenTheWorkspaceIsDeleted() {
        lifecycle.purgeWorkspace(affected.getWorkspaceSlug());
        assertOnlyTheOtherWorkspaceKeepsItsDownload();
    }

    private void assertOnlyTheOtherWorkspaceKeepsItsDownload() {
        assertThat(isOffered(first)).isFalse();
        assertThat(isOffered(second)).isFalse();
        assertThat(isOffered(elsewhere)).isTrue();
    }

    private boolean isOffered(Download download) {
        return exports.downloadPayload(download.export(), PersonActFixture.self(download.account()))
                .isPresent();
    }

    private Download download(Workspace workspace, String name) {
        long account = Objects.requireNonNull(persistAccount(name).getId());
        owner.update(
                "INSERT INTO session(address,workspace_id,account_id) VALUES (?,?,?)",
                Sessions.mentor(workspace.getId(), account),
                workspace.getId(),
                account);
        long export = Objects.requireNonNull(owner.queryForObject(
                ReadyExportFence.CTE + """
                        INSERT INTO account_export(account_id, status, expires_at, payload)
                        SELECT ?, 'READY', ?, ? FROM fence RETURNING id
                        """,
                Long.class,
                account,
                account,
                Timestamp.from(Instant.now().plus(Duration.ofHours(1))),
                "{}".getBytes(UTF_8)));
        return new Download(account, export);
    }
}
