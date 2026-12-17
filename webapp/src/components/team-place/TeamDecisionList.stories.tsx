import { expect, fn, userEvent } from "storybook/test";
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

/** The records that arrived show, and a skeleton holds the place of each read still running. */
export const SomeLoading = meta.story({
	args: {
		state: { status: "ready", records: [DISMISSED_RECORD], loadingRows: 1 },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("article")).toHaveLength(1);
		await expect(
			canvas.queryByRole("heading", { name: "No team decisions on this review yet" }),
		).toBeNull();
	},
});

/** A failed read shows beside the records that arrived, with one Retry for every failed read. */
export const SomeFailed = meta.story({
	args: {
		state: {
			status: "ready",
			records: [DISMISSED_RECORD],
			failure: { pending: false, error: new globalThis.Error("Network error"), onRetry: fn() },
		},
	},
	play: async ({ args, canvas }) => {
		await expect(canvas.getAllByRole("article")).toHaveLength(1);
		await expect(canvas.getByText("Team decisions could not load")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		if (args.state.status === "ready") {
			await expect(args.state.failure?.onRetry).toHaveBeenCalledTimes(1);
		}
	},
});

/** A problem whose decisions the server will not show leaves the list unable to say that the team has none. */
export const Unavailable = meta.story({
	args: { state: { status: "ready", records: [], unavailable: true } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "Team decisions" })).toBeVisible();
		await expect(
			canvas.queryByRole("heading", { name: "No team decisions on this review yet" }),
		).toBeNull();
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
