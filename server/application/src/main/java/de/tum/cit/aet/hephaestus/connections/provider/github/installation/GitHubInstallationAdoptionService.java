package de.tum.cit.aet.hephaestus.connections.provider.github.installation;

import de.tum.cit.aet.hephaestus.accounts.auditlog.AdminAction;
import de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountRoleHold;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountRoleHold.HeldRole;
import de.tum.cit.aet.hephaestus.connections.provider.github.installation.GitHubInstallationRepository.View;
import de.tum.cit.aet.hephaestus.platform.errors.AccessForbiddenException;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery.WorkspaceSummary;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/**
 * An instance admin's adopt and decline decisions on a GitHub App installation. Adopt reads the installation from
 * GitHub before it opens a database transaction, then checks it again against the locked record.
 */
@Service
@ConditionalOnServerRole
@WorkspaceAgnostic("An instance admin decides on GitHub App installations before a workspace owns them")
public class GitHubInstallationAdoptionService {

    private static final Logger log = LoggerFactory.getLogger(GitHubInstallationAdoptionService.class);

    private final GitHubInstallationRepository requests;
    private final GitHubInstallations gate;
    private final GitHubInstallationReader github;
    private final GitHubInstallationBinding binding;
    private final WorkspaceSummaryQuery workspaces;
    private final AccountRoleHold roles;
    private final AuditLog audit;
    private final TransactionTemplate transactions;

    GitHubInstallationAdoptionService(
            GitHubInstallationRepository requests,
            GitHubInstallations gate,
            GitHubInstallationReader github,
            GitHubInstallationBinding binding,
            WorkspaceSummaryQuery workspaces,
            AccountRoleHold roles,
            AuditLog audit,
            PlatformTransactionManager transactionManager) {
        this.requests = requests;
        this.gate = gate;
        this.github = github;
        this.binding = binding;
        this.workspaces = workspaces;
        this.roles = roles;
        this.audit = audit;
        this.transactions = new TransactionTemplate(transactionManager);
    }

    @Transactional(readOnly = true)
    public List<GitHubInstallationDTO> list() {
        return described(requests.findAllViews());
    }

    /**
     * Creates the installation's workspace with the admin as its owner, or joins the workspace it already has. A
     * declined installation can be adopted later; an adopted one is decided.
     */
    public GitHubInstallationDTO adopt(long installationId, long adminAccountId) {
        if (requests.findStatus(installationId).isEmpty()) {
            throw notFound();
        }
        GitHubInstallationReader.Installation live = github.read(installationId);
        long accountId = live.accountId();
        long workspaceId = Objects.requireNonNull(transactions.execute(status -> {
            if (!gate.admit(accountId, live.kind())) {
                throw GitHubInstallations.accountNotProcessed();
            }
            requests.lock(installationId);
            GitHubInstallation request =
                    requests.findForUpdate(installationId).orElseThrow(GitHubInstallationAdoptionService::notFound);
            if (request.getStatus() == GitHubInstallationStatus.ADOPTED) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT, "A workspace already uses this installation, or used it before.");
            }
            Long recordedAccountId = request.getAccountId();
            if (request.getAccountType() != live.kind()
                    || (recordedAccountId != null && recordedAccountId != accountId)) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT,
                        "This installation is now on another GitHub account. Ask the account owner to install the app again.");
            }
            Long adopted = binding.adopt(live.data(), live.repositorySelection(), adminAccountId)
                    .orElseThrow(
                            () -> new ResponseStatusException(
                                    HttpStatus.CONFLICT,
                                    "Hephaestus cannot adopt this installation. The workspace of its GitHub account was deleted or is being deleted, or an admin of that workspace disconnected it."));
            // The role was checked when the request came, and it can have changed while GitHub answered.
            // The adoption locked the row of the workspace, so the row of the account comes after it.
            if (roles.hold(adminAccountId) != HeldRole.INSTANCE_ADMIN) {
                throw new AccessForbiddenException(
                        "You are no longer an instance admin, so Hephaestus changed nothing.");
            }
            request.adopt(adminAccountId, accountId, live.login(), adopted, Instant.now());
            if (!audit.adminAction(new AdminAction.InstallationAdopted(adminAccountId, installationId, adopted))) {
                throw new IllegalStateException("The adoption was not audited, so it was not saved");
            }
            return adopted;
        }));
        log.info(
                "Adopted GitHub App installation: installationId={}, workspaceId={}, adminAccountId={}",
                installationId,
                workspaceId,
                adminAccountId);
        return view(installationId);
    }

    /** Declines a pending installation. It stays listed, so an admin can still adopt it. */
    public GitHubInstallationDTO decline(long installationId, long adminAccountId) {
        transactions.executeWithoutResult(status -> {
            GitHubInstallation request =
                    requests.findForUpdate(installationId).orElseThrow(GitHubInstallationAdoptionService::notFound);
            if (request.getStatus() != GitHubInstallationStatus.PENDING) {
                throw new ResponseStatusException(
                        HttpStatus.CONFLICT, "Only an installation that waits for a decision can be declined.");
            }
            request.decline(adminAccountId, Instant.now());
            if (!audit.adminAction(new AdminAction.InstallationDeclined(adminAccountId, installationId))) {
                throw new IllegalStateException("The decline was not audited, so it was not saved");
            }
        });
        log.info(
                "Declined GitHub App installation: installationId={}, adminAccountId={}",
                installationId,
                adminAccountId);
        return view(installationId);
    }

    private GitHubInstallationDTO view(long installationId) {
        return Objects.requireNonNull(transactions.execute(status ->
                        described(requests.findView(installationId).stream().toList())))
                .stream()
                .findFirst()
                .orElseThrow(GitHubInstallationAdoptionService::notFound);
    }

    private List<GitHubInstallationDTO> described(List<View> views) {
        var described = workspaces.findAllByIds(
                views.stream().map(View::workspaceId).filter(Objects::nonNull).toList());
        return views.stream()
                .map(view -> {
                    WorkspaceSummary workspace = view.workspaceId() == null ? null : described.get(view.workspaceId());
                    var outlook = view.status() == GitHubInstallationStatus.ADOPTED
                            ? null
                            : binding.foresee(view.accountId(), view.accountLogin(), view.accountType());
                    return new GitHubInstallationDTO(
                            view.installationId(),
                            view.accountLogin(),
                            view.accountType(),
                            view.status(),
                            view.receivedAt(),
                            view.decidedAt(),
                            outlook == null || view.status() != GitHubInstallationStatus.PENDING
                                    ? null
                                    : outlook.waitsFor(),
                            outlook != null && outlook.joinsWorkspace(),
                            workspace == null ? null : workspace.slug());
                })
                .toList();
    }

    private static ResponseStatusException notFound() {
        return new ResponseStatusException(HttpStatus.NOT_FOUND, "Hephaestus has no record of this installation.");
    }
}
