import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import type { ModelAssignment } from "@/api/types.gen";

import { mockAvailableModels } from "./fixtures";
import { ModelAssignmentEditor } from "./ModelAssignmentEditor";

const inHouse: ModelAssignment = {
	purpose: "PRACTICE_REVIEW",
	dataHandlingTier: "IN_HOUSE",
	instanceModelId: 2,
	enabled: true,
	ready: true,
	timeoutSeconds: 600,
	servedTiers: ["IN_HOUSE", "CLOUD", "UNDECLARED"],
};

const SAVE = "Save changes to Practice reviews";

const meta = preview.meta({
	component: ModelAssignmentEditor,
	parameters: { layout: "padded" },
	args: {
		purpose: "PRACTICE_REVIEW",
		tiers: [
			{ tier: "IN_HOUSE", binding: inHouse, revision: 0 },
			{ tier: "CLOUD", revision: 0 },
		],
		availableModels: mockAvailableModels,
		ownProviderAllowed: true,
		practiceReviewsOff: false,
		onSave: fn(),
		onTurnOff: fn(),
	},
});

/** One Save for the tiers of the purpose. It is available only while a field differs from what is saved. */
export const Default = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		const save = canvas.getByRole("button", { name: SAVE });
		await expect(save).toHaveAttribute("aria-disabled", "true");
		await userEvent.click(save);
		await expect(args.onSave).not.toHaveBeenCalled();

		const use = canvas.getByRole("switch", { name: "Use this model for In-house" });
		await userEvent.click(use);
		await expect(save).not.toHaveAttribute("aria-disabled");
		await userEvent.click(use);
		await expect(save).toHaveAttribute("aria-disabled", "true");
	},
});

export const Empty = meta.story({
	args: {
		tiers: [
			{ tier: "IN_HOUSE", revision: 0 },
			{ tier: "CLOUD", revision: 0 },
		],
		availableModels: [],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: SAVE })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

/** A tier takes the model that serves its members from another tier, and the row says so. */
export const ServedByAnotherTier = meta.story({
	args: {
		tiers: [
			{ tier: "IN_HOUSE", binding: inHouse, revision: 0 },
			{
				tier: "CLOUD",
				revision: 0,
				serving: (
					<>
						Members who chose Cloud now get{" "}
						<span className="font-medium text-foreground">Local Llama (self-hosted)</span> from the
						In-house assignment.
					</>
				),
			},
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/^Members who chose Cloud now get/u)).toHaveTextContent(
			"Members who chose Cloud now get Local Llama (self-hosted) from the In-house assignment.",
		);
	},
});

export const Loading = meta.story({
	args: {
		tiers: [
			{ tier: "IN_HOUSE", binding: inHouse, revision: 0, pendingWrite: "SAVE" },
			{ tier: "CLOUD", revision: 0 },
		],
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("button", { name: "Saving… to Practice reviews" }),
		).toHaveAttribute("aria-disabled", "true");
	},
});

export const Error = meta.story({
	args: {
		tiers: [
			{
				tier: "IN_HOUSE",
				binding: inHouse,
				revision: 0,
				saveError: "This model is no longer shared with the workspace. Choose another model.",
			},
			{ tier: "CLOUD", revision: 0 },
		],
	},
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("switch", { name: "Use this model for In-house" }));
		await userEvent.click(canvas.getByRole("button", { name: SAVE }));
		await expect(
			canvas.getByText("This model is no longer shared with the workspace. Choose another model."),
		).toBeVisible();

		// A previous refusal still describes the model. The new error is in the timeout.
		await userEvent.click(canvas.getByRole("button", { name: "Advanced for In-house" }));
		const timeout = canvas.getByLabelText("Timeout (seconds) for In-house");
		await userEvent.clear(timeout);
		await userEvent.click(canvas.getByRole("button", { name: SAVE }));
		await expect(timeout).toHaveFocus();
		await expect(args.onSave).toHaveBeenCalledOnce();
	},
});

/** A Hephaestus answer stops after 15 minutes, so its timeout cannot be set longer. */
export const AnswerCeiling = meta.story({
	args: {
		purpose: "CONVERSATION",
		tiers: [
			{
				tier: "IN_HOUSE",
				binding: {
					...inHouse,
					purpose: "CONVERSATION",
					timeoutSeconds: 900,
					servedTiers: ["IN_HOUSE", "CLOUD"],
				},
				revision: 0,
			},
			{ tier: "CLOUD", revision: 0 },
		],
	},
	play: async ({ canvas, userEvent, args }) => {
		const advanced = canvas.getByRole("button", { name: "Advanced for In-house" });
		await userEvent.click(advanced);
		const timeout = canvas.getByLabelText("Timeout (seconds) for In-house");
		await userEvent.clear(timeout);
		await userEvent.type(timeout, "1200");
		await userEvent.click(advanced);
		await userEvent.click(canvas.getByRole("button", { name: "Save changes to Ask Hephaestus" }));
		await expect(canvas.getByLabelText("Timeout (seconds) for In-house")).toHaveFocus();
		await expect(
			canvas.getByText(
				"Hephaestus stops an answer after 15 minutes, so enter 900 seconds or less.",
			),
		).toBeVisible();
		await expect(args.onSave).not.toHaveBeenCalled();
	},
});
