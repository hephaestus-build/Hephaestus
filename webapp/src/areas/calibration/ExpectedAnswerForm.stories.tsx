import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { ExpectedAnswerForm } from "./ExpectedAnswerForm";

const meta = preview.meta({
	component: ExpectedAnswerForm,
	args: {
		answer: {
			expected: "NOT_MET",
			reason: "The description repeats the title and gives no reason.",
		},
		sharedWithAdmins: true,
		onSave: fn(),
		onUseTheirs: fn(),
	},
});

/** Nothing changed yet, so there is nothing to save. */
export const Decided = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Save expected answer" })).toBeDisabled();
	},
});

/** Nobody decided: the case is tested, and not counted as right or wrong. */
export const NotDecided = meta.story({
	args: { answer: { reason: "" } },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.type(
			canvas.getByRole("textbox", { name: "Reason" }),
			"Unclear until the author answers.",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Save expected answer" }));
		await expect(args.onSave).toHaveBeenCalledWith({
			expected: undefined,
			reason: "Unclear until the author answers.",
		});
	},
});

/** An answer needs its reason. */
export const ReasonMissing = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.clear(canvas.getByRole("textbox", { name: "Reason" }));
		await userEvent.click(canvas.getByRole("button", { name: "Save expected answer" }));
		await expect(canvas.getByText("Give the reason for this answer.")).toBeVisible();
		await expect(args.onSave).not.toHaveBeenCalled();
	},
});

/** Another admin saved first. The draft stays, and their answer is shown beside it. */
export const Conflict = meta.story({
	args: {
		conflict: { expected: "MET", reason: "The linked issue gives the reason." },
	},
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText("Another admin changed this expected answer")).toBeVisible();
		await expect(canvas.getByRole("textbox", { name: "Reason" })).toHaveValue(
			"The description repeats the title and gives no reason.",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Use their answer" }));
		await expect(args.onUseTheirs).toHaveBeenCalledOnce();
	},
});

/** A case that was saved before cases were shared stays with the admin who saved it. */
export const OnlyYou = meta.story({
	args: { sharedWithAdmins: false },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Only you can read the answer and this reason.")).toBeVisible();
	},
});

export const Saving = meta.story({ args: { pending: true } });

export const ErrorState = meta.story({
	name: "Error",
	args: { error: "We could not find this test case." },
});
