package de.tum.cit.aet.hephaestus.context.integrations.git.sync;

import de.tum.cit.aet.hephaestus.accounts.identities.spi.IdentityProviderLookup;
import de.tum.cit.aet.hephaestus.accounts.identities.spi.IntegrationKind;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnection;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections;
import de.tum.cit.aet.hephaestus.context.connections.connection.ActiveConnections.ConnectionStatus;
import de.tum.cit.aet.hephaestus.context.connections.connection.ConnectionProblemType;
import de.tum.cit.aet.hephaestus.context.connections.connection.CredentialUnreadableException;
import de.tum.cit.aet.hephaestus.context.connections.integrations.AuthMode;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.domain.stored.StoredWorkReader;
import de.tum.cit.aet.hephaestus.context.entities.items.scm.metrics.ScmMetrics;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryScopeProvider;
import de.tum.cit.aet.hephaestus.context.entities.items.spi.RepositoryScopeProvider.Scope;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitIdentityProvider;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitIdentityProvider.Answer;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitIdentityProvider.Question;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitIdentityResolutionProperties;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitIdentityResolutionService;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitIdentityStop.CredentialLost;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitIdentityStop.Pause;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CommitRemovals;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.CredentialGeneration;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.GitAccountQuestionRepository;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.GitAccountQuestionRepository.CommitRepositoryRow;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.GitAccountQuestionRepository.PendingEmail;
import de.tum.cit.aet.hephaestus.context.integrations.git.entities.GitAccountQuestionRepository.PendingRepository;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.security.MissingCredentialKeyException;
import de.tum.cit.aet.hephaestus.platform.tenancy.InstallationJob;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationJobs;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import io.micrometer.core.instrument.MeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Collectors;
import lombok.extern.slf4j.Slf4j;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Corrects commit links from the provider's own answer. Each run skips paused credentials and processes one batch that the
 * provider can read, through another scope when a credential is paused or lost. The last attempt goes only when the
 * provider replied and its reply did not settle the email. The queue survives a restart. No
 * transaction is open during a provider call.
 */
@Slf4j
@Component
@ConditionalOnServerRole
@ConditionalOnProperty(
        prefix = "hephaestus.commit-identity-resolution",
        name = "enabled",
        havingValue = "true",
        matchIfMissing = true)
@Profile("!specs & !cds-training")
@WorkspaceAgnostic("The queue spans shared commit rows; each statement names its own reason")
public class CommitIdentityResolutionJob {

    static final int MAX_ATTEMPTS = 5;

    /** The longest that a provider's deadline holds an email, so a wrong reset cannot park the queue for good. */
    static final Duration MAX_DEFERRAL = Duration.ofDays(1);

    /** One pass of the job: a deadline shorter than that would bring the same email back first at the next pass. */
    static final Duration MIN_DEFERRAL = Duration.ofMinutes(5);

    /** A person can add an address to their account after a commit. */
    static final Duration ASK_AGAIN_AFTER = Duration.ofDays(1);

    /** Bound repository batch reads. A stored pause takes no read slot. */
    static final int MAX_READS_PER_RUN = 50;

    private record Turn(int reads, boolean complete) {}

    private final GitAccountQuestionRepository resolutions;
    private final ProviderCredentialPauseRepository pauses;
    private final CommitIdentityResolutionService service;
    private final CommitRemovals erasure;
    private final IdentityProviderLookup origins;
    private final CommitIdentityResolutionProperties properties;
    private final List<CommitIdentityProvider> providers;
    private final List<RepositoryScopeProvider> scopes;
    private final ActiveConnections connections;
    private final ConnectionStatus connectionStatus;
    private final StoredWorkReader stored;
    private final OrganizationJobs organizations;
    private final MeterRegistry meterRegistry;
    private final AtomicLong pending;
    private final AtomicLong waitingForConnection;

