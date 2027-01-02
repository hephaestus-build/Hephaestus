package de.tum.cit.aet.hephaestus.context.connections.connection;

import de.tum.cit.aet.hephaestus.context.connections.connection.Connection.ReportedProblem;
import de.tum.cit.aet.hephaestus.context.connections.integrations.ConnectionConfig.CredentialUse;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.jspecify.annotations.Nullable;

/** Decides what is wrong with a connection from the records that it keeps. No reader decides it again. */
public final class ConnectionProblems {
    private ConnectionProblems() {}

    /**
     * What a connection records about itself, without its credential or its whole configuration.
     *
     * @param credential what the stored credential is for. No request needs the one of an installation.
     * @param unreadableSince when a stored credential was first found unreadable, whether or not a request needs it. It
     *     has its own column, because it says which stored value the key rotation skips, also for an installation and
     *     after a disconnect, when it is no problem of the connection.
     * @param reported what the provider or a check reported, at most once for each type
     */
    public record Facts(
            ConnectionState state,
            CredentialUse credential,
            @Nullable Instant unreadableSince,
            Map<ConnectionProblemType, ReportedProblem> reported) {}

    /** Everything that is wrong with the connection, in the order of {@link ConnectionProblemType}. */
    public static List<ConnectionProblem> of(Facts facts) {
        // Nothing runs on the connection, and a server refuses a new token for it. The state says what to do first.
        if (facts.state() != ConnectionState.ACTIVE) return List.of();
        var problems = new ArrayList<ConnectionProblem>();
        for (var type : ConnectionProblemType.values()) {
            if (type == ConnectionProblemType.CREDENTIAL_UNREADABLE) {
                if (facts.unreadableSince() != null && facts.credential().carriesRequests())
                    problems.add(problem(type, facts, facts.unreadableSince(), Set.of()));
                continue;
            }
            var reported = facts.reported().get(type);
            if (reported != null) problems.add(problem(type, facts, reported.since(), reported.projectIds()));
        }
        return List.copyOf(problems);
    }

    /**
     * The problem that an admin fixes first, or {@code null} when nothing is wrong. A problem of some projects comes last,
     * so it does not hide that the webhooks of the others fail.
     */
    static @Nullable ConnectionProblem first(Facts facts) {
        return of(facts).stream()
                .min(Comparator.comparing(problem -> !problem.projectIds().isEmpty()))
                .orElse(null);
    }

    private static ConnectionProblem problem(
            ConnectionProblemType type, Facts facts, @Nullable Instant since, Set<Long> projectIds) {
        return new ConnectionProblem(type, action(type, facts.credential()), since, projectIds);
    }

    static List<ConnectionProblemQuery.Report> announced(ConnectionRepository.SummaryRow row) {
        var reports = new ArrayList<ConnectionProblemQuery.Report>();
        // An unreadable credential has a timestamp of its own and no report revision.
        for (var problem : row.problems()) {
            if (problem.type() == ConnectionProblemType.CREDENTIAL_UNREADABLE) {
                reports.add(new ConnectionProblemQuery.Report(problem.type(), problem.action(), 0, problem.since()));
            }
        }
        row.reported().forEach((type, problem) -> {
            if (type == ConnectionProblemType.CREDENTIAL_UNREADABLE) return;
            if (row.state() == ConnectionState.DISCONNECTED && type != ConnectionProblemType.CREDENTIAL_REFUSED) return;
            if (problem.announced()) {
                reports.add(new ConnectionProblemQuery.Report(
                        type, action(type, row.config().credentialUse()), problem.revision(), problem.since()));
            }
        });
        return List.copyOf(reports);
    }

    /** The only mapping from a problem and the way a connection signs in to what ends the problem. */
    static ConnectionProblemAction action(ConnectionProblemType type, CredentialUse credential) {
        return switch (type) {
            case CREDENTIAL_UNREADABLE, CREDENTIAL_REFUSED, CREDENTIAL_SHARED, CREDENTIAL_EXPIRING ->
                switch (credential) {
                    case PASTED -> ConnectionProblemAction.REPLACE_TOKEN;
                    case ISSUED -> ConnectionProblemAction.RECONNECT;
                    // The operator holds the key of the app.
                    case IDENTITY -> ConnectionProblemAction.ASK_OPERATOR;
                };
            case PROVIDER_SUSPENDED -> ConnectionProblemAction.RESTORE_AT_PROVIDER;
            case WEBHOOK_UNAVAILABLE -> ConnectionProblemAction.GRANT_WEBHOOK_ACCESS;
            case PROVIDER_REFUSED, WEBHOOK_AT_OTHER_ADDRESS, WEBHOOK_CONNECTION_ERROR, WEBHOOK_HTTP_ERROR ->
                ConnectionProblemAction.ASK_OPERATOR;
        };
    }
}
