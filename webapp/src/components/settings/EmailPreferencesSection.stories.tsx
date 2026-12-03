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
		workspaceAlerts: false,
		emailAvailable: true,
		deliveryConfigured: true,
		weeklyDigest: false,
		weeklyDigestAvailable: true,
	},
	pending: false,
	onChange: fn(),
} as const;

const meta = preview.meta({
	component: EmailPreferencesSection,
	tags: ["autodocs"],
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
		const product = canvas.getByRole("switch", { name: "Workspace connection alerts" });
		await expect(product).not.toBeChecked();
		await userEvent.click(product);
		await expect(product).toBeChecked();
		await expect(ready.onChange).toHaveBeenCalledWith({ workspaceAlerts: true });
		await userEvent.click(product);
		await expect(product).not.toBeChecked();
	},
});

export const ReporterUpdates = meta.story({
	play: async ({ canvas }) => {
		const updates = canvas.getByRole("switch", { name: "Your product feedback updates" });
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
		await userEvent.click(canvas.getByRole("switch", { name: "New product feedback" }));
		await expect(canvas.queryByRole("switch", { name: "New product feedback" })).toBeNull();
	},
});

export const Subscribed = meta.story({
	args: {
		state: {
			...ready,
			preferences: { ...ready.preferences, workspaceAlerts: true },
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
			},
		},
	},
	play: async ({ canvas }) => {
		const product = canvas.getByRole("switch", { name: "Workspace connection alerts" });
		await userEvent.click(product);
		await expect(product).not.toBeChecked();
		await expectUnavailable(product);
	},
});

export const DeliveryNotConfigured = meta.story({
	args: {
		state: {
			...ready,
			preferences: {
				...ready.preferences,
				deliveryConfigured: false,
				productFeedbackUpdates: false,
			},
		},
	},
});

export const RetainedSubscriptions = meta.story({
	args: {
		isAppAdmin: true,
		state: {
			...ready,
			preferences: {
				...ready.preferences,
				deliveryConfigured: false,
				emailAvailable: false,
				productFeedback: true,
			},
		},
	},
});

export const Saving = meta.story({
	args: { state: { ...ready, pending: true } },
	play: async ({ canvas }) => {
		await expectUnavailable(canvas.getByRole("switch", { name: "Workspace connection alerts" }));
		await expect(
			await canvas.findByText("Saving email choices…", {}, { timeout: 2000 }),
		).toHaveAttribute("role", "status");
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const LoadError = meta.story({
	args: {
		state: {
			pending: false,
			status: "error",
			error: new Error("Email preferences unavailable"),
			onRetry: fn(),
		},
	},
});

export const NarrowDark = meta.story({
	args: {
		isAppAdmin: true,
		state: { ...ready, preferences: { ...ready.preferences, emailAvailable: false } },
	},
	globals: { viewport: { value: "reflow" }, theme: "dark" },
});
