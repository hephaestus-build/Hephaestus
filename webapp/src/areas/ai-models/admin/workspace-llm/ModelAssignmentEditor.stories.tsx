import { expect, fn, screen } from "storybook/test";
import preview from "#.storybook/preview";

import { mockAvailableModels } from "./fixtures";
import { ModelAssignmentEditor } from "./ModelAssignmentEditor";

const meta = preview.meta({
	component: ModelAssignmentEditor,
	parameters: { layout: "padded" },
	args: {
		target: { purpose: "PRACTICE_REVIEW", tier: "IN_HOUSE" },
		binding: {
			purpose: "PRACTICE_REVIEW",
			dataHandlingTier: "IN_HOUSE",
			instanceModelId: 2,
			enabled: true,
			ready: true,
			timeoutSeconds: 600,
			servedTiers: ["IN_HOUSE", "CLOUD", "UNDECLARED"],
		},
		availableModels: mockAvailableModels,
		ownProviderAllowed: true,
		practiceReviewsOff: false,
		onSave: fn(),
		onTurnOff: fn(),
	},
});

export const Default = meta.story();

export const Empty = meta.story({
	args: { binding: undefined, availableModels: [] },
});

export const MissingModel = meta.story({
	args: { binding: undefined },
	play: async ({ canvas, userEvent, args }) => {
		const save = canvas.getByRole("button", { name: "Save assignment for In-house" });
		await userEvent.click(save);
		const model = canvas.getByRole("combobox");
		await expect(model).toHaveFocus();
		await expect(model).toHaveAccessibleDescription(/Choose the model this runs on/u);
		await expect(args.onSave).not.toHaveBeenCalled();
	},
});

export const Loading = meta.story({
	args: { pendingWrite: "SAVE" },
});

export const Error = meta.story({
	args: { saveError: "This model is no longer shared with the workspace. Choose another model." },
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Save assignment for In-house" }));
		await expect(
			canvas.getByText("This model is no longer shared with the workspace. Choose another model."),
		).toBeVisible();

		// A previous refusal still describes the model. The new error is in the timeout.
		await userEvent.click(canvas.getByRole("button", { name: /^Advanced/u }));
		const timeout = canvas.getByLabelText(/^Timeout \(seconds\)/u);
		await userEvent.clear(timeout);
		await userEvent.click(canvas.getByRole("button", { name: "Save assignment for In-house" }));
		await expect(timeout).toHaveFocus();
		await expect(args.onSave).toHaveBeenCalledOnce();
	},
});

/** A Hephaestus answer stops after 15 minutes, so its timeout cannot be set longer. */
export const AnswerCeiling = meta.story({
	args: {
		target: { purpose: "CONVERSATION", tier: "IN_HOUSE" },
		binding: {
			purpose: "CONVERSATION",
			dataHandlingTier: "IN_HOUSE",
			instanceModelId: 2,
			enabled: true,
			ready: true,
			timeoutSeconds: 900,
			servedTiers: ["IN_HOUSE", "CLOUD"],
		},
	},
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: /^Advanced/u }));
		const timeout = canvas.getByLabelText(/^Timeout \(seconds\)/u);
		await userEvent.clear(timeout);
		await userEvent.type(timeout, "1200");
		await userEvent.click(canvas.getByRole("button", { name: /^Advanced/u }));
		await userEvent.click(canvas.getByRole("button", { name: "Save assignment for In-house" }));
		await expect(canvas.getByLabelText(/^Timeout \(seconds\)/u)).toHaveFocus();
		await expect(
			canvas.getByText(
				"Hephaestus stops an answer after 15 minutes, so enter 900 seconds or less.",
			),
		).toBeVisible();
		await expect(args.onSave).not.toHaveBeenCalled();
	},
});

export const CompareRates = meta.story({
	args: {
		recentUsage: [
			{
				scope: "SHARED",
				modelId: 2,
				model: "Local Llama",
				day: new Date("2026-07-12T00:00:00Z"),
				calls: 120,
				failures: 2,
				meanSeconds: 2.4,
				costUsd: 0,
				incompleteCost: false,
				inputTokens: 1_000_000,
				outputTokens: 20_000,
				cacheReadTokens: 0,
				cacheWriteTokens: 0,
				operation: "REVIEW",
				timedCalls: 120,
			},
		],
		availableModels: [
			...mockAvailableModels,
			{
				scope: "WORKSPACE",
				id: 2,
				displayName: "Campus Qwen",
				connectionDisplayName: "Campus",
				dataHandlingTier: "IN_HOUSE",
				pricingMode: "PRICED",
				per1mInputUsd: 2,
				per1mOutputUsd: 5,
				reasoningEffort: "HIGH",
			},
		],
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("combobox"));
		await userEvent.click(await screen.findByRole("option", { name: /^Campus Qwen/u }));
		await expect(canvas.getByRole("columnheader", { name: "Now" })).toBeVisible();
		await expect(canvas.getByText("$2.10")).toBeVisible();
		await expect(
			canvas.getByText(/Currently serves In-house, Cloud, and No choice yet/u),
		).toBeVisible();
	},
});
