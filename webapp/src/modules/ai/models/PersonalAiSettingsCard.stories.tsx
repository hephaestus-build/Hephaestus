import { useState } from "react";
import { expect, fn, screen, userEvent, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import type { PersonalAiSettings } from "@/api/types.gen";
import { Button } from "@/components/ui/button";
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
	etag: '"1"',
} satisfies PersonalAiSettings;

const NEXT_STEPS =
	"Questions outside a workspace are not available yet. Each person must also allow AI for these questions in their settings.";

const onSave = fn();

const ready = (settings: PersonalAiSettings, pending = false) =>
	({ status: "ready", settings, pending, onSave }) as const;

/** The card beside a button that saves as another admin, who pauses the questions. */
function WithAnotherAdmin() {
	const [settings, setSettings] = useState<PersonalAiSettings>(configured);
	return (
		<div className="flex flex-col gap-4">
			<PersonalAiSettingsCard state={ready(settings)} />
			<Button
				variant="outline"
				onClick={() => setSettings({ ...configured, monthlyBudgetUsd: 0, etag: '"2"' })}
			>
				Another admin saves
			</Button>
		</div>
	);
}

/** The card beside a button that deletes a model as another admin, which the next read no longer lists. */
function WithModelDeletedElsewhere() {
	const [settings, setSettings] = useState<PersonalAiSettings>({
		...configured,
		models: [...models, { id: 4, displayName: "New model", tier: "CLOUD" }],
	});
	return (
		<div className="flex flex-col gap-4">
			<PersonalAiSettingsCard state={ready(settings)} />
			<Button variant="outline" onClick={() => setSettings(configured)}>
				Another admin deletes New model
			</Button>
		</div>
	);
}

const meta = preview.meta({
	component: PersonalAiSettingsCard,
	parameters: { layout: "padded" },
	args: { state: ready(configured) },
	decorators: [
		(Story) => (
			<div className="max-w-3xl">
				<Story />
			</div>
		),
	],
});

/** Saving sends all four values and the version that they started from. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/The installation limit also applies/u)).toBeVisible();
		const save = canvas.getByRole("button", { name: "Save settings" });
		await expect(canvas.getByText(`Setup is complete. ${NEXT_STEPS}`)).toBeVisible();
		await expect(save).toHaveAttribute("aria-disabled", "true");
		const budget = canvas.getByRole("textbox", { name: "Monthly budget for each person (USD)" });
		await userEvent.clear(budget);
		await userEvent.type(budget, "7.5");
		await userEvent.click(save);
		await expect(onSave).toHaveBeenCalledWith(
			{ inHouseModelId: 1, cloudModelId: 2, monthlyBudgetUsd: 200, personMonthlyBudgetUsd: 7.5 },
			configured.etag,
		);
	},
});

/** A fresh instance. A model that cannot answer is listed with the reason, and cannot be chosen. */
export const NotSetUp = meta.story({
	args: { state: ready({ models, etag: configured.etag }) },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("Choose an in-house model, a cloud model, or both."),
		).toBeVisible();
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
	args: { state: ready({ models: [], etag: configured.etag }) },
});

export const BudgetMissing = meta.story({
	args: { state: ready({ ...configured, personMonthlyBudgetUsd: undefined }) },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Set both monthly budgets to finish setup.")).toBeVisible();
	},
});

export const Paused = meta.story({
	args: { state: ready({ ...configured, monthlyBudgetUsd: 0 }) },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Questions are paused because a budget is $0.")).toBeVisible();
	},
});

