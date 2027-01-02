package de.tum.cit.aet.hephaestus.accounts.account.operator;

import de.tum.cit.aet.hephaestus.accounts.account.principal.CurrentAccount;
import de.tum.cit.aet.hephaestus.accounts.account.spi.AccountRoleHold;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AdminAction;
import de.tum.cit.aet.hephaestus.platform.audit.spi.AuditLog;
import de.tum.cit.aet.hephaestus.platform.tenancy.OrganizationContext;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import de.tum.cit.aet.hephaestus.platform.web.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.web.errors.PreconditionFailedException;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads and changes who runs this server. The change and its audit event commit together, or neither
 * does.
 */
@Service
class OperatorStatementService implements OperatorStatementQuery {
    private final OperatorStatementRepository repository;
    private final AccountRoleHold accounts;
    private final AuditLog audit;

    OperatorStatementService(OperatorStatementRepository repository, AccountRoleHold accounts, AuditLog audit) {
        this.repository = repository;
        this.accounts = accounts;
        this.audit = audit;
    }

    /** The statement as the admin asked for it; a blank text means "not set". */
    record Change(
            @Nullable String name,
            @Nullable String statementUrl,
            @Nullable String supportResources) {}

    @Override
    @Transactional(readOnly = true)
    public OperatorStatementDTO operatorStatement() {
        var state = read();
        return new OperatorStatementDTO(state.name(), state.statementUrl(), state.supportResources());
    }

    /** The stored statement, or the empty one that a first change starts from. Inserts no row. */
    @Transactional(readOnly = true)
    public OperatorStatementState current() {
        return read();
    }

    private OperatorStatementState read() {
        return repository
                .findState(OrganizationContext.current().orElseThrow().id())
                .orElse(OperatorStatementState.WITHOUT_ROW);
    }

    @Transactional
    public OperatorStatementState update(Change requested, @Nullable EntityTagPrecondition precondition) {
        String name = blankToNull(requested.name());
        String statementUrl = blankToNull(requested.statementUrl());
        String supportResources = blankToNull(requested.supportResources());
        if (statementUrl != null && !isWebAddress(statementUrl)) {
            throw new InvalidInputException(
                    "Enter the statement URL as an http or https address with a host and no user name.");
        }

        lockActingAdmin();
        OperatorStatementState read = read();
        EntityTagPrecondition.requireExact(precondition, read.tag());
        if (read.says(name, statementUrl, supportResources)) {
            return read;
        }
        int written = read.revision() == null
                ? repository.insert(name, statementUrl, supportResources)
                : repository.update(read.revision(), name, statementUrl, supportResources);
        if (written == 0) throw new PreconditionFailedException();
        recordChange();
        return read();
    }

    private static @Nullable String blankToNull(@Nullable String text) {
        return text == null || text.isBlank() ? null : text.strip();
    }

    private static boolean isWebAddress(String text) {
        try {
            URI uri = new URI(text);
            String scheme = uri.getScheme();
            return uri.isAbsolute()
                    && scheme != null
                    && (scheme.toLowerCase(Locale.ROOT).equals("https")
                            || scheme.toLowerCase(Locale.ROOT).equals("http"))
                    && uri.getHost() != null
                    && uri.getRawUserInfo() == null;
        } catch (URISyntaxException malformed) {
            return false;
        }
    }

    /**
     * Share-locks the acting admin's account before the row of the statement, the order in which an erasure takes them, and
     * refuses the change unless the account is still active.
     */
    private void lockActingAdmin() {
        if (!accounts.holdOrganizationAdmin(CurrentAccount.requireId())) {
            throw new AccessDeniedException("The acting account is no longer an organization admin");
        }
    }

    /** Stages the audit event in this transaction; a change that cannot be audited does not commit. */
    private void recordChange() {
        if (!audit.adminAction(new AdminAction.OperatorStatementChanged(CurrentAccount.requireId()))) {
            throw new IllegalStateException("The audit event of an operator statement change could not be recorded");
        }
    }
}
