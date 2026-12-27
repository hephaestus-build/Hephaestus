package de.tum.cit.aet.hephaestus.accounts.operator;

import de.tum.cit.aet.hephaestus.accounts.auditlog.AdminAction;
import de.tum.cit.aet.hephaestus.accounts.auditlog.AuditLog;
import de.tum.cit.aet.hephaestus.accounts.auth.spi.AccountIssuanceHolds;
import de.tum.cit.aet.hephaestus.accounts.auth.web.CurrentAccount;
import de.tum.cit.aet.hephaestus.platform.errors.InvalidInputException;
import de.tum.cit.aet.hephaestus.platform.errors.PreconditionFailedException;
import de.tum.cit.aet.hephaestus.platform.web.EntityTagPrecondition;
import java.net.URI;
import java.net.URISyntaxException;
import java.util.Locale;
import org.jspecify.annotations.Nullable;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Reads and changes who runs this server (ADR 0125 decision 10). The change and its audit event commit together, or neither
 * does.
 */
@Service
class OperatorStatementService implements OperatorStatementQuery {
    private final OperatorStatementRepository repository;
    private final AccountIssuanceHolds accounts;
    private final AuditLog audit;

    OperatorStatementService(OperatorStatementRepository repository, AccountIssuanceHolds accounts, AuditLog audit) {
        this.repository = repository;
        this.accounts = accounts;
        this.audit = audit;
    }

    /** The statement as the admin asked for it; a blank text means "not set". */
    record Change(
            @Nullable String name,
            @Nullable String statementUrl,
            boolean notEmployer,
            @Nullable String supportResources) {}

    @Override
    @Transactional(readOnly = true)
    public OperatorStatementDTO operatorStatement() {
        var state = read();
        return new OperatorStatementDTO(
                state.name(), state.statementUrl(), state.notEmployer(), state.supportResources());
    }

    /** The stored statement, or the empty one that a first change starts from. Inserts no row. */
    @Transactional(readOnly = true)
    public OperatorStatementState current() {
        return read();
    }

    private OperatorStatementState read() {
        return repository.findState().orElse(OperatorStatementState.WITHOUT_ROW);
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
        if (requested.notEmployer() && name == null) {
            throw new InvalidInputException(
                    "Enter who runs this server before you declare that it is not the employer.");
        }

        lockActingAdmin();
        OperatorStatementState read = read();
        EntityTagPrecondition.requireExact(precondition, read.tag());
        if (read.says(name, statementUrl, requested.notEmployer(), supportResources)) {
            return read;
        }
        int written = read.revision() == null
                ? repository.insert(name, statementUrl, requested.notEmployer(), supportResources)
                : repository.update(read.revision(), name, statementUrl, requested.notEmployer(), supportResources);
        if (written == 0) throw new PreconditionFailedException();
        record(read.notEmployer(), requested.notEmployer());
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
        if (!accounts.holdActiveAccount(CurrentAccount.requireId())) {
            throw new AccessDeniedException("The acting account is no longer active");
        }
    }

    /** Stages the audit event in this transaction; a change that cannot be audited does not commit. */
    private void record(boolean previousNotEmployer, boolean notEmployer) {
        if (!audit.adminAction(new AdminAction.OperatorStatementChanged(
                CurrentAccount.requireId(), previousNotEmployer, notEmployer))) {
            throw new IllegalStateException("The audit event of an operator statement change could not be recorded");
        }
    }
}
