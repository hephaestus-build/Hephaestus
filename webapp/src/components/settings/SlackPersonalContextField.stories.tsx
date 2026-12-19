import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";
import { Stateful } from "@/stories/stateful";
import { daysBefore } from "@/stories/story-clock";

import {
	SLACK_PERSONAL_CONTEXT_TERMS_VERSION,
	SlackPersonalContextField,
} from "./SlackPersonalContextField";

const meta = preview.meta({
	component: SlackPersonalContextField,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	decorators: [
		(Story) => (
			<div className="max-w-2xl">
				<Story />
			</div>
		),
	],
	args: {
		workspaceSlug: "hephaestustest",
		slackWorkspaceName: "hephaestus-test",
		granted: false,
		currentTermsVersion: SLACK_PERSONAL_CONTEXT_TERMS_VERSION,
		pending: false,
		onGrant: fn(),
		onRevoke: fn(),
	},
});

const SWITCH = { name: "Use my personal context in Slack DMs with hephaestus-test" };

/** Off: the terms show next to the switch, so the person reads them before turning it on. */
export const Off = meta.story({
	play: async ({ args, canvas }) => {
		await expect(canvas.getByText(/never uses your conversations in the app/u)).toBeVisible();
		await expect(canvas.getByRole("switch", SWITCH)).toHaveAccessibleDescription(
			/^Off\. Hephaestus does not use this yet\./u,
		);
		await userEvent.click(canvas.getByRole("switch", SWITCH));
		await expect(args.onGrant).toHaveBeenCalledWith(SLACK_PERSONAL_CONTEXT_TERMS_VERSION);
	},
});

/** On since the day the person turned it on. Turning it off is one action. */
export const On = meta.story({
	args: { granted: true, grantedAt: daysBefore(4) },
	play: async ({ args, canvas }) => {
		await expect(canvas.getByText(/^On since /u)).toBeVisible();
		await userEvent.click(canvas.getByRole("switch", SWITCH));
		await expect(args.onRevoke).toHaveBeenCalledOnce();
	},
});

/** The switch moves only when the server has the change; until then, the change is pending. */
export const TurnOnAndWait = meta.story({
	render: (args) => (
		<Stateful initial={{ granted: false, pending: false }}>
			{({ granted, pending }, set) => (
				<SlackPersonalContextField
					{...args}
					granted={granted}
					pending={pending}
					grantedAt={granted ? daysBefore(0) : undefined}
					onGrant={(version) => {
						args.onGrant(version);
						set({ granted, pending: true });
					}}
					onRevoke={() => {
						args.onRevoke();
						set({ granted, pending: true });
					}}
				/>
			)}
		</Stateful>
	),
	play: async ({ canvas }) => {
		const control = canvas.getByRole("switch", SWITCH);
		await userEvent.click(control);
		await expect(control).toHaveAttribute("aria-busy", "true");
		await expect(control).not.toBeChecked();
	},
});

/** A change is on its way to the server. */
export const Pending = meta.story({
	args: { granted: true, grantedAt: daysBefore(4), pending: true },
});

/** The Slack account is not linked to this Slack workspace, or Hephaestus is no longer installed. */
export const NotConnected = meta.story({
	args: { problem: { kind: "notConnected" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("Slack is not connected here");
	},
});

/** The terms changed after the page loaded (409): turning on waits for the new terms. */
export const TermsChanged = meta.story({
	args: { problem: { kind: "termsChanged" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("The terms changed");
		await expect(canvas.getByRole("switch", SWITCH)).toHaveAttribute("aria-disabled", "true");
	},
});

/** Newer terms than this page shows, while it is on: turning off still works. */
export const TermsNewerWhileOn = meta.story({
	args: {
		granted: true,
		grantedAt: daysBefore(30),
		currentTermsVersion: SLACK_PERSONAL_CONTEXT_TERMS_VERSION + 1,
	},
	play: async ({ args, canvas }) => {
		await expect(canvas.getByText("The terms changed")).toBeVisible();
		await userEvent.click(canvas.getByRole("switch", SWITCH));
		await expect(args.onRevoke).toHaveBeenCalledOnce();
	},
});

/** A workspace admin paused Slack: only turning off is offered. */
export const PausedWhileOn = meta.story({
	args: { granted: true, grantedAt: daysBefore(10), paused: true },
	play: async ({ args, canvas }) => {
		await expect(canvas.getByText("Slack is paused")).toBeVisible();
		await userEvent.click(canvas.getByRole("switch", SWITCH));
		await expect(args.onRevoke).toHaveBeenCalledOnce();
	},
});

/** Paused and off: turning on waits until Slack runs again. */
export const PausedWhileOff = meta.story({
	args: { paused: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("switch", SWITCH)).toHaveAttribute("aria-disabled", "true");
	},
});

export const SaveFailed = meta.story({
	args: { problem: { kind: "failed", error: { status: 503 } } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Your change was not saved")).toBeVisible();
	},
});

/** At 320 px, the label, the switch and the terms stay on the page. */
export const Narrow = meta.story({
	args: { granted: true, grantedAt: daysBefore(4) },
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
