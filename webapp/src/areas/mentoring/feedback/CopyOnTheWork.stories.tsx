import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import type { CardProblem, ItemRef } from "@/api/types.gen";
import { PracticeFeedbackCard } from "@/integrations/items/PracticeFeedbackCard";
import { exampleReference } from "@/stories/integrations/test-data";
import { NEW_FEEDBACK_CARD } from "@/stories/practice-feedback-cards-story-mock-data";
import { hoursBefore, minutesAfter, minutesBefore } from "@/stories/story-clock";

import type {
	CopyOnTheWork as CopyOnTheWorkData,
	CopyWords,
} from "@/components/practice-vocabulary/copy-on-the-work";
import { CopyOnTheWork, NoCopyOnTheWork } from "./CopyOnTheWork";

const ITEM: ItemRef = {
	id: "pr-42",
	kind: "github.pull_request",
	reference: exampleReference({
		provider: "GITHUB",
		kind: "github.pull_request",
		id: "42",
		nativeLabel: "#42",
		title: "Split the payment service",
		url: "https://github.com/acme/shop/pull/42",
	}),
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

const PROBLEMS: CardProblem[] = [
	{ problemId: "p-1", label: "A refund of zero is not tested" },
	{ problemId: "p-2", label: "The refund reason is not documented" },
];

function postedCopy() {
	return {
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
	} as const satisfies Extract<CopyOnTheWorkData, { copyState: "POSTED" }>;
}

/**
 * The copy on the work of one piece of feedback, on its owner's practice page. One story per state
 * of the card read, which the server derives from rows.
 */
const meta = preview.meta({
	component: CopyOnTheWork,
	parameters: { layout: "padded" },
	args: {
		state: {
			status: "ready",
			copy: { copyState: "NONE", item: ITEM },
		},
	},
});

/** The review put nothing on the work. */
export const NoCopy = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("There is no copy on the work to show.")).toBeVisible();
	},
});

/** The page reported a copy, but the request to read it found none. */
export const CopyAbsent = meta.story({
	render: () => <NoCopyOnTheWork />,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("There is no copy on the work to show.")).toBeVisible();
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
		// The deadline is for the start of the write, so the card promises no time for the post.
		await expect(
			canvas.getByText(/^If posting has not started by .+, the copy is not posted\.$/u),
		).toBeVisible();
		await expect(await canvas.findByText(/A refund of zero passes this check/u)).toBeVisible();
		// The preview of the work loads its code when it shows.
		await expect(
			await canvas.findByRole("link", { name: /^Open in GitHub/u }, { timeout: 3000 }),
		).toHaveAttribute("href", "https://github.com/acme/shop/pull/42");
		await expect(canvas.getByText("src/refunds/RefundService.java, lines 40 to 48")).toBeVisible();
		await expect(canvas.getByText("docs/refunds.md")).toBeVisible();
		await expect(canvas.getByText("The refund reason is not documented")).toBeVisible();
	},
});

