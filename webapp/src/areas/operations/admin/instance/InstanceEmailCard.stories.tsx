import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { hoursBefore, minutesBefore } from "@/stories/story-clock";

import { InstanceEmailCard } from "./InstanceEmailCard";

const meta = preview.meta({
	component: InstanceEmailCard,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		state: {
			status: "ready",
			email: {
				configured: true,
				lastEmail: { result: "SENT", at: hoursBefore(3) },
				waitingForRetry: 0,
			},
		},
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

export const LoadingStatus = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		// A test email does not wait for the status.
		await expect(canvas.getByRole("button", { name: "Send test email" })).toBeEnabled();
		await expect(canvas.queryByText("Last email")).toBeNull();
	},
});

const retryStatus = fn();

export const StatusUnavailable = meta.story({
	args: {
		state: {
			status: "error",
			error: { status: 503, title: "Service Unavailable" },
			pending: false,
			onRetry: retryStatus,
		},
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(retryStatus).toHaveBeenCalledOnce();
	},
});

export const NoEmailYet = meta.story({
	args: { state: { status: "ready", email: { configured: true, waitingForRetry: 0 } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("None on record")).toBeVisible();
	},
});

export const LastEmailNotSent = meta.story({
	args: {
		state: {
			status: "ready",
			email: {
				configured: true,
				lastEmail: { result: "NOT_SENT", at: minutesBefore(12) },
				waitingForRetry: 3,
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Not sent")).toBeVisible();
		await expect(canvas.getByText("3 emails wait for another try.")).toBeVisible();
	},
});

export const LastEmailUnconfirmed = meta.story({
	args: {
		state: {
			status: "ready",
			email: {
				configured: true,
				lastEmail: { result: "UNCONFIRMED", at: minutesBefore(12) },
				waitingForRetry: 0,
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Not confirmed")).toBeVisible();
		await expect(canvas.getByText(/Hephaestus does not send it again/u)).toBeVisible();
	},
});

export const SwitchedOffAfterAFailure = meta.story({
	args: {
		state: {
			status: "ready",
			email: {
				configured: false,
				lastEmail: { result: "NOT_SENT", at: hoursBefore(2) },
				waitingForRetry: 1,
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/This instance does not send email/u)).toBeVisible();
		await expect(canvas.getByText("1 email waits for another try.")).toBeVisible();
	},
});

export const EmailNotSetUp = meta.story({
	args: { state: { status: "ready", email: { configured: false, waitingForRetry: 0 } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/This instance does not send email/u)).toBeVisible();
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