    public CommitIdentityResolutionJob(
            GitAccountQuestionRepository resolutions,
            ProviderCredentialPauseRepository pauses,
            CommitIdentityResolutionService service,
            CommitRemovals erasure,
            IdentityProviderLookup origins,
            CommitIdentityResolutionProperties properties,
            List<CommitIdentityProvider> providers,
            List<RepositoryScopeProvider> scopes,
            ActiveConnections connections,
            ConnectionStatus connectionStatus,
            StoredWorkReader stored,
            OrganizationJobs organizations,
            MeterRegistry meterRegistry) {
        this.organizations = organizations;
        this.resolutions = resolutions;
        this.pauses = pauses;
        this.service = service;
        this.erasure = erasure;
        this.origins = origins;
        this.properties = properties;
        this.providers = providers;
        this.scopes = scopes;
        this.connections = connections;
        this.connectionStatus = connectionStatus;
        this.stored = stored;
        this.meterRegistry = meterRegistry;
        // Created at 0: increase() ignores the first sample, so a counter born at its first loss would hide that loss.
        meterRegistry.counter(ScmMetrics.COMMIT_IDENTITY_RESOLUTIONS, "outcome", "unanswered");
        meterRegistry.counter(ScmMetrics.COMMIT_IDENTITY_RESOLUTIONS, "outcome", "deferred");
        this.pending = meterRegistry.gauge(ScmMetrics.COMMIT_IDENTITY_PENDING, new AtomicLong());
        this.waitingForConnection =
                meterRegistry.gauge(ScmMetrics.COMMIT_IDENTITY_WAITING_FOR_CONNECTION, new AtomicLong());
    }

    /** Measure before the first scrape, after the organization directory is available. */
    @EventListener(ApplicationReadyEvent.class)
    @InstallationJob("Only the sum of the separately bound queue counts is installation-wide.")
    public void measureAtStartup() {
        visitOrganizations(false);
    }

    @InstallationJob("One scheduler lock covers all organizations, each with a separate queue and credential set.")
    @Scheduled(fixedDelayString = "PT5M", initialDelayString = "PT2M")
    @SchedulerLock(name = "commit-identity-resolution", lockAtMostFor = "PT30M", lockAtLeastFor = "PT1M")
    public void run() {
        visitOrganizations(true);
    }

    private record Counts(long pending, long waiting) {}

    private void visitOrganizations(boolean resolve) {
        long askable = 0;
        long waiting = 0;
        RuntimeException failure = null;
        for (var organization : organizations.active()) {
            try {
                var counts = organization.bind().call(() -> visit(resolve));
                askable += counts.pending();
                waiting += counts.waiting();
            } catch (RuntimeException error) {
                if (failure == null) failure = error;
                else if (!failure.equals(error)) failure.addSuppressed(error);
            }
        }
        // Never publish the subtotal of a failed pass as a shrinking queue.
        if (failure != null) throw failure;
        pending.set(askable);
        waitingForConnection.set(waiting);
    }

    private Counts visit(boolean resolve) {
        if (resolve) queueUnlinkedPeople();
        var queue = resolutions.findPendingRepositories();
        var monitoring = monitoringScopes(queue);
        var withoutConnection = withoutConnection(queue, monitoring);
        if (!resolve) return measure(queue, withoutConnection);
        Map<CredentialGeneration, Instant> pausedThisRun = new HashMap<>();
        Set<Long> lostThisRun = new HashSet<>();
        int remaining = MAX_READS_PER_RUN;
        for (var repository : queue) {
            if (withoutConnection.contains(repository.getRepositoryId())) continue;
            var scopeIds = monitoring.getOrDefault(repository.getRepositoryId(), List.of());
            if (!repository.isDue() && everyScopePaused(scopeIds)) continue;
            var turn = resolve(repository, scopeIds, remaining, pausedThisRun, lostThisRun);
            remaining -= turn.reads();
            if (turn.complete() || remaining == 0) break;
        }
        return measure(resolutions.findPendingRepositories(), withoutConnection);
    }

    /** Before the queue is read, so that this run already sees the new questions. They go behind the older ones. */
    private void queueUnlinkedPeople() {
        for (var provider : providers) queueUnlinkedPeople(provider);
    }

    private void queueUnlinkedPeople(CommitIdentityProvider provider) {
        var serverIds = origins.findIdsByType(provider.kind().scmProviderType());
        if (serverIds.isEmpty()) return;
        boolean everyActor = provider.asksAboutEveryActor();
        var repositories = resolutions.findRepositoriesWithUnlinkedPeople(serverIds, everyActor);
        var withoutConnection = withoutConnection(repositories, monitoringScopes(repositories));
        var readable = repositories.stream()
                .map(CommitRepositoryRow::getRepositoryId)
                .filter(repositoryId -> !withoutConnection.contains(repositoryId))
                .toList();
        if (readable.isEmpty()) return;
        int queued = resolutions.queueUnlinkedPeople(
                readable, everyActor, Instant.now().minus(ASK_AGAIN_AFTER));
        if (queued > 0) log.info("Queued people of commits for the provider's answer: count={}", queued);
    }

