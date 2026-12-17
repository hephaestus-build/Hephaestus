import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { ProblemDecisionAction } from "./ProblemDecisionAction";
import { RecordTeamDecisionForm } from "./RecordTeamDecisionForm";

const meta = preview.meta({
	component: ProblemDecisionAction,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		hasDecision: false,
		open: false,
		onOpenChange: fn(),
		children: (
			<RecordTeamDecisionForm
				problemSummary="The caregiver from the brief has no lane."
				teamName="Wayfinding"
				draft={{ state: "OPEN", note: "" }}
				onDraftChange={fn()}
				onRecord={fn()}
			/>
		),
	},
});

/** Closed, the problem shows only the button. The form and its Record are not on the page. */
export const Closed = meta.story({
	play: async ({ args, canvas }) => {
		await expect(canvas.getByRole("button", { name: "Record a decision" })).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Record" })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Record a decision" }));
		await expect(args.onOpenChange).toHaveBeenCalledTimes(1);
	},
});

/** Open, the form shows with the one write on it. Opening the form wrote nothing. */
export const Open = meta.story({
	args: { open: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("form", { name: "Record a team decision" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Record" })).toBeVisible();
	},
});

/** A problem that has a decision says that a record replaces it. */
export const ReplacesADecision = meta.story({
	args: { hasDecision: true },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "Record a new decision" })).toBeVisible();
	},
});
