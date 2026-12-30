/**
 * SCM domain and persistence shared by the GitHub and GitLab adapters. Provider-neutral synchronization
 * lives in {@code scm.sync}; provider-specific behavior belongs in {@code work.integrations.github} or
 * {@code work.integrations.gitlab}.
 */
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.work.scm;
