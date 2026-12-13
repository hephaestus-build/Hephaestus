import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow, expectReachableControls } from "@/stories/reflow";

import { ACTED_ON_RECORD, DISMISSED_RECORD, OPEN_RECORD } from "./decision-fixtures";
import { TeamDecisionList } from "./TeamDecisionList";

const meta = preview.meta({
	component: TeamDecisionList,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		state: { status: "ready", records: [OPEN_RECORD, ACTED_ON_RECORD, DISMISSED_RECORD] },
		questionLink: () => <a href="#decision-thread" />,
	},
	decorators: [
		(Story) => (
			<div className="max-w-xl">
				<Story />
			</div>
		),
	],
});

/** One current record per problem, newest first, with who can see them said before anyone records one. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"Every current member of the team sees these records and who recorded them.",
			),
		).toBeVisible();
		const records = canvas.getAllByRole("article");
		await expect(records).toHaveLength(2);
		await expect(records[0]).toHaveAccessibleName(/Ideate phase/u);
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading", rows: 2 } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Team decisions" })).toBeVisible();
		await expect(canvas.queryByRole("article")).toBeNull();
	},
});

export const Error = meta.story({
	args: {
		state: { pending: false, status: "error", error: new globalThis.Error("Network error") },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Team decisions could not load")).toBeVisible();
	},
});

export const Empty = meta.story({
	args: { state: { status: "ready", records: [] } },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("heading", { name: "No team decisions on this review yet" }),
		).toBeVisible();
		await expect(canvas.getByText(/only a member records it/u)).toBeVisible();
	},
});

export const Reflow = meta.story({
	...Default.input,
	globals: { viewport: { value: "reflow" } },
	parameters: { chromatic: { viewports: [320] } },
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		await expectReachableControls([
			...canvas.getAllByRole("link", { name: "Question this decision" }),
			canvas.getByRole("button", { name: "One earlier record" }),
		]);
	},
});
