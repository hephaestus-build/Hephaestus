import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { mockAvailableModels } from "./fixtures";
import { ModelAssignmentEditor } from "./ModelAssignmentEditor";

const meta = preview.meta({
	component: ModelAssignmentEditor,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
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

export const Loading = meta.story({
	args: { pendingWrite: "SAVE" },
});

export const Error = meta.story({
	args: { saveError: "This model is no longer shared with the workspace. Choose another model." },
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Save assignment for In-house" }));
		await expect(
			canvas.getByText("This model is no longer shared with the workspace. Choose another model."),
		).toBeVisible();
	},
});

/** A Hephaestus answer stops after 15 minutes, so a longer timeout is lowered to 900 seconds when it is committed. */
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
	play: async ({ canvas, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: /^Advanced/u }));
		const timeout = canvas.getByLabelText(/^Timeout \(seconds\)/u);
		await userEvent.clear(timeout);
		await userEvent.type(timeout, "1200");
		await userEvent.click(canvas.getByRole("button", { name: "Save assignment for In-house" }));
		await expect(timeout).toHaveValue("900");
		await expect(args.onSave).toHaveBeenCalledWith(
			{ purpose: "CONVERSATION", tier: "IN_HOUSE" },
			expect.objectContaining({ timeoutSeconds: 900 }),
		);
	},
});
