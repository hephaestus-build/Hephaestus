import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { expectUnavailable } from "@/test/controls";

import { Stateful } from "@/stories/stateful";

import { EmailPreferencesSection } from "./EmailPreferencesSection";

const ready = {
	status: "ready",
	preferences: {
		productFeedback: false,
		productFeedbackUpdates: true,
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
	args: { state: ready, isAppAdmin: false },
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

export const ReporterUpdates = meta.story({
	play: async ({ canvas }) => {
		const updates = canvas.getByRole("switch", { name: "Updates on your product feedback" });
		await expect(updates).toBeChecked();
		await userEvent.click(updates);
		await expect(updates).not.toBeChecked();
		await expect(ready.onChange).toHaveBeenCalledWith({ productFeedbackUpdates: false });
		await userEvent.click(updates);
		await expect(updates).toBeChecked();
		await expect(ready.onChange).toHaveBeenCalledWith({ productFeedbackUpdates: true });
	},
});

export const InstanceAdmin = meta.story({
	play: async ({ canvas }) => {
		const inbox = canvas.getByRole("switch", { name: "Product feedback inbox" });
		await expect(inbox).toBeChecked();
		await userEvent.click(inbox);
		await expect(ready.onChange).toHaveBeenCalledWith({ productFeedback: false });
		await expect(
			canvas.getByRole("switch", { name: "Updates on your product feedback" }),
		).toBeChecked();
	},
	args: {
		isAppAdmin: true,
		state: {
			...ready,
			preferences: {
				...ready.preferences,
				productFeedback: true,
			},
		},
	},
});

export const FormerInstanceAdmin = meta.story({
	args: {
		state: {
			...ready,
			preferences: {
				...ready.preferences,
				emailAvailable: false,
				productFeedback: true,
			},
		},
	},
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("switch", { name: "Product feedback inbox" }));
		await expect(canvas.queryByRole("switch", { name: "Product feedback inbox" })).toBeNull();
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
		const product = canvas.getByRole("switch", { name: "Connection alerts" });
		await userEvent.click(product);
		await expect(product).not.toBeChecked();
		await expectUnavailable(product);
	},
});

export const DeliveryNotConfigured = meta.story({
	args: {
		isAppAdmin: true,
		state: {
			...ready,
			preferences: {
				...ready.preferences,
				deliveryConfigured: false,
				productFeedback: true,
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
		await expectUnavailable(canvas.getByRole("switch", { name: "Connection alerts" }));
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
		isAppAdmin: true,
		state: { ...ready, preferences: { ...ready.preferences, emailAvailable: false } },
	},
	globals: { viewport: { value: "reflow" }, theme: "dark" },
});
