package de.tum.cit.aet.hephaestus.work.scm.github.installation.adoption;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.GitProviderRegistry;
import de.tum.cit.aet.hephaestus.accounts.identity.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataCopyFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonDataWriteFence;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonIdentity;
import de.tum.cit.aet.hephaestus.connections.api.ConnectionQueries;
import de.tum.cit.aet.hephaestus.connections.api.IntegrationRef;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.workspaces.WorkspaceProperties;
import de.tum.cit.aet.hephaestus.workspaces.spi.WorkspaceSummaryQuery;
import java.util.List;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

/**
 * Decides whether a GitHub App installation without a workspace may get one now, and records it for an instance
 * admin when it may not. Under {@code ADMIN_ONLY} only an instance admin's adoption creates a workspace. It
 * also decides whether an installation that has a workspace waits for a person to connect it again.
 */
@Service
@ConditionalOnServerRole
public class GitHubInstallationRequests {

    private static final Logger log = LoggerFactory.getLogger(GitHubInstallationRequests.class);
    static final String GITHUB_SERVER_URL = "https://github.com";

    private final GitHubInstallationRequestRepository requests;
    private final WorkspaceProperties workspaceProperties;
    private final GitProviderRegistry providers;
    private final PersonDataWriteFence fence;
    private final PersonDataCopyFence copies;
    private final WorkspaceSummaryQuery workspaces;
    private final ConnectionQueries connections;
    private final GitHubInstallationReports reports;

    public GitHubInstallationRequests(
            GitHubInstallationRequestRepository requests,
            WorkspaceProperties workspaceProperties,
            GitProviderRegistry providers,
            PersonDataWriteFence fence,
            PersonDataCopyFence copies,
            WorkspaceSummaryQuery workspaces,
            ConnectionQueries connections,
            GitHubInstallationReports reports) {
        this.requests = requests;
        this.workspaceProperties = workspaceProperties;
        this.providers = providers;
        this.fence = fence;
        this.copies = copies;
        this.workspaces = workspaces;
        this.connections = connections;
        this.reports = reports;
    }

    /** Whether a new installation waits for an instance admin instead of creating its workspace. */
    public boolean requiresApproval() {
        return workspaceProperties.creationPolicy() == WorkspaceProperties.CreationPolicy.ADMIN_ONLY;
    }

    /** Whether the workspace's connection to the installation waits for a person to connect it again. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean awaitsPerson(long workspaceId, long installationId) {
        return waits(workspaceId, installationId);
    }

    private boolean waits(long workspaceId, long installationId) {
        return connections
                .findReferenced(new IntegrationRef(IntegrationKind.GITHUB, workspaceId, Long.toString(installationId)))
                .filter(connection -> !connection.state().admitsAutomaticBind())
                .isPresent();
    }

    /** Whether the installation waits for a person and GitHub's reports on it do not change the workspace meanwhile. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean isOutOfUse(long workspaceId, long installationId) {
        return waits(workspaceId, installationId) && !reports.appliesTo(workspaceId, installationId);
    }

    /** An adopted installation got its one workspace from the admin; an event never creates another. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean isAdopted(long installationId) {
        return requests.findStatus(installationId)
                .filter(status -> status == GitHubInstallationRequestStatus.ADOPTED)
                .isPresent();
    }

    /**
     * Records the installation for an instance admin, once. A personal account's login is personal data, so a
     * person whose data Hephaestus no longer processes is not recorded.
     *
     * @return whether the installation is recorded
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean recordPending(
            long installationId, @Nullable Long accountId, String accountLogin, GitHubInstallationAccountKind kind) {
        return record(installationId, accountId, accountLogin, kind);
    }

    private boolean record(
            long installationId, @Nullable Long accountId, String accountLogin, GitHubInstallationAccountKind kind) {
        if (!admitAccount(accountId, kind)) {
            log.info("Skipped installation record: reason=accountNotAdmitted, installationId={}", installationId);
            return false;
        }
        requests.recordPending(installationId, accountId, accountLogin, kind.name());
        return true;
    }

    /**
     * Admits an adoption: holds the copy fence, and for a personal account its person-data write fence, until the
     * caller's transaction ends. An erasure takes the copy fence and then the account's fence, and provisioning takes
     * the copy fence later in the adoption, so the adoption takes it first (#6190). A record without an adoption takes
     * no copy fence, so it does not wait for an erasure's whole pass.
     */
    boolean admit(@Nullable Long accountId, GitHubInstallationAccountKind kind) {
        copies.holdForCapture();
        return admitAccount(accountId, kind);
    }

    /** Holds a personal account's person-data write fence until the caller's transaction ends. */
    private boolean admitAccount(@Nullable Long accountId, GitHubInstallationAccountKind kind) {
        if (kind == GitHubInstallationAccountKind.ORGANIZATION) {
            return true;
        }
        if (accountId == null) {
            return false;
        }
        long providerId = providers
                .findProviderId("GITHUB", GITHUB_SERVER_URL)
                .orElseThrow(() -> new IllegalStateException("GitHub is not set up on this instance."));
        return fence.holdForWrite(List.of(new PersonIdentity(providerId, accountId.toString(), null)));
    }

    /**
     * The allowed-organizations filter limits what Hephaestus syncs, not what an instance admin can see: an installation
     * that it filters out and that has no workspace still waits for the admin's decision.
     */
    @Transactional
    public void recordFiltered(
            long installationId, @Nullable Long accountId, String accountLogin, GitHubInstallationAccountKind kind) {
        if (requiresApproval()
                && workspaces.findStateByInstallationId(installationId).isEmpty()) {
            record(installationId, accountId, accountLogin, kind);
        }
    }

    static ResponseStatusException accountNotProcessed() {
        return new ResponseStatusException(
                HttpStatus.CONFLICT, "Hephaestus no longer processes the personal data of this GitHub account.");
    }

    /**
     * Locks the installation's record for an uninstall, before the uninstall looks for its workspace. An adoption holds
     * the same lock while it creates the workspace, so an uninstall either finds that workspace or finds no record to
     * adopt.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lockForUninstall(long installationId) {
        requests.findForUpdate(installationId);
    }

    /** The decision on an installation, if Hephaestus recorded it. */
    @Transactional(propagation = Propagation.MANDATORY)
    public Optional<GitHubInstallationRequestStatus> status(long installationId) {
        return requests.findStatus(installationId);
    }

    /** An uninstalled installation that no admin adopted leaves nothing to decide. */
    @Transactional
    public void forgetUnadopted(long installationId) {
        requests.deleteUnadopted(installationId);
    }
}