    /** The scopes that monitor each of these repositories, by the id of the repository. */
    private Map<Long, List<Scope>> monitoringScopes(List<? extends CommitRepositoryRow> queue) {
        Map<Long, List<Scope>> monitoring = new HashMap<>();
        queue.stream()
                .collect(Collectors.groupingBy(CommitRepositoryRow::getServerId))
                .forEach((serverId, repositories) -> {
                    var nativeIds = repositories.stream()
                            .map(CommitRepositoryRow::getNativeId)
                            .toList();
                    // A server belongs to one tool, so no two answers name the same repository.
                    var ofProvider = new HashMap<Long, List<Scope>>();
                    scopes.forEach(tool -> ofProvider.putAll(tool.getActiveScopesForRepositories(serverId, nativeIds)));
                    repositories.forEach(repository -> monitoring.put(
                            repository.getRepositoryId(),
                            ofProvider.getOrDefault(repository.getNativeId(), List.of())));
                });
        return monitoring;
    }

    /** The repositories that no usable connection reads. Their emails wait, and they hold up no other repository. */
    private Set<Long> withoutConnection(List<? extends CommitRepositoryRow> queue, Map<Long, List<Scope>> monitoring) {
        Map<Scope, Optional<ActiveConnection>> usable = new HashMap<>();
        var originById = origins.requireByIds(
                queue.stream().map(CommitRepositoryRow::getServerId).collect(Collectors.toSet()));
        return queue.stream()
                .filter(repository -> provider(originOf(originById, repository)).isEmpty()
                        || monitoring.getOrDefault(repository.getRepositoryId(), List.of()).stream()
                                .noneMatch(scopeId -> usable.computeIfAbsent(
                                                scopeId,
                                                id -> OrganizationJobs.workspace(id.workspaceId())
                                                        .call(() -> usableConnection(id)))
                                        .filter(connection -> reads(connection, originOf(originById, repository)))
                                        .isPresent()))
                .map(CommitRepositoryRow::getRepositoryId)
                .collect(Collectors.toSet());
    }

    private static Counts measure(List<PendingRepository> queue, Set<Long> withoutConnection) {
        long waiting = 0;
        long askable = 0;
        for (var repository : queue) {
            if (withoutConnection.contains(repository.getRepositoryId())) waiting += repository.getEmails();
            else askable += repository.getEmails();
        }
        return new Counts(askable, waiting);
    }

    private static IdentityProviderLookup.Provider originOf(
            Map<Long, IdentityProviderLookup.Provider> originById, CommitRepositoryRow repository) {
        return Objects.requireNonNull(originById.get(repository.getServerId()));
    }

    private Optional<CommitIdentityProvider> provider(IdentityProviderLookup.Provider origin) {
        return providers.stream()
                .filter(candidate -> candidate.kind().equals(IntegrationKind.of(origin.type())))
                .findFirst();
    }

    /** Deferred emails need a turn only after a new scope or a rotated credential can read them. */
    private boolean everyScopePaused(List<Scope> monitoring) {
        var byWorkspace = monitoring.stream()
                .collect(Collectors.groupingBy(
                        Scope::workspaceId, Collectors.mapping(Scope::connectionId, Collectors.toSet())));
        return byWorkspace.entrySet().stream()
                .allMatch(entry -> OrganizationJobs.workspace(entry.getKey())
                        .call(() -> pauses.countPausedScopes(entry.getKey(), entry.getValue())
                                == entry.getValue().size()));
    }

