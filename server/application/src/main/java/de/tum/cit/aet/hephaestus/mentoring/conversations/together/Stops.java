package de.tum.cit.aet.hephaestus.mentoring.conversations.together;

/** Whether a piece of news stops a send whose text depends on what the news touches. */
public enum Stops {
    /** The news makes a text wrong or not allowed. */
    ALWAYS,
    /** The news is one more voice. It refuses a sender one time. */
    ONCE,
    /** The news is only known. */
    NEVER,
}
