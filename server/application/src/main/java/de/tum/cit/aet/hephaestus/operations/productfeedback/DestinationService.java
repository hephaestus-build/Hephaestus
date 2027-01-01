package de.tum.cit.aet.hephaestus.operations.productfeedback;

import de.tum.cit.aet.hephaestus.context.commands.spi.ProductFeedbackIssues;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.WorkspaceRepositoryExclusion;
import de.tum.cit.aet.hephaestus.operations.productfeedback.FilingDTOs.ProductFeedbackDestinationsDTO;
import de.tum.cit.aet.hephaestus.operations.productfeedback.FilingDTOs.RepositoryCheck;
import de.tum.cit.aet.hephaestus.operations.productfeedback.FilingDTOs.UpdateProductFeedbackDestinationsDTO;
import de.tum.cit.aet.hephaestus.organizations.workspaces.event.RepositoryExcludedFromWorkspacesEvent;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AdminAction;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** The operator's destination settings, their checks against GitHub, and the public repository's issue snapshot. */
@Service
@ConditionalOnServerRole
@WorkspaceAgnostic("Instance-level product feedback; it belongs to no workspace")
class DestinationService {
    private static final Logger log = LoggerFactory.getLogger(DestinationService.class);

    private final ProductFeedbackDestinationRepository repository;
    private final DestinationSettings settings;
    private final ProductFeedbackFilingRepository filings;
    private final ReportIssues reports;
    private final ProductFeedbackIssues issues;
    private final TransactionTemplate transactions;
    private final AuditLog audit;
    private final Clock clock;
    private final ApplicationEventPublisher events;
    private final ProductFeedbackMeters meters;
    private final WorkspaceRepositoryExclusion exclusion;
    private final ReportHolds holds;

    DestinationService(
            ProductFeedbackDestinationRepository repository,
            DestinationSettings settings,
            ProductFeedbackFilingRepository filings,
            ReportIssues reports,
            ProductFeedbackIssues issues,
            TransactionTemplate transactions,
            AuditLog audit,
            Clock clock,
            ApplicationEventPublisher events,
            ProductFeedbackMeters meters,
            WorkspaceRepositoryExclusion exclusion,
            ReportHolds holds) {
        this.holds = holds;
        this.exclusion = exclusion;
        this.events = events;
        this.meters = meters;
        this.repository = repository;
        this.settings = settings;
        this.filings = filings;
        this.reports = reports;
        this.issues = issues;
        this.transactions = transactions;
        this.audit = audit;
        this.clock = clock;
    }

    ProductFeedbackDestinationsDTO get() {
        ProductFeedbackDestination destination = settings.current();
        Optional<ProductFeedbackIssues.Repository> publicRepository = lookup(destination.getPublicRepository());
        Optional<ProductFeedbackIssues.Repository> privateRepository = lookup(destination.getPrivateRepository());
        Instant now = clock.instant();
        List<UUID> reportIds = destination.getPrivateRepository() == null || destination.isPaused()
                ? List.of()
                : filings.savedForAdmins(FilingService.MOVE_BATCH);
        return new ProductFeedbackDestinationsDTO(
                destination.getPublicRepository(),
                destination.getPrivateRepository(),
                destination.getLlmModelId(),
                destination.getDailyDraftLimit(),
                destination.isPaused(),
                destination.getNoticeVersion(),
                check(destination.getPublicRepository(), publicRepository, false, privateRepository),
                privateRepository
                        .filter(destination::isAnotherRepository)
                        .map(another -> RepositoryCheck.ANOTHER_REPOSITORY)
                        .orElseGet(() ->
                                check(destination.getPrivateRepository(), privateRepository, true, publicRepository)),
                filings.countDraftedSince(now.truncatedTo(ChronoUnit.DAYS)),
                reportIds.size() < FilingService.MOVE_BATCH ? reportIds.size() : filings.countSavedForAdmins(),
                reportIds,
                filings.countByState(FilingState.STOPPED) + reports.countSteps(),
                filings.lastFiledAt().orElse(null),
                filings.oldestWaiting(true)
                        .map(ProductFeedbackFiling::getCreatedAt)
                        .orElse(null),
                destination.getSnapshotAt());
    }

