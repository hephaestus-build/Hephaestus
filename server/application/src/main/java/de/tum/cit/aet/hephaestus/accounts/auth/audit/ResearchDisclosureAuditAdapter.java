package de.tum.cit.aet.hephaestus.accounts.auth.audit;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.ResearchDisclosureAudit;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;
import org.jspecify.annotations.Nullable;
import org.springframework.stereotype.Component;

@ConditionalOnServerRole
@Component
public class ResearchDisclosureAuditAdapter implements ResearchDisclosureAudit {

    private final AuthEventLogger authEventLogger;

    public ResearchDisclosureAuditAdapter(AuthEventLogger authEventLogger) {
        this.authEventLogger = authEventLogger;
    }

    @Override
    public boolean recordRelease(
            long actingAccountId, long workspaceId, UUID disclosureId, int schemaVersion, int minimumParticipants) {
        return authEventLogger
                .event(AuthEvent.EventType.RESEARCH_DATASET_RELEASED, AuthEvent.Result.SUCCESS)
                .actingAccount(actingAccountId)
                .workspace(workspaceId)
                .details(releaseDetails(disclosureId, schemaVersion, minimumParticipants))
                .recordInCurrentTransaction();
    }

    @Override
    public boolean recordRemoval(long actingAccountId, long workspaceId, UUID disclosureId, @Nullable String closure) {
        return authEventLogger
                .event(AuthEvent.EventType.RESEARCH_REMOVAL_RECORDED, AuthEvent.Result.SUCCESS)
                .actingAccount(actingAccountId)
                .workspace(workspaceId)
                .details(removalDetails(disclosureId, closure))
                .recordInCurrentTransaction();
    }

    @Override
    public boolean recordReservedDays(long actingAccountId, long workspaceId, @Nullable Days before, List<Days> after) {
        return authEventLogger
                .event(AuthEvent.EventType.RESEARCH_RESERVED_DAYS_CHANGED, AuthEvent.Result.SUCCESS)
                .actingAccount(actingAccountId)
                .workspace(workspaceId)
                .details("{\"before\":" + daysDetails(before) + ",\"after\":"
                        + after.stream()
                                .map(ResearchDisclosureAuditAdapter::daysDetails)
                                .collect(Collectors.joining(",", "[", "]"))
                        + "}")
                .recordInCurrentTransaction();
    }

    private static String daysDetails(@Nullable Days days) {
        if (days == null) return "null";
        String first = days.firstDay() == null ? "null" : "\"" + days.firstDay() + "\"";
        return "{\"firstDay\":" + first + ",\"lastDay\":\"" + days.lastDay() + "\"}";
    }

    // Only a UUID, dates, integers and a closed vocabulary go in, so no escaping is needed.
    static String releaseDetails(UUID disclosureId, int schemaVersion, int minimumParticipants) {
        return "{\"disclosureId\":\"" + disclosureId + "\",\"schemaVersion\":" + schemaVersion
                + ",\"minimumParticipants\":" + minimumParticipants + "}";
    }

    static String removalDetails(UUID disclosureId, @Nullable String closure) {
        if (closure != null && !closure.equals("DESTROYED") && !closure.equals("ANONYMIZED")) {
            throw new IllegalArgumentException("Unknown closure");
        }
        return "{\"disclosureId\":\"" + disclosureId + "\",\"closure\":"
                + (closure == null ? "null" : "\"" + closure + "\"") + "}";
    }
}
