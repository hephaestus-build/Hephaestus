package de.tum.cit.aet.hephaestus.accounts.account.metrics;

public final class AccountsMetrics {

    public static final String AUTH_CLIENT_ROTATION_GRACE = "auth.client_session.rotation_grace";
    public static final String AUTH_ISSUED_JWT_PRUNED = "auth.issued_jwt.pruned";
    public static final String AUTH_LOGIN = "auth.login";
    public static final String AUTH_RATELIMIT_BACKEND_ERROR = "auth.ratelimit.backend_error";
    public static final String AUTH_RATELIMIT_BLOCKED = "auth.ratelimit.blocked";
    public static final String AUTH_REVOCATION_CHECK_FAILED = "auth.revocation.check_failed";
    public static final String AUTH_STEP_UP_DENIED = "auth.step_up.denied";
    public static final String AUTH_TOKEN_REFRESH = "auth.token.refresh";
    public static final String AUTH_TOKEN_REFRESH_RESULT = "auth.token.refresh.result";
    public static final String MCP_AUTH_REFUSALS = "mcp.auth.refusals";

    private AccountsMetrics() {}
}
