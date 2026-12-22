package de.tum.cit.aet.hephaestus.core.privacy;

import de.tum.cit.aet.hephaestus.accounts.privacy.IdentityRestrictionService;
import de.tum.cit.aet.hephaestus.accounts.privacy.spi.PersonSourceNamespace;
import de.tum.cit.aet.hephaestus.platform.security.ScmOrigin;
import java.util.Objects;
import liquibase.change.custom.CustomTaskChange;
import liquibase.database.Database;
import liquibase.database.jvm.JdbcConnection;
import liquibase.exception.CustomChangeException;
import liquibase.exception.ValidationErrors;
import liquibase.resource.ResourceAccessor;
import org.jspecify.annotations.Nullable;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.SingleConnectionDataSource;

/**
 * Stores the server URL on every source control connection. Without one, API calls meant the configured GitLab, and
 * source namespaces meant gitlab.com, so the connection could not say which instance holds its work. API calls reached
 * the configured instance, so that is the instance a stored URL names.
 */
public class ScmConnectionServerUrlBackfillChange implements CustomTaskChange {
    private final String configuredGitLab;

    public ScmConnectionServerUrlBackfillChange() {
        this(System.getenv("GITLAB_DEFAULT_SERVER_URL"), System.getenv("GITLAB_OAUTH_BASE_URL"));
    }

    ScmConnectionServerUrlBackfillChange(@Nullable String configured, @Nullable String oauth) {
        this(configured == null || configured.isBlank() ? oauth : configured);
    }

    ScmConnectionServerUrlBackfillChange(@Nullable String configuredGitLab) {
        this.configuredGitLab =
                configuredGitLab == null || configuredGitLab.isBlank() ? "https://gitlab.com" : configuredGitLab.trim();
    }

    @Override
    public void execute(Database database) throws CustomChangeException {
        if (!(database.getConnection() instanceof JdbcConnection connection))
            throw new CustomChangeException("Connection server URLs require a JDBC database");
        var origin = ScmOrigin.serverUrl(configuredGitLab);
        if (origin.isEmpty())
            throw new CustomChangeException("Use the GitLab server address without a path before migration.");
        var jdbc = new JdbcTemplate(new SingleConnectionDataSource(connection.getUnderlyingConnection(), true));
        try {
            // A new root would inherit controls from each path and could pass them on in the later alias backfill.
            for (var url :
                    jdbc.queryForList("SELECT server_url FROM identity_provider WHERE type='GITLAB'", String.class)) {
                if (ScmOrigin.serverUrl(url).isEmpty() && ScmOrigin.of(url).equals(origin)) {
                    throw new CustomChangeException("Check the stored GitLab addresses before migrating this host.");
                }
            }
            store(jdbc, "GITHUB", PersonSourceNamespace.GITHUB_DEFAULT_URL);
            store(
                    jdbc,
                    "GITLAB",
                    configuredGitLab.endsWith("/")
                            ? configuredGitLab.substring(0, configuredGitLab.length() - 1)
                            : configuredGitLab);
        } catch (RuntimeException exception) {
            throw new CustomChangeException("Connection server URLs could not be stored", exception);
        }
    }

    private static void store(JdbcTemplate jdbc, String kind, String serverUrl) {
        int stored = jdbc.update("""
            UPDATE connection SET config = jsonb_set(config, '{serverUrl}', to_jsonb(?::text))
            WHERE kind = ? AND COALESCE(btrim(config ->> 'serverUrl'), '') = ''
            """, serverUrl, kind);
        if (stored == 0) return;
        jdbc.update("""
            INSERT INTO identity_provider(type,server_url,created_at) VALUES (?,?,now())
            ON CONFLICT(type,server_url) DO NOTHING
            """, kind, serverUrl);
        Long providerId = jdbc.queryForObject(
                "SELECT id FROM identity_provider WHERE type=? AND server_url=?", Long.class, kind, serverUrl);
        IdentityRestrictionService.inheritProviderControls(jdbc, Objects.requireNonNull(providerId));
    }

    @Override
    public String getConfirmationMessage() {
        return "Stored the server URL on every source control connection";
    }

    @Override
    public void setUp() {}

    @Override
    public void setFileOpener(ResourceAccessor resourceAccessor) {}

    @Override
    public ValidationErrors validate(Database database) {
        return new ValidationErrors();
    }
}
