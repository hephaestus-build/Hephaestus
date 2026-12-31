package de.tum.cit.aet.hephaestus.ai.spi;

/** Who changed the model settings of the instance. */
public interface ModelSettingsAttribution {
    void eraseAccount(long accountId);
}
