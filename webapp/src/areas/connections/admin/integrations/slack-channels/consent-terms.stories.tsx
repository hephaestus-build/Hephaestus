import preview from "#.storybook/preview";

import { ConsentStateBadge } from "./consent-terms";

/**
 * One state of a channel's consent, as its history shows it. Word and icon for every state, never
 * colour alone (WCAG 1.4.1).
 */
const meta = preview.meta({
	component: ConsentStateBadge,
	parameters: { layout: "centered" },
	args: { state: "ACTIVE" },
	argTypes: {
		state: {
			control: "select",
			options: ["PENDING", "ACTIVE", "PAUSED", "REVOKED", "ACTIVATING", "FAILED"],
			description: "The per-channel consent lifecycle state.",
		},
	},
});

/** PENDING — allow-listed but nothing read yet. */
export const NotStarted = meta.story({ args: { state: "PENDING" } });

/** ACTIVE — messages are being read. */
export const Monitoring = meta.story({ args: { state: "ACTIVE" } });

/** PAUSED — reading stopped, collected data kept. */
export const Paused = meta.story({ args: { state: "PAUSED" } });

/** REVOKED — terminal; nothing left to erase. */
export const Revoked = meta.story({ args: { state: "REVOKED" } });

/** ACTIVATING — activation queued; waiting for the announcement outbox to confirm. */
export const Activating = meta.story({ args: { state: "ACTIVATING" } });

/** FAILED — the outbox delivery failed; admin must retry via the activation dialog. */
export const ActivationFailed = meta.story({ args: { state: "FAILED" } });
