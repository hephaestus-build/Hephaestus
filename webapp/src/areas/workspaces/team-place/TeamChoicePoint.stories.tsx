import { expect, fn, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import { CHOICE_POINT } from "./fixtures";
import { TeamChoicePoint } from "./TeamChoicePoint";

const meta = preview.meta({
	component: TeamChoicePoint,
	parameters: { layout: "padded" },
	args: {
		choicePoint: CHOICE_POINT,
		anchorLink: () => <a href="#version-1" />,
		decision: fn(),
	},
});

/** The options are proposals; "Record a decision" opens the member's form and records nothing by itself. */
export const Default = meta.story({
	play: async ({ args, canvas }) => {
		await expect(canvas.getAllByRole("listitem")).toHaveLength(3);
		await expect(
			canvas.getByText("Hephaestus proposes these options. A member records the team’s decision."),
		).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Record a decision" }));
		await expect(args.decision).toHaveBeenCalledOnce();
	},
});

/** An open form keeps the member's note. A link returns to the problem above the form. */
export const Draft = meta.story({
	args: { decision: "resume" },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Continue your decision" })).toHaveAttribute(
			"href",
			`#problem-${CHOICE_POINT.problemId}`,
		);
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

/** A reader who cannot record here sees the options alone. */
export const ReadOnly = meta.story({
	args: { decision: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});
