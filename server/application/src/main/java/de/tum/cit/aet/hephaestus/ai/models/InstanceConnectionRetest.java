package de.tum.cit.aet.hephaestus.ai.models;

/** Tests the models of an instance connection again after its key changed. */
public interface InstanceConnectionRetest {
    /** Returns before the tests finish. */
    void retestInstanceConnection(long connectionId);
}
