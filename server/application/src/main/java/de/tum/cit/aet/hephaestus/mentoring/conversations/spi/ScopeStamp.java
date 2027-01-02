package de.tum.cit.aet.hephaestus.mentoring.conversations.spi;

/**
 * The immutable scope of one admission. {@code ConversationAuthorization} captures it and rechecks it live. For a shared Slack
 * request, {@code accountId} is the verified asker.
 *
 * <p>No local reader policy narrows an audience yet, so every {@code readerEpoch} is {@link #NO_READER_POLICY}: in the
 * app the one reader is the owner, whom the account generation covers, and in Slack a fresh provider check proves
 * the readers. A request that reads no grant-dependent item has {@code consentEpoch} {@link #NO_GRANT}; any other value
 * names the grant generation it was admitted under.
 */
public record ScopeStamp(
        long accountId, long accountGeneration, long readerEpoch, long consentEpoch, AuthorityScope authority) {
    /** The reader epoch of an audience that no local reader policy narrows. */
    public static final long NO_READER_POLICY = 0;

    /** The consent epoch of a request that depends on no personal grant. */
    public static final long NO_GRANT = 0;
}
