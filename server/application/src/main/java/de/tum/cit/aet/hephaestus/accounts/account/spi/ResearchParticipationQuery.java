package de.tum.cit.aet.hephaestus.accounts.account.spi;

/** Whether the person's latest answer allows the current research organization to use their data. */
public interface ResearchParticipationQuery {
    boolean participates(long accountId);
}