    ProductFeedbackDestinationsDTO update(UpdateProductFeedbackDestinationsDTO request, long accountId) {
        String publicName = blankToNull(request.publicRepository());
        String privateName = blankToNull(request.privateRepository());
        Long privateNativeId = null;
        if (privateName != null) {
            var found = issues.repository(privateName)
                    .orElseThrow(() -> invalid(
                            "The app cannot reach " + privateName + ". Install it there with Issues: read and write."));
            if (!found.isPrivate()) throw invalid(privateName + " is public. The private repository must be private.");
            privateNativeId = found.id();
        }
        if (publicName != null) {
            var found = issues.repository(publicName)
                    .orElseThrow(() -> invalid(
                            "The app cannot reach " + publicName + ". Install it there with Issues: read and write."));
            if (found.isPrivate()) throw invalid(publicName + " is private. The public repository must be public.");
        }
        if (publicName != null && publicName.equalsIgnoreCase(privateName))
            throw invalid("The public and private repositories must differ.");
        Long foundNativeId = privateNativeId;
        transactions.executeWithoutResult(status -> {
            holds.holdAdmin(accountId);
            ProductFeedbackDestination destination = repository
                    .findForUpdate(ProductFeedbackDestination.SINGLETON)
                    .orElseGet(ProductFeedbackDestination::new);
            if (privateName == null && destination.getPrivateRepository() != null) refuseRemovingPrivate();
            boolean publicChanged = !Objects.equals(lower(destination.getPublicRepository()), lower(publicName));
            destination.setPublicRepository(publicName);
            boolean privateChanged = !Objects.equals(lower(destination.getPrivateRepository()), lower(privateName));
            Long storedNativeId = destination.getPrivateRepositoryNativeId();
            // Another repository can have the name by now. A save of another field must not hand it the reports, and
            // free the saved one for the workspaces, so the admin has to accept it.
            Long keptNativeId = privateChanged || storedNativeId == null || request.acceptAnotherRepository()
                    ? foundNativeId
                    : storedNativeId;
            destination.setPrivateRepository(privateName, keptNativeId);
            destination.setLlmModelId(request.llmModelId());
            destination.setDailyDraftLimit(request.dailyDraftLimit());
            destination.setPaused(request.paused());
            if (request.newNoticeVersion()) destination.setNoticeVersion(destination.getNoticeVersion() + 1);
            if (publicChanged) {
                destination.setSnapshot(null);
                destination.setSnapshotAt(null);
            }
            destination.setUpdatedAt(clock.instant());
            destination.setUpdatedByAccountId(accountId);
            repository.save(destination);
            if (!audit.adminAction(new AdminAction.DestinationsChanged(
                    accountId,
                    publicName,
                    privateName,
                    keptNativeId,
                    request.paused(),
                    destination.getNoticeVersion())))
                throw new IllegalStateException("The destination change could not be audited");
        });
        // After the save commits: a failure here must not lose the setting, and the repair run tries again.
        withdraw();
        readPublicIssues();
        return get();
    }

    /** Takes the saved private repository out of the workspaces. Without its ID, nothing proves which one that is. */
    private void withdraw() {
        try {
            var excluded = exclusion.current().orElse(null);
            if (excluded == null) return;
            Long nativeId = excluded.nativeId();
            if (nativeId == null) {
                meters.step("private_repository", "not_withdrawn");
                log.error("Could not take the private repository out of the workspaces: reason=idNotKnown");
                return;
            }
            events.publishEvent(
                    new RepositoryExcludedFromWorkspacesEvent(excluded.kind(), excluded.serverUrl(), nativeId));
        } catch (RuntimeException failure) {
            meters.step("private_repository", "not_withdrawn");
            log.error(
                    "Could not take the private repository out of the workspaces: errorType={}",
                    failure.getClass().getSimpleName());
        }
    }

