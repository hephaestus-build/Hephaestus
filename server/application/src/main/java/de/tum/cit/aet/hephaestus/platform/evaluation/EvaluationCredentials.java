package de.tum.cit.aet.hephaestus.platform.evaluation;

/** The controlled clock must refuse a deployment with real sign-in credentials. */
public interface EvaluationCredentials {
    boolean hasLoginSecretOtherThan(String placeholder);
}
