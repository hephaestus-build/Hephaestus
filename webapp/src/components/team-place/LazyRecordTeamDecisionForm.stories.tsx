import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import {
	LazyRecordTeamDecisionForm,
	RecordTeamDecisionFormSkeleton,
} from "./LazyRecordTeamDecisionForm";

const meta = preview.meta({
	component: LazyRecordTeamDecisionForm,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		problemSummary: "The caregiver from the brief has no lane.",
		teamName: "Wayfinding",
		draft: { state: "OPEN", note: "" },
		onDraftChange: fn(),
		onRecord: fn(),
	},
	decorators: [
		(Story) => (
			<div className="max-w-xl">
				<Story />
			</div>
		),
	],
});

/** The form loads from its own code on first use and then reads as the form itself. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(await canvas.findByRole("form", { name: "Record a team decision" })).toBeVisible();
	},
});

/** While the code loads, a skeleton in the form's shape holds its place, so the open region does not jump. */
export const Loading = meta.story({
	render: () => <RecordTeamDecisionFormSkeleton />,
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("group", { name: "Loading the form" })).toHaveAttribute(
			"aria-busy",
			"true",
		);
		await expect(canvas.queryByRole("button", { name: "Record" })).toBeNull();
	},
});

/** A refused Record shows its reason inside the loaded form, as the form itself does. */
export const RecordError = meta.story({
	args: { recordError: "BUSY" },
	play: async ({ canvas }) => {
		await expect(
			await canvas.findByText("Another change is in progress. Try again."),
		).toBeVisible();
	},
});
