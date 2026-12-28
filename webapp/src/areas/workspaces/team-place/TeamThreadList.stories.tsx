import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow, expectReachableControls } from "@/stories/reflow";
import { minutesBefore } from "@/stories/story-clock";

import {
	RUNNING_REVIEW_THREAD,
	LATER_REVIEW_THREAD,
	REVIEW_THREAD,
	UNAVAILABLE_REVIEW_THREAD,
} from "./fixtures";
import { TeamThreadList } from "./TeamThreadList";

const meta = preview.meta({
	component: TeamThreadList,
	parameters: { layout: "padded" },
	args: {
		state: { status: "ready", threads: [REVIEW_THREAD, LATER_REVIEW_THREAD] },
		selectedReviewId: REVIEW_THREAD.reviewId,
		threadLink: (thread) => <a href={`#${thread.reviewId}`} />,
	},
	decorators: [
		(Story) => (
			<div className="max-w-xs">
				<Story />
			</div>
		),
	],
});

/** One entry for each sealed review, the latest seal first, with the open one marked. There are no topic threads. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const items = canvas.getAllByRole("listitem");
		await expect(items[0]).toHaveTextContent(/\u2068Journey map\u2069, version 2/u);
		await expect(items[1]).toHaveTextContent(/\u2068Journey map\u2069, version 1/u);
		await expect(items[1]).toHaveAttribute("aria-current", "true");
		await expect(canvas.queryByText("Evidence no longer available")).toBeNull();
	},
});

/**
 * A review whose version is no longer available stays in the list with its number and seal time. It never says why
 * the version went, and its title is gone with its content.
 */
export const VersionUnavailable = meta.story({
	args: {
		state: { status: "ready", threads: [UNAVAILABLE_REVIEW_THREAD, LATER_REVIEW_THREAD] },
	},
	play: async ({ canvas }) => {
		const items = canvas.getAllByRole("listitem");
		await expect(canvas.getByRole("link", { name: "Version 1" })).toBeVisible();
		await expect(items[1]).toHaveTextContent(/Evidence no longer available/u);
		await expect(items[1]).not.toHaveTextContent(/Journey map|withdrawn|erased|expired/iu);
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading", rows: 3 } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("link")).toBeNull();
	},
});

export const Error = meta.story({
	args: {
		state: { pending: false, status: "error", error: new globalThis.Error("Network error") },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Reviews could not load")).toBeVisible();
	},
});

/** The title sits right under the page's own, so the outline skips no level. */
export const Empty = meta.story({
	args: { state: { status: "ready", threads: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { level: 2, name: "No reviews yet" })).toBeVisible();
	},
});

export const Reflow = meta.story({
	args: {
		state: {
			status: "ready",
			threads: [
				{
					reviewId: LATER_REVIEW_THREAD.reviewId,
					versionNumber: 2,
					contentState: "SHOWN",
					sealedAt: minutesBefore(20),
					itemTitle: "HospitalWayfindingUserJourneyMapForVisitorsAndStaff",
				},
				REVIEW_THREAD,
			],
		},
	},
	globals: { viewport: { value: "reflow" } },
	parameters: { chromatic: { viewports: [320] } },
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		await expectReachableControls([
			canvas.getByRole("link", { name: "\u2068Journey map\u2069, version 1" }),
			canvas.getByRole("link", {
				name: "\u2068HospitalWayfindingUserJourneyMapForVisitorsAndStaff\u2069, version 2",
			}),
		]);
	},
});

export const InProgress = meta.story({
	args: { state: { status: "ready", threads: [REVIEW_THREAD, RUNNING_REVIEW_THREAD] } },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("listitem")[0]).toHaveTextContent(/Running/u);
	},
});
