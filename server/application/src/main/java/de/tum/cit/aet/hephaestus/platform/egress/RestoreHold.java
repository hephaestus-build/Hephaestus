package de.tum.cit.aet.hephaestus.platform.egress;

/** A restore holds new work until an instance admin confirms the checks. A failed read must abort the start. */
public interface RestoreHold {
    boolean isUp();

    /** Read under a shared lock that a new hold must wait for until the start transaction ends. */
    boolean heldForStart();
}
