import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { expectUnavailable } from "@/test/controls";

import { Stateful } from "@/stories/stateful";

import { EmailPreferencesSection } from "./EmailPreferencesSection";

const ready = {
	status: "ready",
	preferences: {
		workspaceAlerts: true,
		emailAvailable: true,
		deliveryConfigured: true,
	},
	pending: false,
	onChange: fn(),
} as const;

const OBLIGATORY_EMAILS = /are not optional\.$/u;

const meta = preview.meta({
	component: EmailPreferencesSection,
	args: { state: ready },
	render: (args) => {
		const { state } = args;
		if (state.status !== "ready") {
			return <EmailPreferencesSection {...args} />;
		}
		return (
			<Stateful initial={state.preferences}>
				{(preferences, setPreferences) => (
					<EmailPreferencesSection
						{...args}
						state={{
							...state,
							preferences,
							onChange: (next) => {
								state.onChange(next);
								setPreferences({ ...preferences, ...next });
							},
						}}
					/>
				)}
			</Stateful>
		);
	},
});

export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText(OBLIGATORY_EMAILS)).toBeVisible();
		await expect(canvas.getByText(/do not affect feedback from practice reviews/u)).toBeVisible();
		const alerts = canvas.getByRole("switch", { name: "Connection alerts" });
		await expect(alerts).toBeChecked();
		await userEvent.click(alerts);
		await expect(alerts).not.toBeChecked();
		await expect(ready.onChange).toHaveBeenCalledWith({ workspaceAlerts: false });
		await userEvent.click(alerts);
		await expect(alerts).toBeChecked();
	},
});

export const Unsubscribed = meta.story({
	args: {
		state: {
			...ready,
			preferences: { ...ready.preferences, workspaceAlerts: false },
		},
	},
});

export const NoVerifiedAddress = meta.story({
	args: {
		state: {
			...ready,
			preferences: {
				...ready.preferences,
				emailAvailable: false,
				workspaceAlerts: false,
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(OBLIGATORY_EMAILS)).toBeNull();
		const alerts = canvas.getByRole("switch", { name: "Connection alerts" });
		await userEvent.click(alerts);
		await expect(alerts).not.toBeChecked();
		await expectUnavailable(alerts);
	},
});

export const DeliveryNotConfigured = meta.story({
	args: {
		state: {
			...ready,
			preferences: {
				...ready.preferences,
				deliveryConfigured: false,
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This server does not send emails.")).toBeVisible();
		await expect(canvas.queryByRole("switch")).toBeNull();
	},
});

export const Saving = meta.story({
	args: { state: { ...ready, pending: true } },
	play: async ({ canvas }) => {
		const alerts = canvas.getByRole("switch", { name: "Connection alerts" });
		alerts.focus();
		await userEvent.keyboard(" ");
		await expect(ready.onChange).not.toHaveBeenCalled();
		await expect(alerts).toHaveFocus();
		await expect(
			await canvas.findByText("Saving email choices…", {}, { timeout: 2000 }),
		).toHaveAttribute("role", "status");
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(OBLIGATORY_EMAILS)).toBeNull();
	},
});

export const LoadError = meta.story({
	args: {
		state: {
			pending: false,
			status: "error",
			error: new Error("Email preferences unavailable"),
			onRetry: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(OBLIGATORY_EMAILS)).toBeNull();
	},
});

export const NarrowDark = meta.story({
	args: {
		state: { ...ready, preferences: { ...ready.preferences, emailAvailable: false } },
	},
	globals: { viewport: { value: "reflow" }, theme: "dark" },
});
