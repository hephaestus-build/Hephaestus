package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

/**
 * The kinds of record that depend on a source and must follow a {@link CascadeCause}: derived records, references
 * outside Hephaestus, and copies in memory or in a sandbox (ADR 0128 decision 3). Each constant has one cell for each
 * cause in {@code CascadeTableTest}. A producer of a new kind adds its constant here and its cells there, in one change.
 * A kind that lives in a person-data store names that store there too, so a new store must say which kinds it holds.
 */
public enum CascadeDependent {
    /** A Slack answer that Hephaestus has not posted yet. */
    WAITING_SLACK_MESSAGE(Home.STORE),

    /** A Slack message that Hephaestus has posted: a copy outside Hephaestus. */
    POSTED_SLACK_MESSAGE(Home.OUTSIDE),

    /** A message, an answer or a note in the store that the runtime keeps for a durable session. */
    SESSION_STORE(Home.OUTSIDE),

    /** The prompts and responses that the configured model provider received for a turn. */
    MODEL_PROVIDER_COPY(Home.OUTSIDE),

    /** A database or filesystem backup that holds the conversation. */
    BACKUP(Home.OUTSIDE),

    /** A ready account export: the bundle of the account's data that waits for its download. */
    EXPORT(Home.STORE),

    /**
     * A practice result about a source's work, with the feedback based on it.
     */
    PRACTICE_RESULT(Home.STORE);

    /** Where the dependent lives. */
    public enum Home {
        /** Rows of a store in the person-data map. */
        STORE,
        /** Outside PostgreSQL: a provider, a sandbox or the runtime. */
        OUTSIDE
    }

    private final Home home;

    CascadeDependent(Home home) {
        this.home = home;
    }

    public Home home() {
        return home;
    }
}
