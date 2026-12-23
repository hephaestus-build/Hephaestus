package de.tum.cit.aet.hephaestus.accounts.auth.audit;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.InstanceReplayAudit;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
public class InstanceReplayAuditAdapter implements InstanceReplayAudit {
    private final AuthEventLogger audit;

    public InstanceReplayAuditAdapter(AuthEventLogger audit) {
        this.audit = audit;
    }

    @Override
    public boolean record(long actingAccountId, long failedEventId) {
        return audit.event(AuthEvent.EventType.INSTANCE_EVENT_REPLAYED, AuthEvent.Result.SUCCESS)
                .account(actingAccountId)
                .actingAccount(actingAccountId)
                .details("{\"failedEventId\":" + failedEventId + "}")
                .recordInCurrentTransaction();
    }
}
