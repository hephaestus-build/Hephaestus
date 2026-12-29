import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { expectTargetSize } from "@/stories/reflow";

import { FOLLOW_UPS_FULL } from "./fixtures";
import { MessageStatus } from "./MessageStatus";

const meta = preview.meta({
	component: MessageStatus,
	parameters: { layout: "padded" },
	args: { state: { kind: "queued", next: true, onStop: fn() }, subject: "Ada Lovelace, 10:42" },
});

/**
 * Whether the line's icon wears a colour of its own. A line that only reports keeps the icon in
 * the line's muted words colour; a line that needs the developer to act does not.
 */
function iconStandsOut(canvasElement: HTMLElement): boolean {
	const line = canvasElement.querySelector<HTMLElement>("[data-slot=marker-icon]")?.parentElement;
	const icon = line?.querySelector("svg");
	if (!line || !icon) {
		throw new Error("Expected a status line with an icon");
	}
	return getComputedStyle(icon).color !== getComputedStyle(line).color;
}

/** A follow-up waits while Hephaestus answers the question before it, and can be stopped before it runs. */
export const Default = meta.story({
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.getByText("Next in queue")).toBeVisible();
		const cancel = canvas.getByRole("button", {
			name: "Cancel queued message (Ada Lovelace, 10:42)",
		});
		await expect(cancel).toBeVisible();
		await expect(cancel).toHaveTextContent(/^Cancel$/u);
		// On a line of its own, so the inline-text exception to WCAG 2.5.8 does not apply.
		await expectTargetSize(cancel);
		await expect(iconStandsOut(canvasElement)).toBe(false);
	},
});

/** A second follow-up waits behind the first, so it does not claim to be answered next. */
export const QueuedBehindAnother = meta.story({
	args: { state: { kind: "queued", next: false, onStop: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Queued")).toBeVisible();
		await expect(canvas.queryByText(/answers this next/u)).toBeNull();
	},
});

/** The developer stopped the turn. What Hephaestus wrote before stays above. */
export const Stopped = meta.story({
	args: { state: { kind: "stopped" } },
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.getByText("Stopped")).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
		await expect(iconStandsOut(canvasElement)).toBe(false);
	},
});

/**
 * Hephaestus's answer to a question asked in Slack did not fully reach Slack: Slack may show part of it or
 * none. The full answer is here, and the line says so without claiming which.
 */
export const NotFullyDeliveredToSlack = meta.story({
	args: { state: { kind: "notFullyInSlack" } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"Slack received only part of the answer or none of it. Read the full answer here.",
			),
		).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

const onTryAgain = fn();

/**
 * Hephaestus could not answer. Unlike Queued and Stopped, which only report, this line needs the
 * developer, so its icon takes the `destructive` tone and Try again is a full button.
 */
export const Failed = meta.story({
	args: {
		state: { kind: "failed", reason: "Hephaestus took too long to answer.", onTryAgain },
	},
	play: async ({ canvas, canvasElement, userEvent }) => {
		await expect(canvas.getByText("Hephaestus took too long to answer.")).toBeVisible();
		await expect(iconStandsOut(canvasElement)).toBe(true);
		const tryAgain = canvas.getByRole("button", { name: "Try again (Ada Lovelace, 10:42)" });
		await expectTargetSize(tryAgain);
		await userEvent.click(tryAgain);
		await expect(onTryAgain).toHaveBeenCalledOnce();
	},
});

/** The same line in the dark theme. */
export const FailedDark = meta.story({
	args: {
		state: { kind: "failed", reason: "Hephaestus took too long to answer.", onTryAgain: fn() },
	},
	globals: { theme: "dark" },
});

const onRetry = fn();

/** The server never stored it. Retry sends it again under the same request id, so it is never asked twice. */
export const NotSent = meta.story({
	args: {
		state: { kind: "notSent", reason: FOLLOW_UPS_FULL, onRetry },
	},
	play: async ({ canvas, canvasElement, userEvent }) => {
		await expect(canvas.getByText(`Message not sent — ${FOLLOW_UPS_FULL}`)).toBeVisible();
		await expect(iconStandsOut(canvasElement)).toBe(true);
		const retry = canvas.getByRole("button", { name: "Retry (Ada Lovelace, 10:42)" });
		await expectTargetSize(retry);
		await userEvent.click(retry);
		await expect(onRetry).toHaveBeenCalledOnce();
	},
});
