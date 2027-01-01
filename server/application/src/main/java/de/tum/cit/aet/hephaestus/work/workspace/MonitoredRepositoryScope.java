package de.tum.cit.aet.hephaestus.work.workspace;

import org.hibernate.boot.model.FunctionContributions;
import org.hibernate.boot.model.FunctionContributor;
import org.hibernate.type.StandardBasicTypes;

/**
 * Whether a workspace's {@code github.connected_repository} row covers a {@code github.repository} row. The
 * provider and the provider's id identify the repository. A path can move before both rows record it.
 *
 * <p>A monitor covers a repository only when:
 *
 * <ul>
 *   <li>the monitor's native id is the repository's, and
 *   <li>the repository's provider is the one registered for the workspace's active GitHub or
 *       GitLab connection: the same kind and the connection's server URL. {@code
 *       SourceProviderNamespaces} registers exactly that spelling, so it is compared as stored. Connections answers this with
 *       the view {@code active_connection}.
 * </ul>
 *
 * A workspace without such a connection has no source provider, and its monitors cover nothing.
 *
 * <p>JPQL calls {@value #FUNCTION}{@code (monitor.workspaceId, monitor.connectionId, monitor.nativeId, monitor.providerId,
 * repository.nativeId, repository.providerId) = true}; native SQL appends {@link #NATIVE_RTM_R}.
 * A query that reads the work of a workspace also joins by name. The count of the monitors of a
 * repository and the set of a removal join by the native id instead, so a moved repository is found.
 */
public final class MonitoredRepositoryScope implements FunctionContributor {

    public static final String FUNCTION = "monitor_covers_repository";

    /** The view of Connections. It must stay in the statement: some queries answer for all workspaces at once. */
    private static final String SOURCE_PROVIDER =
            " FROM active_connection monitor_source WHERE monitor_source.kind IN ('GITHUB','GITLAB') AND";

    /**
     * The predicate over {@code ?1} monitor workspace id, {@code ?2} connection id, {@code ?3}
     * monitor native id, {@code ?4} monitor provider id, {@code ?5} repository native id and {@code ?6} repository provider id.
     */
    static final String PATTERN = "(?3 = ?5 AND ?4 = ?6 AND EXISTS (SELECT 1"
            + SOURCE_PROVIDER
            + " monitor_source.workspace_id = ?1 AND monitor_source.connection_id = ?2 AND"
            + " monitor_source.provider_id = ?6))";

    /** Counts and removal also cover a disconnected source. This predicate must never grant a read. */
    public static final String RETAINED_RTM_R = "(rtm.native_id = r.native_id AND rtm.provider_id = r.provider_id)";

    /**
     * {@link #PATTERN} for native SQL that aliases {@code github.connected_repository} as {@code rtm} and
     * {@code github.repository} as {@code r}. A unit test keeps it equal to the pattern.
     */
    public static final String NATIVE_RTM_R =
            "(rtm.native_id = r.native_id AND rtm.provider_id = r.provider_id AND EXISTS (SELECT 1"
                    + SOURCE_PROVIDER
                    + " monitor_source.workspace_id = rtm.workspace_id AND monitor_source.connection_id ="
                    + " rtm.connection_id AND monitor_source.provider_id = r.provider_id))";

    @Override
    public void contributeFunctions(FunctionContributions contributions) {
        contributions
                .getFunctionRegistry()
                .registerPattern(
                        FUNCTION,
                        PATTERN,
                        contributions
                                .getTypeConfiguration()
                                .getBasicTypeRegistry()
                                .resolve(StandardBasicTypes.BOOLEAN));
    }
}
