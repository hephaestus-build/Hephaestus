import { expect, fn, screen, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import type { PersonalAiSettings } from "@/api/types.gen";
import { expectSettledVisible } from "@/stories/overlay";

import { PersonalAiSettingsCard } from "./PersonalAiSettingsCard";

const models = [
	{ id: 1, displayName: "Campus model", tier: "IN_HOUSE" },
	{ id: 2, displayName: "Cloud model", tier: "CLOUD" },
	{ id: 3, displayName: "Unpriced model", tier: "CLOUD", problem: "PRICE_INCOMPLETE" },
] satisfies PersonalAiSettings["models"];

const configured = {
	inHouseModelId: 1,
	cloudModelId: 2,
	monthlyBudgetUsd: 200,
	personMonthlyBudgetUsd: 5,
	models,
} satisfies PersonalAiSettings;

const onSave = fn();

const ready = (settings: PersonalAiSettings, pending = false) =>
	({ status: "ready", settings, pending, onSave }) as const;

const meta = preview.meta({
	component: PersonalAiSettingsCard,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: { state: ready(configured) },
	decorators: [
		(Story) => (
			<div className="max-w-3xl">
				<Story />
			</div>
		),
	],
});

/** Saving sends all four values, because the server replaces the settings as a whole. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const save = canvas.getByRole("button", { name: "Save settings" });
		await expect(canvas.getByText("Set up for everyone who allows AI.")).toBeVisible();
		await expect(save).toBeDisabled();
		const budget = canvas.getByRole("textbox", { name: "Monthly budget for each person (USD)" });
		await userEvent.clear(budget);
		await userEvent.type(budget, "7.5");
		await userEvent.click(save);
		await expect(onSave).toHaveBeenCalledWith({
			inHouseModelId: 1,
			cloudModelId: 2,
			monthlyBudgetUsd: 200,
			personMonthlyBudgetUsd: 7.5,
		});
	},
});

/** A fresh instance. A model that cannot answer is listed with the reason, and cannot be chosen. */
export const NotSetUp = meta.story({
	args: { state: ready({ models }) },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Not set up: no model is chosen.")).toBeVisible();
		await userEvent.click(canvas.getByRole("combobox", { name: "Cloud model" }));
		await expectSettledVisible(await screen.findByRole("option", { name: "Cloud model" }));
		await expect(
			screen.getByRole("option", { name: "Unpriced model (Price incomplete)" }),
		).toHaveAttribute("aria-disabled", "true");
		await expect(screen.queryByRole("option", { name: "Campus model" })).toBeNull();
	},
});

/** No model is registered, so each list holds only "No model". */
export const NoModels = meta.story({
	args: { state: ready({ models: [] }) },
});

export const BudgetMissing = meta.story({
	args: { state: ready({ ...configured, personMonthlyBudgetUsd: undefined }) },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Not set up: a budget is missing.")).toBeVisible();
	},
});

export const Paused = meta.story({
	args: { state: ready({ ...configured, monthlyBudgetUsd: 0 }) },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Paused: a budget is 0.")).toBeVisible();
	},
});

export const OnlyCloudModel = meta.story({
	args: { state: ready({ ...configured, inHouseModelId: undefined }) },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"Set up only for people who allow cloud models, because no in-house model can answer.",
			),
		).toBeVisible();
	},
});

/** An edit in the catalog broke both saved models. They stay chosen, and each says why it answers nothing. */
export const SavedModelsStoppedAnswering = meta.story({
	args: {
		state: ready({
			...configured,
			models: [
				{ id: 1, displayName: "Campus model", tier: "UNDECLARED" },
				{ id: 2, displayName: "Cloud model", tier: "CLOUD", problem: "DISABLED" },
			],
		}),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Not set up: no chosen model can answer now.")).toBeVisible();
		await expect(canvas.getByText("Not declared")).toBeVisible();
		await expect(canvas.getByText("Off")).toBeVisible();
	},
});

/** An amount that the server refuses stays as typed and shows its error, so Save waits. */
export const AmountRefused = meta.story({
	play: async ({ canvas }) => {
		const budget = canvas.getByRole("textbox", { name: "Monthly budget for everyone (USD)" });
		await userEvent.clear(budget);
		await userEvent.type(budget, "10.005");
		await userEvent.tab();
		await expect(budget).toHaveAttribute("aria-invalid", "true");
		await expect(
			canvas.getByText("Enter an amount with at most two decimal places."),
		).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Save settings" })).toBeDisabled();
	},
});

export const Saving = meta.story({
	args: { state: ready(configured, true) },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Saving…" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

export const Loading = meta.story({ args: { state: { status: "loading" } } });

export const LoadError = meta.story({
	args: {
		state: {
			status: "error",
			error: new TypeError("Failed to fetch"),
			pending: false,
			onRetry: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("We could not load the settings for questions outside a workspace"),
		).toBeVisible();
	},
});

/** At 320 px each control moves under its label. */
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" } } });