export const OnlyCloudModel = meta.story({
	args: { state: ready({ ...configured, inHouseModelId: undefined }) },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				`Only people who allow cloud models have a working model. The in-house model is missing or unavailable. ${NEXT_STEPS}`,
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
		await expect(
			canvas.getByText("None of the selected models can answer right now."),
		).toBeVisible();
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
		await expect(canvas.getByRole("button", { name: "Save settings" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** Another admin paused the questions while this admin edited a budget. Nothing is saved over the pause. */
export const ChangedElsewhere = meta.story({
	render: () => <WithAnotherAdmin />,
	play: async ({ canvas }) => {
		const person = canvas.getByRole("textbox", { name: "Monthly budget for each person (USD)" });
		await userEvent.clear(person);
		await userEvent.type(person, "7.5");
		await userEvent.click(canvas.getByRole("button", { name: "Another admin saves" }));
		await canvas.findByText("These settings changed elsewhere");
		const alert = canvas.getByRole("alert");
		const budget = within(alert).getByText("Monthly budget for everyone (USD)", { selector: "dt" });
		await expect(budget.nextElementSibling).toHaveTextContent(/^0$/u);
		await expect(person).toHaveValue("7.5");
		const save = canvas.getByRole("button", { name: "Save settings" });
		await expect(save).toHaveAttribute("aria-disabled", "true");
		await expect(save).toHaveAccessibleDescription("These settings changed elsewhere");
	},
});

/** A form without an edit takes the new values, so a later save cannot put the old ones back. */
export const ChangedElsewhereWithoutAnEdit = meta.story({
	render: () => <WithAnotherAdmin />,
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Another admin saves" }));
		await waitFor(async () =>
			expect(
				canvas.getByRole("textbox", { name: "Monthly budget for everyone (USD)" }),
			).toHaveValue("0"),
		);
		await expect(canvas.queryByText("These settings changed elsewhere")).toBeNull();
		await expect(canvas.getByRole("button", { name: "Save settings" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** Keeping the edit keeps only what this admin changed, so the save names the new version and leaves the pause in place. */
export const ChangedElsewhereKeepEditing = meta.story({
	...ChangedElsewhere.input,
	play: async (context) => {
		await ChangedElsewhere.input.play(context);
		const { canvas } = context;
		canvas.getByRole("button", { name: "Keep editing my changes" }).focus();
		await userEvent.keyboard("{Enter}");
		await waitFor(async () =>
			expect(canvas.queryByText("These settings changed elsewhere")).toBeNull(),
		);
		await waitFor(async () =>
			expect(canvas.getByRole("heading", { name: "Questions outside a workspace" })).toHaveFocus(),
		);
		await userEvent.click(canvas.getByRole("button", { name: "Save settings" }));
		await expect(onSave).toHaveBeenLastCalledWith(
			{ inHouseModelId: 1, cloudModelId: 2, monthlyBudgetUsd: 0, personMonthlyBudgetUsd: 7.5 },
			'"2"',
		);
	},
});

/** A save that failed is over: another admin's equal change still meets the newer edit as a conflict. */
export const ChangedElsewhereAfterFailedSave = meta.story({
	render: () => <WithAnotherAdmin />,
	play: async ({ canvas }) => {
		const everyone = canvas.getByRole("textbox", { name: "Monthly budget for everyone (USD)" });
		await userEvent.clear(everyone);
		await userEvent.type(everyone, "0");
		await userEvent.click(canvas.getByRole("button", { name: "Save settings" }));
		await userEvent.clear(everyone);
		await userEvent.type(everyone, "150");
		await userEvent.click(canvas.getByRole("button", { name: "Another admin saves" }));
		await expect(await canvas.findByText("These settings changed elsewhere")).toBeVisible();
		await expect(everyone).toHaveValue("150");
	},
});

/** The button leaves with the alert, so focus goes to the heading and not to the page. */
export const ChangedElsewhereDiscard = meta.story({
	...ChangedElsewhere.input,
	play: async (context) => {
		await ChangedElsewhere.input.play(context);
		const { canvas } = context;
		canvas.getByRole("button", { name: "Discard my changes" }).focus();
		await userEvent.keyboard("{Enter}");
		await waitFor(async () =>
			expect(canvas.queryByText("These settings changed elsewhere")).toBeNull(),
		);
		await waitFor(async () =>
			expect(canvas.getByRole("heading", { name: "Questions outside a workspace" })).toHaveFocus(),
		);
		await expect(
			canvas.getByRole("textbox", { name: "Monthly budget for everyone (USD)" }),
		).toHaveValue("0");
		await expect(
			canvas.getByRole("textbox", { name: "Monthly budget for each person (USD)" }),
		).toHaveValue("5");
	},
});

/** The chosen model was deleted before the save. The select names it as gone, and Save waits for another choice. */
export const ChosenModelDeleted = meta.story({
	render: () => <WithModelDeletedElsewhere />,
	play: async ({ canvas }) => {
		const cloud = canvas.getByRole("combobox", { name: "Cloud model" });
		await userEvent.click(cloud);
		await userEvent.click(await screen.findByRole("option", { name: "New model" }));
		await waitFor(async () => expect(cloud).toHaveTextContent("New model"));
		await userEvent.click(canvas.getByRole("button", { name: "Another admin deletes New model" }));
		await waitFor(async () => expect(cloud).toHaveTextContent("Model no longer available"));
		await expect(
			canvas.getByText("This model is no longer available here. Choose another one."),
		).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Save settings" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** The last read failed, so the form shows the last known settings and keeps an edit. */
export const RefreshFailed = meta.story({
	args: {
		state: {
			...ready(configured),
			refreshFailure: { error: new TypeError("Failed to fetch"), pending: false, onRetry: fn() },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("These settings may be out of date")).toBeVisible();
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
