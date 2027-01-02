package de.tum.cit.aet.hephaestus.platform.audit.auth;

import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditAccounts;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditCaller;
import de.tum.cit.aet.hephaestus.platform.audit.spi.ConfigAuditActorRefDTO;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.web.TimeIdCursor;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Stream;
import org.jspecify.annotations.Nullable;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Read side of the {@code auth_event} audit log for the instance-admin viewer. Thin query service so
 * the controller delegates rather than touching the repository directly. Auth events are
 * account/system-scoped (not workspace-scoped), hence {@link WorkspaceAgnostic}.
 *
 * <p>Resolves the subject + actor account ids on a page to human identities in a single batch lookup,
 * so the viewer shows names/emails rather than bare primary keys. Audit rows outlive accounts (deletion,
 * GDPR redaction), so a missing account resolves to {@code null} and the UI falls back to the id.
 */
@ConditionalOnServerRole
@Service
@WorkspaceAgnostic("Auth audit events are account/system-scoped, not workspace-scoped")
public class AuthAuditService {

    private static final Comparator<AuthEvent> NEWEST_FIRST = Comparator.comparing(
                    (AuthEvent event) -> event.getId().getOccurredAt())
            .thenComparing(event -> event.getId().getId())
            .reversed();

    private final AuthEventRepository authEventRepository;
    private final AuditCaller caller;
    private final AuditAccounts accounts;

    public AuthAuditService(AuthEventRepository authEventRepository, AuditAccounts accounts, AuditCaller caller) {
        this.caller = caller;
        this.authEventRepository = authEventRepository;
        this.accounts = accounts;
    }

    /** Audit-viewer filters; every field null = unfiltered. */
    public record Filter(
            @Nullable Long accountId,
            @Nullable Long actingAccountId,
            @Nullable List<AuthEvent.EventType> eventTypes,
            @Nullable List<AuthEvent.Result> results,
            @Nullable Instant from,
            @Nullable Instant to) {
        /**
         * Hibernate cannot bind an empty {@code IN} list, and an empty selection means the same thing
         * as an absent one, so both collapse to null before reaching the query.
         */
        public Filter {
            eventTypes = nullIfEmpty(eventTypes);
            results = nullIfEmpty(results);
        }

        private boolean matches(AuthEvent event) {
            Instant at = event.getId().getOccurredAt();
            return (eventTypes == null || eventTypes.contains(event.getEventType()))
                    && (results == null || results.contains(event.getResult()))
                    && (from == null || !at.isBefore(from))
                    && (to == null || at.isBefore(to));
        }

        private static <T> @Nullable List<T> nullIfEmpty(@Nullable List<T> values) {
            return values == null || values.isEmpty() ? null : values;
        }
    }

    /** Fields that the authorized viewer and its CSV export can read. */
    public interface Event {
        AuthEvent.Id getId();

        AuthEvent.EventType getEventType();

        AuthEvent.Result getResult();

        @Nullable
        Long getAccountId();

        @Nullable
        Long getActingAccountId();

        @Nullable
        String getFailureReason();

        @Nullable
        Long getWorkspaceId();

        @Nullable
        String getIpInet();

        @Nullable
        String getUserAgent();

        @Nullable
        String getDetails();

        boolean isElevatedViaInstanceAdmin();

        @Nullable
        Long getEmergencyAccessId();
    }

    /** A page of audit events plus the resolved identities for the accounts referenced on that page. */
    public record AuditPage(List<? extends Event> events, Map<Long, ConfigAuditActorRefDTO> identities) {}

    /** Up to {@code limit} auth events newest-first after {@code after}, with their account identities resolved. */
    @Transactional(readOnly = true)
    public AuditPage list(Filter filter, @Nullable TimeIdCursor after, int limit) {
        List<AuthEvent> own = caller.isOrganizationAdmin()
                ? authEventRepository.findForAdmin(
                        filter.accountId(),
                        filter.actingAccountId(),
                        filter.eventTypes(),
                        filter.results(),
                        filter.from(),
                        filter.to(),
                        after == null ? null : after.at(),
                        after == null ? null : after.id(),
                        PageRequest.ofSize(limit))
                : List.of();
        List<AuthEvent> events = Stream.concat(
                        own.stream(),
                        restoreHolds(filter).stream().filter(event -> after == null || follows(event, after)))
                .sorted(NEWEST_FIRST)
                .limit(limit)
                .toList();
        Set<Long> ids = new HashSet<>();
        for (AuthEvent e : events) {
            if (e.getAccountId() != null) {
                ids.add(e.getAccountId());
            }
            if (e.getActingAccountId() != null) {
                ids.add(e.getActingAccountId());
            }
        }
        return new AuditPage(events, accounts.auditIdentities(ids));
    }

    /** How many auth events the filter matches. */
    @Transactional(readOnly = true)
    public long count(Filter filter) {
        long own = !caller.isOrganizationAdmin()
                ? 0
                : authEventRepository.countForAdmin(
                        filter.accountId(),
                        filter.actingAccountId(),
                        filter.eventTypes(),
                        filter.results(),
                        filter.from(),
                        filter.to());
        return own + restoreHolds(filter).size();
    }

    /** No account made these events, so a filter by account matches none. An organization admin never gets them. */
    private List<AuthEvent> restoreHolds(Filter filter) {
        if (filter.accountId() != null || filter.actingAccountId() != null || !caller.isSuperAdmin()) return List.of();
        return caller.accountId().map(authEventRepository::restoreHolds).orElse(List.of()).stream()
                .filter(filter::matches)
                .toList();
    }

    private static boolean follows(AuthEvent event, TimeIdCursor cursor) {
        int time = event.getId().getOccurredAt().compareTo(cursor.at());
        return time < 0 || (time == 0 && event.getId().getId() < cursor.id());
    }

    /** Resolve an id (subject or actor) to its identity; null id or unknown account → null. */
    public static @Nullable ConfigAuditActorRefDTO refOf(
            @Nullable Long id, Map<Long, ConfigAuditActorRefDTO> identities) {
        return id == null ? null : identities.get(id);
    }
}
