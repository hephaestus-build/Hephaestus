/**
 * Shared webhook configuration properties bound to {@code hephaestus.webhook.*}, consumed by
 * both sides of the contract:
 * <ul>
 *   <li>{@code workspace.GitLabWebhookService} — auto-registers webhooks with GitLab using the
 *       {@code routing} key; rotates PATs per {@code tokenRotation}.</li>
 *   <li>{@code integration.webhook.*} — verifies incoming bodies against {@code secret} and
 *       stores verified deliveries in the provider inbox.</li>
 * </ul>
 *
 * <p>Lives in {@code core} so both feature modules can depend on it without forming a cycle.
 */
@org.springframework.modulith.NamedInterface("webhook")
@org.jspecify.annotations.NullMarked
package de.tum.cit.aet.hephaestus.connections.webhook;
