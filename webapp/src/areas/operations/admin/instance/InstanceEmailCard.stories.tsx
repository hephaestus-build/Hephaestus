import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { InstanceEmailCard } from "./InstanceEmailCard";

const meta = preview.meta({
	component: InstanceEmailCard,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		pending: false,
		onSendTest: fn(),
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		// The result region is in the page before the first send, so a screen reader announces the result.
		await expect(canvas.getByRole("status")).toBeEmptyDOMElement();
		await expect(canvas.getByRole("textbox", { name: "Recipient" })).toHaveAccessibleDescription(
			"Leave empty to send to the verified address on your own account.",
		);
	},
});

export const Sending = meta.story({
	args: { pending: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: /sending/iu })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

export const Sent = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent(/ops@example\.org/u);
		await expect(canvas.getByRole("link", { name: "User settings" })).toHaveAttribute(
			"href",
			"/settings",
		);
	},
	args: {
		result: {
			outcome: "SENT",
			to: "ops@example.org",
			messageId: "<3f0c9a1e-6d43-4a3b-9b0e-0c1f2a3b4c5d@hephaestus.example>",
		},
	},
});

export const WithheldBySilentMode = meta.story({
	args: { result: { outcome: "SILENT_MODE", to: "ops@example.org" } },
});

export const NotConfigured = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("link", { name: "User settings" })).toBeNull();
	},
	args: { result: { outcome: "NOT_CONFIGURED", to: "ops@example.org" } },
});

export const NoRecipient = meta.story({
	args: { result: { outcome: "NO_RECIPIENT" } },
});

export const RelayUnavailable = meta.story({
	args: { result: { outcome: "UNAVAILABLE", to: "ops@example.org" } },
});

export const InvalidRecipient = meta.story({
	args: { result: { outcome: "INVALID_ADDRESS" } },
});

export const RejectedByRelay = meta.story({
	args: { result: { outcome: "REJECTED" } },
});

export const NarrowResult = meta.story({
	...Sent.input,
	globals: { viewport: { value: "reflow" }, theme: "dark" },
});

export const RateLimited = meta.story({
	args: { result: { outcome: "RATE_LIMITED" } },
});

export const Unconfirmed = meta.story({
	args: { result: { outcome: "UNCONFIRMED", to: "ops@example.org" } },
});