    /**
     * Repairs what no save covers: a private repository set before this rule existed, a failed run, or a monitor that a
     * workspace committed while the destination was saved. Each run starts from the saved setting, so a replaced
     * repository is no longer touched and can be monitored again. It fills in an ID that is missing, and reports a
     * name that now leads to another repository, but it never changes a stored ID.
     */
    @OrganizationJob
    @Scheduled(fixedDelayString = "PT15M", initialDelayString = "PT1M")
    @SchedulerLock(name = "product-feedback-private-repository", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
    @WorkspaceAgnostic("The repository leaves every workspace that monitors it")
    void keepPrivateRepositoryOutOfWorkspaces() {
        checkPrivateRepository();
        withdraw();
    }

    private void checkPrivateRepository() {
        try {
            ProductFeedbackDestination destination = settings.current();
            String name = destination.getPrivateRepository();
            if (name == null) return;
            var found = issues.repository(name).orElse(null);
            if (found == null) return;
            if (destination.isAnotherRepository(found)) {
                meters.step("private_repository", "another_repository");
                log.error("The name of the private repository leads to another repository, so no report goes there");
            } else if (destination.getPrivateRepositoryNativeId() == null && found.isPrivate()) {
                transactions.executeWithoutResult(status -> repository.fillPrivateRepositoryNativeId(
                        ProductFeedbackDestination.SINGLETON, name, found.id()));
            }
        } catch (RuntimeException failure) {
            // The withdrawal still runs with what is stored, and counts a missing ID.
            log.warn(
                    "Could not check the private repository: errorType={}",
                    failure.getClass().getSimpleName());
        }
    }

    /**
     * Reads the public repository's open issues for duplicate suggestions. A repository that turned private keeps its
     * name in the settings, but its titles must not reach a model that drafts public text.
     */
    @OrganizationJob
    @Scheduled(fixedDelayString = "PT15M", initialDelayString = "PT1M")
    @SchedulerLock(name = "product-feedback-snapshot", lockAtMostFor = "PT10M", lockAtLeastFor = "PT1M")
    @WorkspaceAgnostic("The instance's one destination row; no workspace")
    void refreshSnapshot() {
        readPublicIssues();
    }

    private void readPublicIssues() {
        String name = settings.current().getPublicRepository();
        if (name == null) return;
        try {
            var found = issues.repository(name).orElse(null);
            if (found == null) return;
            if (found.isPrivate()) {
                clearSnapshot(name);
                return;
            }
            var open = issues.openIssues(found, Snapshot.LIMIT).stream()
                    .map(issue -> new Snapshot.Entry(issue.number(), issue.title()))
                    .toList();
            storeSnapshot(name, open);
        } catch (RuntimeException failed) {
            log.warn(
                    "Product feedback snapshot refresh failed: error={}",
                    failed.getClass().getSimpleName());
        }
    }

    private void storeSnapshot(String name, List<Snapshot.Entry> open) {
        transactions.executeWithoutResult(status -> repository.writeSnapshot(
                ProductFeedbackDestination.SINGLETON, name, Snapshot.write(open), clock.instant()));
    }

    private void clearSnapshot(String name) {
        transactions.executeWithoutResult(
                status -> repository.writeSnapshot(ProductFeedbackDestination.SINGLETON, name, null, null));
    }

    private Optional<ProductFeedbackIssues.Repository> lookup(@Nullable String name) {
        if (name == null) return Optional.empty();
        try {
            return issues.repository(name);
        } catch (RuntimeException failed) {
            return Optional.empty();
        }
    }

    private static RepositoryCheck check(
            @Nullable String name,
            Optional<ProductFeedbackIssues.Repository> found,
            boolean mustBePrivate,
            Optional<ProductFeedbackIssues.Repository> other) {
        if (name == null) return RepositoryCheck.UNSET;
        if (found.isEmpty()) return RepositoryCheck.MISSING;
        if (mustBePrivate && !found.get().isPrivate()) return RepositoryCheck.NOT_PRIVATE;
        if (other.isPresent()
                && !owner(found.get().fullName()).equals(owner(other.get().fullName())))
            return RepositoryCheck.DIFFERENT_OWNER;
        if (!mustBePrivate && found.get().isPrivate()) return RepositoryCheck.NOT_PUBLIC;
        return RepositoryCheck.INSTALLED;
    }

    private static String owner(String fullName) {
        return fullName.substring(0, fullName.indexOf('/')).toLowerCase(Locale.ROOT);
    }

    private static @Nullable String blankToNull(@Nullable String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static @Nullable String lower(@Nullable String value) {
        return value == null ? null : value.toLowerCase(Locale.ROOT);
    }

    /**
     * Make private and erasure cleanup move a public issue into the private repository, so it stays while one can.
     * Another private repository can replace it: both read the current one when they move an issue.
     */
    private void refuseRemovingPrivate() {
        long publicIssues = filings.countByStateAndRoute(FilingState.HANDED_OVER, FilingRoute.PUBLIC);
        long erased = reports.countPublicRemovals();
        List<String> needs = new ArrayList<>();
        if (publicIssues > 0)
            needs.add(count(publicIssues, "public issue", "public issues") + " can still be made private");
        if (erased > 0)
            // A removal can also name a publication that may not exist; only its scrub can tell.
            needs.add(count(erased, "erasure cleanup", "erasure cleanups")
                    + " can still find a public issue to move there");
        if (!needs.isEmpty())
            throw invalid("Keep a private repository: " + String.join(", and ", needs)
                    + ". You can replace it with another private repository.");
    }

    private static String count(long n, String one, String many) {
        return n + " " + (n == 1 ? one : many);
    }

    private static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.UNPROCESSABLE_CONTENT, message);
    }
}
