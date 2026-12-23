package de.tum.cit.aet.hephaestus.connections.provider.github.installation;

import de.tum.cit.aet.hephaestus.connections.provider.github.InstallationListener.AccountType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Index;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.jspecify.annotations.Nullable;

/**
 * A GitHub App installation on this instance. It waits for a person, or an instance admin decided on it, or a workspace
 * uses it. The row is instance-level: {@code workspaceId} only names the workspace that uses the installation or used it
 * before a disconnect, and the workspace purge clears it.
 */
@Entity
@Table(
        name = "github_installation",
        indexes = {
            @Index(name = "idx_github_installation_decided_by", columnList = "decided_by_account_id"),
            @Index(name = "idx_github_installation_workspace", columnList = "workspace_id"),
        })
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class GitHubInstallation {

    @Id
    @Column(name = "installation_id")
    private Long installationId;

    @Column(name = "account_id")
    private @Nullable Long accountId;

    /** A personal account's login is cleared when its adopted workspace is purged or the person is erased. */
    @Column(name = "account_login")
    private @Nullable String accountLogin;

    @Enumerated(EnumType.STRING)
    @Column(name = "account_type", nullable = false, length = 16)
    private AccountType accountType;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private GitHubInstallationStatus status;

    @Column(name = "received_at", nullable = false)
    private Instant receivedAt;

    @Column(name = "decided_by_account_id")
    private @Nullable Long decidedByAccountId;

    @Column(name = "decided_at")
    private @Nullable Instant decidedAt;

    @Column(name = "workspace_id")
    private @Nullable Long workspaceId;

    void adopt(long adminAccountId, long accountId, String accountLogin, long workspaceId, Instant at) {
        this.status = GitHubInstallationStatus.ADOPTED;
        this.accountId = accountId;
        this.accountLogin = accountLogin;
        this.workspaceId = workspaceId;
        this.decidedByAccountId = adminAccountId;
        this.decidedAt = at;
    }

    void decline(long adminAccountId, Instant at) {
        this.status = GitHubInstallationStatus.DECLINED;
        this.decidedByAccountId = adminAccountId;
        this.decidedAt = at;
    }
}
