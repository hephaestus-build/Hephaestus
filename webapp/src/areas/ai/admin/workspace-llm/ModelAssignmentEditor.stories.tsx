import { expect, fn } from "storybook/test";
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
