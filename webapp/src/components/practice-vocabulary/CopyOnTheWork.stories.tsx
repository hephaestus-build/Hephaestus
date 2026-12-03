import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import type { ItemRef } from "@/api/types.gen";
import { hoursBefore, minutesAfter, minutesBefore } from "@/stories/story-clock";

import type { CopyProblem, CopyWords } from "./copy-on-the-work";
import { CopyOnTheWork } from "./CopyOnTheWork";

const ITEM: ItemRef = {
	id: "pr-42",
	kind: "PULL_REQUEST",
	label: "#42",
	title: "Split the payment service",
	provider: "GITHUB",
	url: "https://github.com/acme/shop/pull/42",
};

const WORDS: CopyWords = {
	summary: "The tests cover the new refund path. **One case is missing:** a refund of zero.",
	notes: [
		{
			kind: "LINE_NOTE",
			path: "src/refunds/RefundService.java",
			startLine: 40,
			endLine: 48,
			side: "RIGHT",
			body: "A refund of zero passes this check. Add a test that refuses it.",
		},
		{ kind: "FILE_NOTE", path: "docs/refunds.md", body: "Say that a refund needs a reason." },
	],
};

const PROBLEMS: CopyProblem[] = [
	{ problemId: "p-1", label: "A refund of zero is not tested", excluded: false },
	{ problemId: "p-2", label: "The refund reason is not documented", excluded: true },
];

/**
 * The copy on the work of one piece of feedback, on its owner's practice page. One story per state
 * of the card read, which the server derives from rows.
 */
const meta = preview.meta({
	component: CopyOnTheWork,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: { state: { status: "ready", copy: { copyState: "NONE", item: ITEM } } },
});

/** The review put nothing on the work. */
export const NoCopy = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This review put no copy on the work.")).toBeVisible();
	},
});

/** Hephaestus is still writing the copy, with the time it is due. */
export const Writing = meta.story({
	args: {
		state: {
			status: "ready",
			copy: { copyState: "PENDING", item: ITEM, deadlineAt: minutesAfter(90), problems: PROBLEMS },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/^Hephaestus is writing the copy on the work\./u)).toBeVisible();
		await expect(canvas.getByText(/^It is due by /u)).toBeVisible();
	},
});

/** Ready and about to post: its exact words, its notes and the problems it states. */
export const Staged = meta.story({
	args: {
		state: {
			status: "ready",
			copy: {
				copyState: "STAGED",
				item: ITEM,
				deadlineAt: minutesAfter(30),
				words: WORDS,
				problems: PROBLEMS,
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(await canvas.findByText(/A refund of zero passes this check/u)).toBeVisible();
		await expect(canvas.getByText("src/refunds/RefundService.java, lines 40 to 48")).toBeVisible();
		await expect(canvas.getByText("docs/refunds.md")).toBeVisible();
		// A problem the person left out says so.
		await expect(canvas.getByText("Left out")).toBeVisible();
	},
});

export const AwaitingApproval = meta.story({
	args: {
		state: {
			status: "ready",
			copy: { copyState: "AWAITING_APPROVAL", item: ITEM, words: WORDS, problems: [] },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The copy waits for an admin to approve it.")).toBeVisible();
		await expect(canvas.queryByText("Problems in the copy")).toBeNull();
	},
});

export const Posting = meta.story({
	args: {
		state: {
			status: "ready",
			copy: { copyState: "POSTING", item: ITEM, startedAt: minutesBefore(1) },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/^Hephaestus is posting the copy on the work\./u)).toBeVisible();
	},
});

/** On the work, with a link to each posted copy. */
export const Posted = meta.story({
	args: {
		state: {
			status: "ready",
			copy: {
				copyState: "POSTED",
				item: ITEM,
				postedAt: hoursBefore(3),
				copies: [
					{
						id: "c-1",
						kind: "REVIEW",
						postedAt: hoursBefore(3),
						externalUrl: "https://github.com/acme/shop/pull/42#pullrequestreview-1",
					},
				],
				problems: PROBLEMS.slice(0, 1),
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /View it on the work/u })).toHaveAttribute(
			"href",
			"https://github.com/acme/shop/pull/42#pullrequestreview-1",
		);
	},
});

/** The send ended, and nothing confirmed the copy on the work: an admin's recheck settles it. */
export const NotConfirmed = meta.story({
	args: {
		state: {
			status: "ready",
			copy: { copyState: "READBACK_FAILED", item: ITEM, startedAt: hoursBefore(1) },
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(/^Hephaestus could not confirm that the copy is on the work\./u),
		).toBeVisible();
	},
});

/** The person took it off the work: the words stay on their page. */
export const WithdrawnByYou = meta.story({
	args: {
		state: {
			status: "ready",
			copy: {
				copyState: "WITHDRAWN",
				item: ITEM,
				words: WORDS,
				withdrawnAt: hoursBefore(2),
				withdrawnBy: "PERSON",
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("You took the copy off the work.")).toBeVisible();
		await expect(canvas.getByText(/Your practice page keeps this feedback\.$/u)).toBeVisible();
	},
});

export const WithdrawnByAdmin = meta.story({
	args: {
		state: {
			status: "ready",
			copy: {
				copyState: "WITHDRAWN",
				item: ITEM,
				words: WORDS,
				withdrawnAt: hoursBefore(2),
				withdrawnBy: "ADMIN",
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("An admin took the copy off the work.")).toBeVisible();
	},
});

/** The copy was ready but not posted before its deadline: its words are kept. */
export const DeadlinePassed = meta.story({
	args: {
		state: {
			status: "ready",
			copy: { copyState: "DEADLINE_PASSED", item: ITEM, composed: true, words: WORDS },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/It was ready, and its words are kept\./u)).toBeVisible();
		await expect(await canvas.findByText(/One case is missing/u)).toBeVisible();
	},
});

/** The deadline passed before Hephaestus wrote the copy: there are no words to show. */
export const DeadlinePassedUnwritten = meta.story({
	args: {
		state: {
			status: "ready",
			copy: { copyState: "DEADLINE_PASSED", item: ITEM, composed: false },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Hephaestus did not finish writing it in time\./u)).toBeVisible();
		await expect(canvas.queryByText(/One case is missing/u)).toBeNull();
	},
});

/** Not posted, for a reason the person can read. */
export const Withheld = meta.story({
	args: {
		state: {
			status: "ready",
			copy: { copyState: "WITHHELD", item: ITEM, reason: "ITEM_MERGED" },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/The work was merged first\./u)).toBeVisible();
	},
});

/** A reason with no sentence of its own says only that the copy was not posted. */
export const WithheldOtherReason = meta.story({
	args: {
		state: {
			status: "ready",
			copy: { copyState: "WITHHELD", item: ITEM, reason: "VOLUME_CAPPED" },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The copy was not posted on the work.")).toBeVisible();
		await expect(canvas.queryByText(/VOLUME_CAPPED/u)).toBeNull();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Copy on the work")).toBeVisible();
		await expect(canvas.queryByText(/the work\./u)).toBeNull();
	},
});

export const LoadFailed = meta.story({
	args: {
		state: { status: "error", error: new Error("Network down"), onRetry: fn() },
	},
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText(/^We could not load the copy on the work/u)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /Try again|Retry/u }));
		if (args.state.status === "error") {
			await expect(args.state.onRetry).toHaveBeenCalledOnce();
		}
	},
});

/** A long path and its notes wrap inside a phone's width. */
export const Reflow = meta.story({
	...Staged.input,
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(
			await canvas.findByText("src/refunds/RefundService.java, lines 40 to 48"),
		).toBeVisible();
	},
});
