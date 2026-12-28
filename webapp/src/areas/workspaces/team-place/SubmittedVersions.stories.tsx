import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";
import { minutesBefore } from "@/stories/story-clock";

import { RequestVersionReview } from "./RequestVersionReview";
import {
	type SubmittedVersionData,
	SubmittedVersions,
	listedVersionTitle,
	type VersionReview,
} from "./SubmittedVersions";
import { WithdrawTeamVersion } from "./WithdrawTeamVersion";

function version(
	number: number,
	review: VersionReview,
	overrides: Partial<SubmittedVersionData> = {},
): SubmittedVersionData {
	return {
		versionId: `v1000000-0000-4000-8000-00000000000${number}`,
		number,
		title: "Journey map",
		submittedAt: minutesBefore(1000 - number * 100),
		available: true,
		review,
		...overrides,
	};
}

const FINISHED = version(1, {
	kind: "REVIEW",
	status: "COMPLETE",
	open: { reviewId: "r1", isNewest: true },
});

const meta = preview.meta({
	component: SubmittedVersions,
	args: {
		state: {
			status: "ready",
			versions: [
				version(5, { kind: "NONE" }),
				version(4, { kind: "REVIEW", status: "RUNNING" }),
				version(3, { kind: "REVIEW", status: "FAILED" }),
				version(2, { kind: "NONE" }, { available: false, title: undefined }),
				FINISHED,
			],
		},
		versionLink: (versionId) => <a href={`#${versionId}`} />,
		reviewLink: (reviewId) => <a href={`#${reviewId}`} />,
		requestReview: (shown, headingId) => (
			<RequestVersionReview
				versionTitle={listedVersionTitle(shown)}
				onRequest={fn()}
				headingId={headingId}
			/>
		),
		withdraw: (shown, headingId) => (
			<WithdrawTeamVersion
				versionNumber={shown.number}
				versionTitle={listedVersionTitle(shown)}
				onWithdraw={fn()}
				headingId={headingId}
			/>
		),
	},
});

/**
 * Every version with where its review stands. One that has ended opens nothing, shows no review and cannot be
 * withdrawn again.
 */
export const Default = meta.story({
	play: async ({ canvas }) => {
		const rows = within(canvas.getByRole("list", { name: "Versions" })).getAllByRole("listitem");
		const [notRequested, running, failed, ended, finished] = rows;
		await expect(
			canvas.getByRole("link", { name: /^\u2068Journey map\u2069, version 5, submitted /u }),
		).toBeVisible();
		await expect(notRequested).toHaveTextContent("No review requested");
		await expect(canvas.getAllByRole("button", { name: /^Request review/u })).toHaveLength(1);
		await expect(running).toHaveTextContent("Running");
		await expect(failed).toHaveTextContent("Failed");
		await expect(ended).toHaveTextContent("Version 2");
		await expect(ended).toHaveTextContent("Evidence no longer available");
		await expect(ended).not.toHaveTextContent("No review requested");
		await expect(canvas.queryByRole("link", { name: /^Version 2/u })).toBeNull();
		await expect(finished).toHaveTextContent("Open the review");
		await expect(
			canvas.getAllByRole("button", { name: /^Withdraw \u2068Journey map/u }),
		).toHaveLength(4);
	},
});

/**
 * The Figma plugin sends no title, and each board counts its versions from 1. The time of submission tells the two
 * rows and their buttons apart, because a withdrawal cannot be undone.
 */
export const TwoBoardsWithoutATitle = meta.story({
	args: {
		state: {
			status: "ready",
			versions: [
				version(1, { kind: "NONE" }, { title: undefined, submittedAt: minutesBefore(5) }),
				version(
					1,
					{ kind: "NONE" },
					{
						versionId: "v1000000-0000-4000-8000-000000000009",
						title: undefined,
						submittedAt: minutesBefore(9),
					},
				),
			],
		},
	},
	play: async ({ canvas }) => {
		const names = canvas
			.getAllByRole("button", { name: /^Withdraw Submitted work, version 1, submitted /u })
			.map((button) => button.getAttribute("aria-label"));
		await expect(new Set(names).size).toBe(2);
	},
});

/** The newest review failed, so the link says that it opens an earlier one. */
export const NewestReviewFailed = meta.story({
	args: {
		state: {
			status: "ready",
			versions: [
				version(1, {
					kind: "REVIEW",
					status: "FAILED",
					open: { reviewId: "r1", isNewest: false },
				}),
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "Open the earlier review" })).toBeVisible();
	},
});

/** The newest version's review runs, so there is nothing to request, also not for an older version. */
export const NewestUnderReview = meta.story({
	args: {
		state: {
			status: "ready",
			versions: [version(2, { kind: "REVIEW", status: "RUNNING" }), version(1, { kind: "NONE" })],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: /^Request review/u })).toBeNull();
	},
});

/** The reviews are still loading, so a version without a known review claims nothing. */
export const ReviewsLoading = meta.story({
	args: {
		state: { status: "ready", versions: [version(2, { kind: "LOADING" }), FINISHED] },
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("No review requested")).toBeNull();
		await expect(
			canvas.getAllByRole("button", { name: /^Withdraw \u2068Journey map/u }),
		).toHaveLength(2);
	},
});

/** The reviews could not load. The versions stay, and each can still be withdrawn. */
export const ReviewsFailed = meta.story({
	args: {
		state: {
			status: "ready",
			versions: [version(2, { kind: "UNKNOWN" }), version(1, { kind: "UNKNOWN" })],
		},
		reviewsFailure: { error: new globalThis.Error("offline"), pending: false, onRetry: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The reviews of these versions could not load")).toBeVisible();
		await expect(canvas.queryByText("No review requested")).toBeNull();
		await expect(
			canvas.getAllByRole("button", { name: /^Withdraw \u2068Journey map/u }),
		).toHaveLength(2);
	},
});

/** The reviews loaded once and the last read failed: each version keeps its state, with a note. */
export const NotUpdating = meta.story({
	args: {
		state: { status: "ready", versions: [version(2, { kind: "NONE" }), FINISHED] },
		stale: true,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Reviews are not updating/u)).toBeVisible();
		await expect(canvas.getByText("No review requested")).toBeVisible();
		await expect(canvas.getByRole("button", { name: /^Request review/u })).toBeVisible();
	},
});

/** A server that is newer than this build can send a review status that this build has no words for. */
export const UnknownReviewStatus = meta.story({
	args: {
		state: {
			status: "ready",
			versions: [version(1, { kind: "REVIEW", status: "SOMETHING_NEW" })],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: /Unknown/u })).toBeVisible();
	},
});

export const Empty = meta.story({
	args: { state: { status: "ready", versions: [] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "No versions yet" })).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("list", { name: "Versions" })).toBeNull();
		await expect(canvas.queryByText("No versions yet")).toBeNull();
	},
});

export const ErrorState = meta.story({
	name: "Error",
	args: {
		state: {
			status: "error",
			error: new globalThis.Error("offline"),
			pending: false,
			onRetry: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Submitted versions could not load")).toBeVisible();
	},
});

/** A long title wraps at the reflow width, and the button stays in reach under it. */
export const LongTitle = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		state: {
			status: "ready",
			versions: [
				{
					...FINISHED,
					title:
						"Journey map of returning students who study part time and commute from the region",
				},
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("button", { name: /^Withdraw \u2068Journey map/u }),
		).toBeVisible();
		await expectNoPageOverflow();
	},
});
