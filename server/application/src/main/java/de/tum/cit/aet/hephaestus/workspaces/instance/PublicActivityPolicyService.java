package de.tum.cit.aet.hephaestus.workspaces.instance;

import de.tum.cit.aet.hephaestus.accounts.auditlog.AdminAction;
import de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIssuanceHolds;
import de.tum.cit.aet.hephaestus.accounts.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Whether workspaces of this instance may publish their activity page. The change and its audit event commit together,
 * or neither does.
 */
@Service
class PublicActivityPolicyService implements PublicActivityPolicy {
    private final PublicActivityChoiceRepository choices;
    private final AccountIssuanceHolds accounts;
    private final AuditLog audit;
    private final boolean configuredDefault;

    PublicActivityPolicyService(
            PublicActivityChoiceRepository choices,
            AccountIssuanceHolds accounts,
            AuditLog audit,
            @Value("${hephaestus.public-activity.enabled:false}") boolean configuredDefault) {
        this.choices = choices;
        this.accounts = accounts;
        this.audit = audit;
        this.configuredDefault = configuredDefault;
    }

    /**
     * @param allowed what applies now
     * @param revision the version of the stored row, which a change must name; 0 without a row
     */
    record State(boolean allowed, long revision) {}

    @Override
    @Transactional(readOnly = true)
    public boolean allowed() {
        return state(currentChoice()).allowed();
    }

    @Transactional(readOnly = true)
    public State state() {
        return state(currentChoice());
    }

    @Transactional
    public State update(boolean allowed, @Nullable EntityTagPrecondition precondition) {
        long actor = CurrentAccount.requireId();
        // The account before the choice: the lock order of docs/contributor/transactions.mdx.
        if (!accounts.holdActiveAccount(actor)) {
            throw new AccessDeniedException("The acting account is no longer active");
        }
        // An undecided row first. So the first save is an update that raises the version, and a second first save waits
        // here and then reads the raised version.
        choices.insertUndecidedIfMissing();
        var row = choices.lockById(PublicActivityChoice.SINGLETON_ID).orElseThrow();
        EntityTagPrecondition.requireExact(precondition, Long.toString(row.getVersion()));
        if (Objects.equals(row.getAllowed(), allowed)) {
            return state(row);
        }
        row.setAllowed(allowed);
        var saved = state(choices.saveAndFlush(row));
        if (!audit.adminAction(new AdminAction.PublicActivityChanged(actor, allowed))) {
            throw new IllegalStateException("The audit event of a public activity change could not be recorded");
        }
        return saved;
    }

    private PublicActivityChoice currentChoice() {
        return choices.findById(PublicActivityChoice.SINGLETON_ID).orElseGet(PublicActivityChoice::undecided);
    }

    private State state(PublicActivityChoice row) {
        Boolean choice = row.getAllowed();
        return new State(choice == null ? configuredDefault : choice, row.getVersion());
    }
}