    private Turn resolve(
            PendingRepository repository,
            List<Scope> scopeIds,
            int budget,
            Map<CredentialGeneration, Instant> pausedThisRun,
            Set<Long> lostThisRun) {
        var stored = this.stored.repository(repository.getRepositoryId()).orElse(null);
        // Removed since the queue was read, and its questions with it.
        if (stored == null) return new Turn(0, false);
        var origin = origins.findById(repository.getServerId()).orElseThrow();
        var provider = provider(origin).orElseThrow();
        var triedConnections = new HashSet<Long>();
        List<PendingEmail> unanswered = List.of();
        boolean credentialLost = false;
        boolean outage = false;
        int reads = 0;
        while (true) {
            var candidates = scopeIds.stream()
                    .flatMap(
                            scopeId -> OrganizationJobs.workspace(scopeId.workspaceId())
                                    .call(() -> access(scopeId, origin, pausedThisRun))
                                    .stream())
                    .toList();
            var selected = candidates.stream()
                    .filter(access -> access.pausedUntil() == null
                            && !triedConnections.contains(access.connection().connectionId())
                            && !lostThisRun.contains(access.connection().connectionId()))
                    .findFirst()
                    .orElse(null);
            if (selected == null) {
                var waiting = reads == 0 ? pendingEmails(repository, false) : unanswered;
                postpone(repository, waiting, candidates, credentialLost, outage);
                return new Turn(reads, false);
            }
            if (reads == budget) return new Turn(reads, false);
            if (reads == 0) unanswered = pendingEmails(repository, true);
            if (unanswered.isEmpty()) return new Turn(reads, false);

            var questions = unanswered.stream()
                    .filter(email -> email.getEmail() != null)
                    .map(CommitIdentityResolutionJob::question)
                    .collect(Collectors.toCollection(LinkedHashSet::new));
            triedConnections.add(selected.connection().connectionId());
            reads++;
            var owner = OrganizationJobs.workspace(selected.scopeId());
            var batch = owner.call(() -> provider.answer(
                    stored.path(), repository.getServerId(), selected.scopeId(), selected.connection(), questions));
            var stop = batch.stop();
            if (stop instanceof Pause pause) {
                var generation = pause.credential();
                boolean alreadyStored = pause.cause() == Pause.Cause.ALREADY_STORED;
                outage |= pause.isOutage();
                Instant until = alreadyStored ? pause.until() : bounded(pause.until());
                if (alreadyStored
                        || owner.call(() -> pauses.pause(
                                        selected.scopeId(), generation.connectionId(), generation.generation(), until))
                                > 0) {
                    pausedThisRun.put(generation, until);
                }
            }
            if (stop instanceof CredentialLost) {
                credentialLost = true;
                lostThisRun.add(selected.connection().connectionId());
            }
            boolean hadDueWork = unanswered.stream().anyMatch(PendingEmail::isDue);
            // A lost credential never had its say, so no later read of this turn charges its emails an attempt.
            unanswered = applyAnswers(repository, unanswered, batch.answers(), stop == null && !credentialLost);
            // Silence then ends neither the turn nor the run: the attempts stay, so this repository would be first
            // again.
            if (unanswered.isEmpty() || (stop == null && hadDueWork && !credentialLost)) {
                return new Turn(reads, !(stop instanceof Pause));
            }
        }
    }

    /** No connection can answer these emails now. They keep their attempts, except after an outage. */
    private void postpone(
            PendingRepository repository,
            List<PendingEmail> waiting,
            List<RepositoryAccess> candidates,
            boolean credentialLost,
            boolean outage) {
        if (!candidates.isEmpty() && candidates.stream().allMatch(access -> access.pausedUntil() != null)) {
            candidates.stream()
                    .min(Comparator.comparing(access -> Objects.requireNonNull(access.pausedUntil())))
                    .ifPresent(access -> defer(repository, waiting, access, outage));
        } else if (credentialLost) {
            // No deadline: the next run asks again if the connection is usable by then.
            countDeferred(waiting.stream().filter(PendingEmail::isDue).count());
        }
    }

    private List<PendingEmail> pendingEmails(PendingRepository repository, boolean includeDeferred) {
        return resolutions.findPendingEmails(repository.getRepositoryId(), properties.batchSize(), includeDeferred);
    }

    private List<PendingEmail> applyAnswers(
            PendingRepository repository,
            List<PendingEmail> emails,
            Map<Question, Answer> answers,
            boolean chargeSilence) {
        List<PendingEmail> unanswered = new ArrayList<>();
        for (var email : emails) {
            if (email.getEmail() == null) {
                count(service.endErased(email.getId()));
                continue;
            }
            var answer = answers.get(question(email));
            if (answer == null && (!email.isDue() || !chargeSilence)) {
                unanswered.add(email);
                continue;
            }
            apply(repository, email, answer);
        }
        return unanswered;
    }

    private Optional<RepositoryAccess> access(
            Scope scope, IdentityProviderLookup.Provider origin, Map<CredentialGeneration, Instant> pausedThisRun) {
        long scopeId = scope.workspaceId();
        return usableConnection(scope)
                .filter(connection -> reads(connection, origin))
                .map(connection -> {
                    var generation = CredentialGeneration.of(connection.fencingToken());
                    Instant paused = pausedThisRun.get(generation);
                    if (paused == null) {
                        paused = pauses.pausedUntil(scopeId, generation.connectionId(), generation.generation())
                                .orElse(null);
                    }
                    return new RepositoryAccess(scopeId, connection, generation, paused);
                });
    }

    private static boolean reads(ActiveConnection connection, IdentityProviderLookup.Provider origin) {
        return connection.kind().equals(IntegrationKind.of(origin.type()))
                && origin.server().equals(connection.server());
    }

