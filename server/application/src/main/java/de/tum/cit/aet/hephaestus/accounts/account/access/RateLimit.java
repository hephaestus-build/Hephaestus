package de.tum.cit.aet.hephaestus.accounts.account.access;

/**
 * The request budgets that an operation can declare with {@link RateLimited}. Operations that declare the same budget
 * spend it together. {@code hephaestus.auth.rate-limit.*} sets how large each budget is.
 */
public enum RateLimit {
    /** Both steps of passkey sign-in share a network budget independent of provider sign-in. */
    PASSKEY_SIGN_IN("passkey-sign-in", Key.NETWORK, Outage.ALLOW, Refusal.COUNTED),
    /** A person's own passkeys and recovery codes. */
    PASSKEY("passkey", Key.ACCOUNT, Outage.REFUSE),
    /** The approval of an MCP client, whose metadata document the server fetches. */
    OAUTH_AUTHORIZATION("oauth-authz", Key.ADDRESS, Outage.ALLOW),
    /** The renewal of the web app's session. */
    REFRESH("refresh", Key.ACCOUNT, Outage.ALLOW),
    /** An installed client's token, refresh and logout. The body authenticates them, so no account is known yet. */
    CLIENT_SESSION("client-session", Key.ADDRESS, Outage.ALLOW),
    /**
     * An editor host's redemption, refresh and logout. A host polls its redemption, which must not spend the budget of
     * the other clients.
     */
    HOST_SESSION("host-session", Key.NETWORK, Outage.REFUSE),
    DELETE_USER("delete-user", Key.ACCOUNT, Outage.ALLOW),
    /** The export of a person's own data and the delivery of an access request. Each one reads every store. */
    EXPORT("export", Key.ACCOUNT, Outage.REFUSE),
    /** Questions that the mentor answers. */
    CONVERSATION_TURNS("conversation-turns", Key.ACCOUNT, Outage.REFUSE),
    /** Review requests from the app and from an editor host: one budget, because each starts the same review. */
    REVIEW_REQUEST("review-request", Key.ACCOUNT, Outage.REFUSE),
    SYNC_TRIGGER("sync-trigger", Key.ACCOUNT, Outage.REFUSE),
    /** Checks a token that the caller gives, or lists its groups or projects. Each call is a request to GitLab. */
    GITLAB_TOKEN_VALIDATION("gitlab-token-validation", Key.ACCOUNT, Outage.REFUSE),
    /** Calls of the workspace MCP endpoint, by the account that approved the client (ADR 0110). */
    MCP_CALL("mcp-call", Key.ACCOUNT, Outage.REFUSE),
    PUBLIC_USAGE("public-usage", Key.ADDRESS, Outage.REFUSE),
    /** What a browser measured or met. A lost report costs less than a refused one. */
    BROWSER_REPORTS("browser-reports", Key.ACCOUNT, Outage.ALLOW, Refusal.COUNTED),
    /** An editor host's pairing request. A request that passed unchecked could guess codes (ADR 0166 rule 8). */
    HOST_PAIRING("host-pairing", Key.NETWORK, Outage.REFUSE),
    /** A member's pairing page: the read, the approval and the refusal of a pairing request. */
    HOST_CODE_ENTRY("host-code-entry", Key.ACCOUNT_OR_NETWORK, Outage.REFUSE),
    /** An editor host's previews and submissions of work, and its deletions of captured work (ADR 0175). */
    HOST_SUBMISSION("host-submission", Key.ACCOUNT, Outage.REFUSE),
    /** An editor host's reads of a board's reviews, which a plugin polls while the review runs. */
    HOST_REVIEW_READ("host-review-read", Key.ACCOUNT, Outage.REFUSE),
    /**
     * An operation that needs no sign-in and has no budget of its own. One address can stand for a whole lecture hall,
     * so the budget is wide, and the page still loads while the store cannot answer. The start of a sign-in and the
     * return from the provider spend it too.
     */
    OPEN_REQUEST("open-request", Key.ACCOUNT_OR_NETWORK, Outage.ALLOW, Refusal.COUNTED),
    /**
     * The pages of work, reviews and feedback. Such a page asks again every few seconds while a review runs, and an
     * answer can ask Slack whether the reader may still see a channel.
     */
    WORK_READ("work-read", Key.ACCOUNT, Outage.ALLOW),
    /** Asks a connected provider, such as GitHub, GitLab, Slack, Outline, an identity provider or a mail server. */
    PROVIDER_CALL("provider-call", Key.ACCOUNT, Outage.REFUSE),
    /** Sends test calls to an AI provider. */
    MODEL_CHECK("model-check", Key.ACCOUNT, Outage.REFUSE),
    /** Queues background work, such as a trial, a delivery or the draft of a report. */
    START_WORK("start-work", Key.ACCOUNT, Outage.REFUSE),
    /** Builds a file from stored records at each call. */
    FILE_EXPORT("file-export", Key.ACCOUNT, Outage.REFUSE);

    /** Whose budget a request spends. */
    public enum Key {
        /** The signed-in account, or the client address without one. */
        ACCOUNT,
        /** The signed-in account, or the client {@link #NETWORK} without one. */
        ACCOUNT_OR_NETWORK,
        ADDRESS,
        /** The client address, an IPv6 client by its /64, which one host usually holds whole. */
        NETWORK,
    }

    /** What happens to a request while the store of the budgets cannot answer. */
    public enum Outage {
        ALLOW,
        REFUSE,
    }

    /** What a refusal leaves behind. Each one is counted. */
    public enum Refusal {
        LOGGED,
        /** Anyone can send these requests, so a log line for each refusal would be the flood itself. */
        COUNTED,
    }

    private final String bucket;
    private final Key key;
    private final Outage outage;
    private final Refusal refusal;

    RateLimit(String bucket, Key key, Outage outage) {
        this(bucket, key, outage, Refusal.LOGGED);
    }

    RateLimit(String bucket, Key key, Outage outage, Refusal refusal) {
        this.bucket = bucket;
        this.key = key;
        this.outage = outage;
        this.refusal = refusal;
    }

    /** The name of the budget in the store and in the metrics. */
    public String bucket() {
        return bucket;
    }

    public Key key() {
        return key;
    }

    public Outage outage() {
        return outage;
    }

    public Refusal refusal() {
        return refusal;
    }
}
