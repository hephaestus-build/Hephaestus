package de.tum.cit.aet.hephaestus.accounts.auth.audit;

import de.tum.cit.aet.hephaestus.accounts.auth.spi.ErasedNamespaceRemedyAudit;
import de.tum.cit.aet.hephaestus.platform.runtime.ConditionalOnServerRole;
import org.springframework.stereotype.Component;

@Component
@ConditionalOnServerRole
public class ErasedNamespaceRemedyAuditAdapter implements ErasedNamespaceRemedyAudit {
    private final AuthEventLogger audit;

    public ErasedNamespaceRemedyAuditAdapter(AuthEventLogger audit) {
        this.audit = audit;
    }

    @Override
    public boolean remedied(long actingAccountId, long workspaceId, int erasedConnections) {
        return audit.event(AuthEvent.EventType.PERSON_DATA_NAMESPACE_REMEDIED, AuthEvent.Result.SUCCESS)
                .actingAccount(actingAccountId)
                .workspace(workspaceId)
                .details("{\"erasedConnections\":" + erasedConnections + "}")
                .recordInCurrentTransaction();
    }
}
