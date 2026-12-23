package de.tum.cit.aet.hephaestus.operations.settings;

import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEvent;
import de.tum.cit.aet.hephaestus.accounts.auth.audit.AuthEventLogger;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIssuanceHolds;
import de.tum.cit.aet.hephaestus.accounts.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.platform.tenancy.WorkspaceAgnostic;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.workspaces.instance.PublicActivityPolicy;
import java.util.Objects;
import java.util.Optional;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * Whether workspaces of this instance may publish their activity page. The change and its audit event commit together,
 * or neither does.
 */
@Service
@WorkspaceAgnostic("Instance publication policy applies to every workspace")
class PublicActivityPolicyService implements PublicActivityPolicy {
    private final InstanceSettingsRepository settings;
    private final AccountIssuanceHolds accounts;
    private final Optional<AuthEventLogger> audit;
    private final boolean configuredDefault;

    PublicActivityPolicyService(
            InstanceSettingsRepository settings,
            AccountIssuanceHolds accounts,
            Optional<AuthEventLogger> audit,
            @Value("${hephaestus.public-activity.enabled:false}") boolean configuredDefault) {
        this.settings = settings;
        this.accounts = accounts;
        this.audit = audit;
        this.configuredDefault = configuredDefault;
    }

    /**
     * @param allowed what applies now
     * @param defaultAllowed the configured default
     * @param usesDefault whether no instance admin saved a choice, so the default applies
     * @param revision the version of the settings row that a change must name
     */
    record State(boolean allowed, boolean defaultAllowed, boolean usesDefault, long revision) {}

    @Override
    @Transactional(readOnly = true)
    public boolean allowed() {
        return state().allowed();
    }

    @Transactional(readOnly = true)
    public State state() {
        return state(settings.findById(InstanceSettings.SINGLETON_ID).orElseGet(InstanceSettings::failSafeDefault));
    }

    /** Saves the admin's choice; null removes it, and the configured default applies again. */
    @Transactional
    public State update(@Nullable Boolean choice, @Nullable EntityTagPrecondition precondition) {
        long actor = CurrentAccount.requireId();
        // The account before the settings row, the order in which an erasure takes them.
        if (!accounts.holdActiveAccount(actor)) {
            throw new AccessDeniedException("The acting account is no longer active");
        }
        settings.insertFailSafeSingletonIfMissing();
        var row = settings.lockById(InstanceSettings.SINGLETON_ID).orElseThrow();
        EntityTagPrecondition.requireExact(precondition, Long.toString(row.getVersion()));
        if (Objects.equals(row.getPublicActivityAllowed(), choice)) {
            return state(row);
        }
        row.setPublicActivityAllowed(choice);
        var saved = state(settings.saveAndFlush(row));
        audit.ifPresent(logger -> {
            boolean staged = logger.event(AuthEvent.EventType.PUBLIC_ACTIVITY_CHANGED, AuthEvent.Result.SUCCESS)
                    .actingAccount(actor)
                    .details(JsonMapper.shared()
                            .createObjectNode()
                            .put("allowed", saved.allowed())
                            .put("usesDefault", saved.usesDefault())
                            .toString())
                    .recordInCurrentTransaction();
            if (!staged) {
                throw new IllegalStateException("The audit event of a public activity change could not be recorded");
            }
        });
        return saved;
    }

    private State state(InstanceSettings row) {
        Boolean choice = row.getPublicActivityAllowed();
        return new State(
                choice == null ? configuredDefault : choice, configuredDefault, choice == null, row.getVersion());
    }
}
