/**
 * SCM domain and persistence shared by the GitHub and GitLab adapters. Provider-neutral synchronization
 * lives in {@code scm.sync}; provider-specific behavior belongs in {@code context.integrations.github.entities.items} or
 * {@code context.integrations.gitlab.entities.items}.
 */
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.context.entities.items.scm;