    /** The connection of the scope, unless it is paused or the provider refused its credential. */
    private Optional<ActiveConnection> usableConnection(Scope scope) {
        try {
            return connections
                    .findForRequests(scope.workspaceId(), scope.connectionId())
                    .filter(connection ->
                            !connection.has(ConnectionProblemType.CREDENTIAL_REFUSED) && !connection.paused())
                    .filter(connection -> connection.authMode() == AuthMode.INSTALLATION_APP
                            || connectionStatus.hasToken(scope.workspaceId(), scope.connectionId()));
        } catch (CredentialUnreadableException | MissingCredentialKeyException ignored) {
            // The connection records the unreadable credential. Another workspace may still have access.
            return Optional.empty();
        }
    }

    private record RepositoryAccess(
            long scopeId,
            ActiveConnection connection,
            CredentialGeneration generation,
            @Nullable Instant pausedUntil) {}

    private void defer(
            PendingRepository repository, List<PendingEmail> waiting, RepositoryAccess access, boolean outage) {
        var due = waiting.stream()
                .filter(PendingEmail::isDue)
                .map(PendingEmail::getId)
                .toList();
        if (due.isEmpty()) return;
        var generation = access.generation();
        Instant until = Objects.requireNonNull(access.pausedUntil());
        resolutions.defer(due, generation.connectionId(), generation.generation(), until, outage, MAX_ATTEMPTS);
        countDeferred(due.size());
        log.info(
                "Deferred commit link correction until the provider's deadline: repositoryId={}, emails={}, until={}",
                repository.getRepositoryId(),
                due.size(),
                until);
    }

    private void countDeferred(long emails) {
        meterRegistry
                .counter(ScmMetrics.COMMIT_IDENTITY_RESOLUTIONS, "outcome", "deferred")
                .increment((double) emails);
    }

    private static Instant bounded(Instant until) {
        Instant now = Instant.now();
        Instant earliest = now.plus(MIN_DEFERRAL);
        Instant latest = now.plus(MAX_DEFERRAL);
        return until.isBefore(earliest) ? earliest : until.isAfter(latest) ? latest : until;
    }

    private void apply(PendingRepository repository, PendingEmail email, @Nullable Answer answer) {
        if (answer == null) {
            miss(email);
            return;
        }
        CommitIdentityResolutionService.Result result;
        try {
            boolean erased = answer instanceof Answer.NoAccount
                    && erasure.erasedAddress(repository.getServerId(), Objects.requireNonNull(email.getEmail()));
            result = settle(repository, email, erased ? new Answer.Erased() : answer);
            if (result.equals(CommitIdentityResolutionService.PERSON_ERASED)) {
                result = settle(repository, email, new Answer.Erased());
            }
        } catch (RuntimeException exception) {
            log.warn(
                    "Commit identity correction failed: resolutionId={}, cause={}",
                    email.getId(),
                    exception.getClass().getSimpleName());
            // The provider did answer, so a failure to store the answer never spends the last attempt.
            result = email.getAttempts() + 1 < MAX_ATTEMPTS
                    ? service.miss(email.getId(), email.getAttempts(), MAX_ATTEMPTS)
                    : new CommitIdentityResolutionService.Result("retry", 0);
        }
        count(result);
    }

    private CommitIdentityResolutionService.Result settle(
            PendingRepository repository, PendingEmail email, Answer answer) {
        if (answer instanceof Answer.Erased) {
            // The commit of the question goes last, with the answer: a stop before it asks the provider again.
            int cleared = erasure.removeEmailExcept(
                    repository.getServerId(), Objects.requireNonNull(email.getEmail()), email.getCommitId());
            meterRegistry.counter(ScmMetrics.COMMIT_IDENTITY_LINK_CHANGES).increment(cleared);
        }
        return service.apply(
                email.getId(),
                repository.getRepositoryId(),
                repository.getServerId(),
                Objects.requireNonNull(email.getEmail()),
                answer);
    }

    private void miss(PendingEmail email) {
        count(service.miss(email.getId(), email.getAttempts(), MAX_ATTEMPTS));
    }

    private void count(CommitIdentityResolutionService.Result result) {
        meterRegistry
                .counter(ScmMetrics.COMMIT_IDENTITY_RESOLUTIONS, "outcome", result.outcome())
                .increment();
        meterRegistry.counter(ScmMetrics.COMMIT_IDENTITY_LINK_CHANGES).increment(result.changedLinks());
    }

    private static Question question(PendingEmail email) {
        return new Question(email.getSha(), Objects.requireNonNull(email.getEmail()));
    }
}
