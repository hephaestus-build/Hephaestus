package de.tum.cit.aet.hephaestus.workspaces;

import de.tum.cit.aet.hephaestus.platform.errors.DataIntegrityViolationConstraints;
import de.tum.cit.aet.hephaestus.platform.errors.EntityNotFoundException;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.workspaces.context.WorkspaceContext;
import de.tum.cit.aet.hephaestus.workspaces.dto.UpdateWorkspaceFeaturesRequestDTO;
import de.tum.cit.aet.hephaestus.workspaces.events.WorkspaceCreatedEvent;
import de.tum.cit.aet.hephaestus.workspaces.exception.WorkspaceSlugConflictException;
import de.tum.cit.aet.hephaestus.workspaces.spi.FirstSource;
import de.tum.cit.aet.hephaestus.workspaces.spi.NewWorkspaceBudgets;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Supplier;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Service
@WorkspaceAgnostic("Manages workspaces themselves - the tenant root, not data within workspaces")
public class WorkspaceService {

    private static final Logger log = LoggerFactory.getLogger(WorkspaceService.class);

    // Core repositories
    private final WorkspaceRepository workspaceRepository;
    private final RepositoryToMonitorRepository repositoryToMonitorRepository;

    // Services
    private final WorkspaceSlugService workspaceSlugService;
    private final WorkspaceSettingsService workspaceSettingsService;
    private final MembershipService workspaceMembershipService;
    private final ApplicationEventPublisher events;
    private final NewWorkspaceBudgets newWorkspaceBudgets;

    public WorkspaceService(
            WorkspaceRepository workspaceRepository,
            RepositoryToMonitorRepository repositoryToMonitorRepository,
            WorkspaceSlugService workspaceSlugService,
            WorkspaceSettingsService workspaceSettingsService,
            MembershipService workspaceMembershipService,
            ApplicationEventPublisher events,
            NewWorkspaceBudgets newWorkspaceBudgets) {
        this.workspaceRepository = workspaceRepository;
        this.repositoryToMonitorRepository = repositoryToMonitorRepository;
        this.workspaceSlugService = workspaceSlugService;
        this.workspaceSettingsService = workspaceSettingsService;
        this.workspaceMembershipService = workspaceMembershipService;
        this.events = events;
        this.newWorkspaceBudgets = newWorkspaceBudgets;
    }

    public Optional<Workspace> getWorkspaceBySlug(String slug) {
        return workspaceRepository.findByWorkspaceSlug(slug);
    }

    @Transactional
    public Workspace createWorkspace(
            String rawSlug,
            String displayName,
            String accountLogin,
            AccountType accountType,
            @Nullable Long ownerUserId) {
        return createWorkspaceInTransaction(
                rawSlug, displayName, accountLogin, accountType, () -> ownerAccount(ownerUserId));
    }

    /**
     * The workspace of a provider's installation. It has no owner if no person can be named for the installation.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Workspace createForInstallation(
            String slug,
            String displayName,
            String accountLogin,
            AccountType accountType,
            @Nullable Long ownerAccount) {
        return createWorkspaceInTransaction(slug, displayName, accountLogin, accountType, () -> ownerAccount);
    }

    /**
     * Every team workspace is created here, so each one is announced once and gets what listeners of
     * {@link WorkspaceCreatedEvent} add to a new workspace.
     */
    private Workspace createWorkspaceInTransaction(
            String slug,
            String displayName,
            String accountLogin,
            AccountType accountType,
            Supplier<@Nullable Long> ownerAccount) {
        workspaceSlugService.validate(slug);
        if (accountLogin.length() > Workspace.ACCOUNT_LOGIN_MAX_LENGTH) {
            throw new InvalidInputException("The path of this group or organization is longer than "
                    + Workspace.ACCOUNT_LOGIN_MAX_LENGTH + " characters. Choose one with a shorter path.");
        }

        if (!workspaceSlugService.isAvailable(slug)) {
            throw new WorkspaceSlugConflictException(slug);
        }

        Workspace workspace =
                Workspace.create(slug, displayName, accountLogin, accountType, newWorkspaceBudgets.sharedModelBudget());

        try {
            Workspace saved = workspaceRepository.saveAndFlush(workspace);
            Long owner = ownerAccount.get();
            if (owner != null) {
                workspaceMembershipService.createMembership(saved, owner, Membership.WorkspaceRole.OWNER);
            }
            events.publishEvent(new WorkspaceCreatedEvent(saved.getId()));
            return saved;
        } catch (DataIntegrityViolationException e) {
            // Another workspace can take the slug between the check and the save. The database reserves the slug before
            // it inserts the row. Any other refusal keeps its own cause.
            if (DataIntegrityViolationConstraints.hasName(e, "workspace_slug_reservationPK")
                    || DataIntegrityViolationConstraints.hasName(e, "uc_workspaceslug_col")) {
                throw new WorkspaceSlugConflictException(slug, e);
            }
            throw e;
        }
    }