/** A staged copy whose send has no deadline names no time. */
export const StagedWithoutDeadline = meta.story({
	args: {
		state: {
			status: "ready",
			copy: {
				copyState: "STAGED",
				item: ITEM,
				words: WORDS,
				problems: [],
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(/^The copy is ready\. Hephaestus posts it on the work\./u),
		).toBeVisible();
		await expect(canvas.queryByText(/has not started by/u)).toBeNull();
	},
});

/** A copy whose notes say everything has no summary, and shows its notes alone. */
export const WordsWithoutSummary = meta.story({
	args: {
		state: {
			status: "ready",
			copy: {
				copyState: "STAGED",
				item: ITEM,
				words: { notes: WORDS.notes },
				problems: [],
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(await canvas.findByText(/A refund of zero passes this check/u)).toBeVisible();
		await expect(canvas.queryByText(/One case is missing/u)).toBeNull();
	},
});

/**
 * A state that this build does not know, such as one that a newer server sends. The card says only
 * that it cannot show it, and claims nothing about the copy.
 */
export const UnknownState = meta.story({
	args: {
		state: {
			status: "ready",
			copy: { copyState: "UNKNOWN", item: ITEM },
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("The copy on the work has a state that this page cannot show."),
		).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

/** The reader disagreed and chose to remove the comment. */
export const RemovalAsked = meta.story({
	args: {
		state: {
			status: "ready",
			copy: { copyState: "REMOVAL_ASKED", item: ITEM },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/^You asked Hephaestus to remove its comment\./u)).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

export const Removed = meta.story({
	args: {
		state: {
			status: "ready",
			copy: { copyState: "REMOVED", item: ITEM },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This feedback is no longer on your work.")).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

export const Posting = meta.story({
	args: {
		state: {
			status: "ready",
			copy: {
				copyState: "POSTING",
				item: ITEM,
				startedAt: minutesBefore(1),
			},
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

export const TwoReceipts = meta.story({
	args: {
		state: {
			status: "ready",
			copy: {
				...postedCopy(),
				copies: [
					{ ...postedCopy().copies[0], kindLabel: { code: "REVIEW", text: "Review" } },
					{
						id: "c-2",
						postedAt: hoursBefore(2),
						kind: "LINE_NOTE",
						kindLabel: { code: "LINE_NOTE", text: "Comment at a place" },
					},
				],
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("link", { name: /Split the payment service.*#42/u }),
		).toHaveAttribute("href", "https://github.com/acme/shop/pull/42");
		await expect(canvas.getByRole("link", { name: /View copy 1 on the work/u })).toBeVisible();
		await expect(canvas.getByText("Comment at a place")).toBeVisible();
		await expect(canvas.queryByRole("link", { name: /View copy 2 on the work/u })).toBeNull();
	},
});

const TWO_COMMENTS = [
	{
		id: "c-1",
		kind: "REVIEW",
		postedAt: hoursBefore(3),
		externalUrl: "https://github.com/acme/shop/pull/42#pullrequestreview-1",
	},
	{
		id: "c-2",
		kind: "LINE_NOTE",
		postedAt: hoursBefore(3),
		externalUrl: "https://github.com/acme/shop/pull/42#discussion_r2",
	},
];

/** The edit ended before each comment showed its words. */
export const EditPartial = meta.story({
	args: {
		state: {
			status: "ready",
			copy: {
				...postedCopy(),
				copies: TWO_COMMENTS,
				edit: "PARTIAL",
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(/^Hephaestus could not confirm its last change on every comment\./u),
		).toBeVisible();
		await expect(canvas.getAllByRole("link", { name: /on the work/u })).toHaveLength(2);
	},
});

/** The send ended, and nothing confirmed the copy on the work. An admin can review it again. */
export const NotConfirmed = meta.story({
	args: {
		state: {
			status: "ready",
			copy: {
				copyState: "READBACK_FAILED",
				item: ITEM,
				startedAt: hoursBefore(1),
				checkable: true,
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				/^Hephaestus could not confirm that the copy is on the work\. An admin can review it again\./u,
			),
		).toBeVisible();
	},
});

/** Hephaestus looked for the copy and did not find it. Nobody knows whether it was there, and no check is left. */
export const NotFound = meta.story({
	args: {
		state: {
			status: "ready",
			copy: {
				copyState: "READBACK_FAILED",
				item: ITEM,
				startedAt: hoursBefore(1),
				checkable: false,
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(/^Hephaestus could not confirm that the copy is on the work\./u),
		).toBeVisible();
		await expect(canvas.queryByText(/review it again/u)).toBeNull();
	},
});

/** The person took it off the work in an earlier release: the words stay on their page. */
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

/** An admin took it off the work in an earlier release: the card says who did it. */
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
			copy: {
				copyState: "DEADLINE_PASSED",
				item: ITEM,
				words: WORDS,
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/It was ready, and its words are kept\./u)).toBeVisible();
		await expect(await canvas.findByText(/One case is missing/u)).toBeVisible();
	},
});

/** Any other reason says only that the copy was not posted. */
export const WithheldOtherReason = meta.story({
	args: {
		state: {
			status: "ready",
			copy: {
				copyState: "WITHHELD",
				item: ITEM,
				reason: "COMPOSER_WITHHELD",
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The copy was not posted on the work.")).toBeVisible();
		await expect(canvas.queryByText(/COMPOSER_WITHHELD/u)).toBeNull();
	},
});

/** A later review of the same work updated the copy, and the newer card shows it. */
export const UpdatedLater = meta.story({
	args: {
		state: {
			status: "ready",
			copy: {
				copyState: "UPDATED_LATER",
				item: ITEM,
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"A later review of this work updated the copy. The newer card for this work shows it.",
			),
		).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

export const Loading = meta.story({
	args: { state: { status: "loading" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("region", { name: "Copy on the work" })).toBeVisible();
		await expect(canvas.queryByText(/the work\./u)).toBeNull();
	},
});

export const LoadFailed = meta.story({
	args: {
		state: { status: "error", error: new Error("Network down"), onRetry: fn(), pending: false },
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

const onLearnMore = fn();

/** The section inside its card. Opening it does not follow the card's link to the practice. */
export const InsideItsCard = meta.story({
	args: { state: { status: "ready", copy: postedCopy() } },
	render: (args) => (
		<PracticeFeedbackCard
			card={{ ...NEW_FEEDBACK_CARD, state: "open", copySummary: { copyState: "POSTED" } }}
			copy={<CopyOnTheWork {...args} />}
			onLearnMore={onLearnMore}
		/>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Copy on the work" }));
		const section = within(await canvas.findByRole("region", { name: "Copy on the work" }));
		await expect(canvas.getAllByText("The copy is on the work.")).toHaveLength(1);
		await expect(section.queryByRole("button")).toBeNull();
		await expect(onLearnMore).not.toHaveBeenCalled();
	},
});

/** The page no longer shows the feedback: only the state and the link, with no words or problems. */
export const CopyOnly = meta.story({
	args: { copyOnly: true, state: { status: "ready", copy: postedCopy() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: /View it on the work/u })).toBeVisible();
		await expect(canvas.queryByText("Problems in the copy")).toBeNull();
		await expect(canvas.getAllByRole("link")).toHaveLength(1);
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

/** Hephaestus tried to post it and proved that it is not on the work. */
export const WithheldDeliveryFailed = meta.story({
	args: {
		state: {
			status: "ready",
			copy: { copyState: "WITHHELD", item: ITEM, reason: "DELIVERY_FAILED" },
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(/Hephaestus checked, and it is not on the work\./u),
		).toBeVisible();
	},
});
