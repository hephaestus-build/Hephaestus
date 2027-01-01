package de.tum.cit.aet.hephaestus.accounts.privacy.spi;

/** An erasure must leave the receipt in place until the send has a known outcome. */
public interface SlackDeliveries {
    boolean sendingInOrganization();

    boolean sendingInWorkspace(long workspaceId);
}