    /**
     * The workspace of a confirmed source, with its owner and the repositories to follow. It joins the transaction of the
     * caller, so a source that cannot connect also undoes all of them.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public Workspace createWithSource(
            String slug, String displayName, FirstSource.Confirmed source, long ownerAccount) {
        Workspace workspace = createWorkspaceInTransaction(
                slug, displayName, source.account(), source.accountType(), () -> ownerAccount);
        RepositorySelection selection = source.selection();
        if (selection != null) {
            workspace.setRepositorySelection(selection);
        }
        workspaceRepository.save(workspace);
        for (FirstSource.Repository repository : source.repositories()) {
            RepositoryToMonitor monitor = new RepositoryToMonitor();
            monitor.setNameWithOwner(repository.nameWithOwner());
            monitor.setNativeId(repository.nativeId());
            monitor.setWorkspace(workspace);
            repositoryToMonitorRepository.save(monitor);
            workspace.getRepositoriesToMonitor().add(monitor);
        }
        return workspace;
    }

    private long ownerAccount(@Nullable Long ownerUserId) {
        if (ownerUserId == null) {
            throw new IllegalStateException("We could not create this workspace because your account has no connected"
                    + " GitHub or GitLab account. Connect one in User settings, then try"
                    + " again.");
        }
        return workspaceMembershipService.accountIdForUser(ownerUserId);
    }

    @Transactional
    public Workspace updateAccountLogin(Long workspaceId, String accountLogin) {
        Workspace workspace = workspaceRepository
                .findById(workspaceId)
                .orElseThrow(() -> new InvalidInputException("We could not find that workspace. It may have been"
                        + " deleted. Reload the page to see what is"
                        + " current."));

        if (!Objects.equals(workspace.getAccountLogin(), accountLogin)) {
            workspace.setAccountLogin(accountLogin);
            workspace = workspaceRepository.save(workspace);
        }

        return workspace;
    }

    public Workspace updatePublicActivity(WorkspaceContext workspaceContext, PublicActivityChoice choice) {
        return workspaceSettingsService.updatePublicActivity(workspaceContext.id(), choice);
    }

    public Workspace updateFeatures(WorkspaceContext workspaceContext, UpdateWorkspaceFeaturesRequestDTO request) {
        Workspace workspace = requireWorkspace(requireSlug(workspaceContext));
        return workspaceSettingsService.updateFeatures(workspace.getId(), request);
    }

    @Transactional
    public Workspace renameSlug(Long workspaceId, String newSlug) {
        workspaceSlugService.validate(newSlug);

        Workspace workspace = workspaceRepository
                .findByIdForUpdate(workspaceId)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", workspaceId.toString()));

        String currentSlug = workspace.getWorkspaceSlug();

        if (currentSlug.equals(newSlug)) {
            log.debug("Skipped workspace rename: reason=slugUnchanged, workspaceId={}", workspaceId);
            return workspace;
        }

        if (!workspaceSlugService.isAvailable(newSlug)) {
            throw new WorkspaceSlugConflictException(newSlug);
        }

        workspaceSlugService.recordRename(workspace, currentSlug, newSlug);

        workspace.setWorkspaceSlug(newSlug);
        Workspace saved;
        try {
            saved = workspaceRepository.saveAndFlush(workspace);
        } catch (DataIntegrityViolationException exception) {
            throw new WorkspaceSlugConflictException(newSlug, exception);
        }

        log.info("Renamed workspace: workspaceId={}", workspaceId);

        return saved;
    }

    private Workspace requireWorkspace(String slug) {
        if (slug == null || slug.isBlank()) {
            throw new IllegalArgumentException("Workspace slug must not be blank.");
        }
        return workspaceRepository
                .findByWorkspaceSlug(slug)
                .orElseThrow(() -> new EntityNotFoundException("Workspace", slug));
    }

    private String requireSlug(WorkspaceContext workspaceContext) {
        Objects.requireNonNull(workspaceContext, "WorkspaceContext must not be null");
        String slug = workspaceContext.slug();
        if (slug == null || slug.isBlank()) {
            throw new IllegalArgumentException("Workspace context slug must not be blank.");
        }
        return slug;
    }
}
