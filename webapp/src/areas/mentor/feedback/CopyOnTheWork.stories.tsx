import type { StoryContext } from "@storybook/react-vite";
import { expect, fn, screen, within } from "storybook/test";
import preview from "#.storybook/preview";

import type { ItemRef } from "@/api/types.gen";
import { PracticeFeedbackCard } from "@/components/practice-vocabulary/PracticeFeedbackCard";
import { expectSettledVisible } from "@/stories/overlay";
import { NEW_FEEDBACK_CARD } from "@/stories/practice-feedback-cards-story-mock-data";
import { hoursBefore, minutesAfter, minutesBefore } from "@/stories/story-clock";

import type {
	CopyOnTheWork as CopyOnTheWorkData,
	CopyProblem,
	CopyWords,
} from "@/components/practice-vocabulary/copy-on-the-work";
import type { CopyCommandOutcome, CopyCommands } from "./copy-commands";
import { CopyOnTheWork, type CopyOnTheWorkProps, NoCopyOnTheWork } from "./CopyOnTheWork";

const ITEM: ItemRef = {
	id: "pr-42",
	kind: "PULL_REQUEST",
	label: "#42",
	title: "Split the payment service",
	provider: "GITHUB",
	url: "https://github.com/acme/shop/pull/42",
};

/** The server's digest of the card; a confirmation sends back the one its preview showed. */
const REVISION = "rev-1";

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

const ZERO_REFUND: CopyProblem = {
	problemId: "p-1",
	label: "A refund of zero is not tested",
	excluded: false,
	exclusionAllowed: false,
};
const REASON_DOCS: CopyProblem = {
	problemId: "p-2",
	label: "The refund reason is not documented",
	excluded: true,
	exclusionAllowed: false,
};
const PROBLEMS = [ZERO_REFUND, REASON_DOCS];

function postedCopy() {
	return {
		revision: REVISION,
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
	} as const satisfies Extract<CopyOnTheWorkData, { copyState: "POSTED" }> &
		Pick<CopyCommands, "revision">;
}

/** The preview opens in a portal outside the story's canvas. */
async function screenDialog(name: string) {
	return within(await screen.findByRole("alertdialog", { name }));
}

/**
 * The copy on the work of one piece of feedback, on its owner's practice page. One story per state
 * of the card read, which the server derives from rows.
 */
const meta = preview.meta({
	component: CopyOnTheWork,
	parameters: { layout: "padded" },
	tags: ["autodocs"],
	args: {
		state: {
			status: "ready",
			copy: { revision: REVISION, allowedCommands: [], copyState: "NONE", item: ITEM },
		},
		onConfirm: fn(),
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

/** Hephaestus is still writing the copy, with the time it is due. */
export const Writing = meta.story({
	args: {
		state: {
			status: "ready",
			copy: {
				revision: REVISION,
				allowedCommands: [],
				copyState: "PENDING",
				item: ITEM,
				deadlineAt: minutesAfter(90),
				problems: PROBLEMS,
			},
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
				revision: REVISION,
				allowedCommands: [],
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
		await expect(canvas.getByText("src/refunds/RefundService.java, lines 40 to 48")).toBeVisible();
		await expect(canvas.getByText("docs/refunds.md")).toBeVisible();
		// A problem the person left out says so.
		await expect(canvas.getByText("Left out")).toBeVisible();
	},
});

/** A staged copy whose send has no deadline names no time. */
export const StagedWithoutDeadline = meta.story({
	args: {
		state: {
			status: "ready",
			copy: {
				revision: REVISION,
				allowedCommands: [],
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
				revision: REVISION,
				allowedCommands: [],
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
			copy: { revision: REVISION, allowedCommands: [], copyState: "UNKNOWN", item: ITEM },
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("The copy on the work has a state that this page cannot show."),
		).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

export const Posting = meta.story({
	args: {
		state: {
			status: "ready",
			copy: {
				revision: REVISION,
				allowedCommands: [],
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
				revision: REVISION,
				allowedCommands: [],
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

/** An edit runs, or waits for a limit of the provider: the links and the withdrawal stay. */
export const EditRunning = meta.story({
	args: {
		state: {
			status: "ready",
			copy: {
				...postedCopy(),
				allowedCommands: ["WITHDRAW"],
				copies: TWO_COMMENTS,
				edit: "RUNNING",
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/^Hephaestus is changing it\./u)).toBeVisible();
		await expect(canvas.getAllByRole("link", { name: /on the work/u })).toHaveLength(2);
		await expect(canvas.getByRole("button", { name: "Withdraw" })).toBeEnabled();
	},
});

/** The edit ended before each comment showed its words. */
export const EditPartial = meta.story({
	args: {
		state: {
			status: "ready",
			copy: {
				...postedCopy(),
				allowedCommands: ["WITHDRAW"],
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
		await expect(canvas.getByRole("button", { name: "Withdraw" })).toBeEnabled();
	},
});

/** The send ended, and nothing confirmed the copy on the work: an admin's recheck settles it. */
export const NotConfirmed = meta.story({
	args: {
		state: {
			status: "ready",
			copy: {
				revision: REVISION,
				allowedCommands: [],
				copyState: "READBACK_FAILED",
				item: ITEM,
				startedAt: hoursBefore(1),
			},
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
				revision: REVISION,
				allowedCommands: [],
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
				revision: REVISION,
				allowedCommands: [],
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
				revision: REVISION,
				allowedCommands: [],
				copyState: "DEADLINE_PASSED",
				item: ITEM,
				composed: true,
				words: WORDS,
			},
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
			copy: {
				revision: REVISION,
				allowedCommands: [],
				copyState: "DEADLINE_PASSED",
				item: ITEM,
				composed: false,
			},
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
			copy: {
				revision: REVISION,
				allowedCommands: [],
				copyState: "WITHHELD",
				item: ITEM,
				reason: "DELIVERY_FAILED",
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(/Hephaestus checked, and it is not on the work\./u),
		).toBeVisible();
	},
});

/** Any other reason says only that the copy was not posted. */
export const WithheldOtherReason = meta.story({
	args: {
		state: {
			status: "ready",
			copy: {
				revision: REVISION,
				allowedCommands: [],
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

/**
 * A later review of the same work updated the copy. The newer card has its buttons, so this card offers
 * none.
 */
export const UpdatedLater = meta.story({
	args: {
		state: {
			status: "ready",
			copy: {
				revision: REVISION,
				allowedCommands: [],
				copyState: "UPDATED_LATER",
				item: ITEM,
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"A later review of this work updated the copy. Use the newer card for this work to manage it.",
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

/** Withdraw shows what it removes, its result and its reverse, and sends only once confirmed. */
export const Withdraw = meta.story({
	args: {
		state: {
			status: "ready",
			copy: { ...postedCopy(), allowedCommands: ["WITHDRAW"] },
		},
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Withdraw" }));
		const dialog = await screenDialog("Withdraw the copy from the work?");
		await expect(dialog.getByText("1 copy on #42.")).toBeVisible();
		await expect(dialog.getByText(/Your practice page keeps this feedback\.$/u)).toBeVisible();
		await expect(
			dialog.getByText(
				"Later, you may be able to post the same words again. The card shows it when you can.",
			),
		).toBeVisible();
		await expect(args.onConfirm).not.toHaveBeenCalled();
		await userEvent.click(dialog.getByRole("button", { name: "Withdraw" }));
		await expect(args.onConfirm).toHaveBeenCalledOnce();
		await expect(args.onConfirm).toHaveBeenCalledWith({ command: "WITHDRAW" }, REVISION);
	},
});

const onLearnMore = fn();

/** Withdrawing the copy opens its preview without following the card's link to the practice. */
export const WithdrawFromCard = meta.story({
	args: Withdraw.input.args,
	render: (args) => (
		<PracticeFeedbackCard
			card={{ ...NEW_FEEDBACK_CARD, state: "open", copySummary: { copyState: "POSTED" } }}
			copy={<CopyOnTheWork {...args} />}
			onLearnMore={onLearnMore}
		/>
	),
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Copy on the work" }));
		const section = within(await canvas.findByRole("region", { name: "Copy on the work" }));
		await expect(canvas.getAllByText("The copy is on the work.")).toHaveLength(1);
		await userEvent.click(section.getByRole("button", { name: "Withdraw" }));
		const dialog = await screenDialog("Withdraw the copy from the work?");
		await expectSettledVisible(dialog.getByText("1 copy on #42."));
		await expect(onLearnMore).not.toHaveBeenCalled();
		await expect(args.onConfirm).not.toHaveBeenCalled();
	},
});

const withdrawnCopy = {
	revision: REVISION,
	copyState: "WITHDRAWN",
	item: ITEM,
	words: { notes: [] },
	withdrawnAt: hoursBefore(2),
	withdrawnBy: "PERSON",
} satisfies Extract<CopyOnTheWorkData, { copyState: "WITHDRAWN" }> & Pick<CopyCommands, "revision">;

/**
 * The card shows only its copy, because the page no longer shows the feedback. The person took the
 * copy off the work; the section says when, and nothing of the page keeping the feedback.
 */
export const CopyOnlyWithdrawn = meta.story({
	args: {
		copyOnly: true,
		state: {
			status: "ready",
			copy: { ...withdrawnCopy, allowedCommands: ["POST_EXACT"] },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("You took the copy off the work.")).toBeVisible();
		await expect(canvas.getByText(/Taken off .+\.$/u)).toBeVisible();
		await expect(canvas.queryByText(/practice page keeps/u)).toBeNull();
	},
});

/** The work changed before the copy went back. The reader can see why and cannot try again. */
export const CopyOnlyRefused = meta.story({
	args: {
		copyOnly: true,
		state: {
			status: "ready",
			copy: { ...withdrawnCopy, allowedCommands: [] },
		},
		outcome: { kind: "refused", reason: "work-moved-on" },
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("The work was merged, closed or updated first, so nothing was posted."),
		).toBeVisible();
		await expect(
			canvas.queryByRole("button", { name: "Put the copy back on the work" }),
		).toBeNull();
	},
});

/**
 * Put the copy back from a card that shows only its copy. The person never read the words on this
 * card, so the button and its preview speak of the copy, not of words.
 */
export const CopyOnlyPutBack = meta.story({
	args: CopyOnlyWithdrawn.input.args,
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.queryByRole("button", { name: "Post these exact words" })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Put the copy back on the work" }));
		const dialog = await screenDialog("Put the copy back on the work?");
		await expect(
			dialog.getByText(
				"Hephaestus posts the same copy on the work again. The card shows whether it is on it.",
			),
		).toBeVisible();
		await expect(dialog.queryByText(/words/u)).toBeNull();
		await userEvent.click(dialog.getByRole("button", { name: "Put the copy back on the work" }));
		await expect(args.onConfirm).toHaveBeenCalledWith({ command: "POST_EXACT" }, REVISION);
	},
});

/** While the copy goes back on the work, a card that shows only its copy says so without speaking of words. */
export const CopyOnlyPuttingBack = meta.story({
	args: {
		copyOnly: true,
		state: {
			status: "ready",
			copy: { ...withdrawnCopy, allowedCommands: [], pendingCommand: { command: "POST_EXACT" } },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent(
			"Putting the copy back on the work…",
		);
		await expect(canvas.queryByText(/words/u)).toBeNull();
		await expect(
			canvas.queryByRole("button", { name: "Put the copy back on the work" }),
		).toBeNull();
	},
});

/** A card that shows only its copy offers no other command while withdrawal runs. */
export const CopyOnlySending = meta.story({
	args: {
		copyOnly: true,
		state: {
			status: "ready",
			copy: {
				...postedCopy(),
				problems: [],
				allowedCommands: [],
				pendingCommand: { command: "WITHDRAW" },
			},
		},
	},
	render: (args) => (
		<PracticeFeedbackCard
			card={{
				kind: "copy-only",
				feedbackId: NEW_FEEDBACK_CARD.feedbackId,
				work: ITEM,
				preparedAt: hoursBefore(4),
				copySummary: { copyState: "POSTED" },
			}}
			copy={<CopyOnTheWork {...args} />}
		/>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Copy on the work" }));
		const section = within(await canvas.findByRole("region", { name: "Copy on the work" }));
		await expect(section.getByRole("status")).toHaveTextContent("Taking the copy off the work…");
		await expect(section.queryByRole("button", { name: "Withdraw" })).toBeNull();
	},
});

/** Withdraw from a card that shows only its copy: the preview says what leaves the work, and nothing of the page. */
export const CopyOnlyWithdraw = meta.story({
	args: {
		copyOnly: true,
		state: {
			status: "ready",
			copy: { ...postedCopy(), problems: [], allowedCommands: ["WITHDRAW"] },
		},
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Withdraw" }));
		const dialog = await screenDialog("Withdraw the copy from the work?");
		await expect(dialog.getByText("These copies are removed from the work.")).toBeVisible();
		await expect(dialog.queryByText(/practice page keeps/u)).toBeNull();
		await userEvent.click(dialog.getByRole("button", { name: "Withdraw" }));
		await expect(args.onConfirm).toHaveBeenCalledWith({ command: "WITHDRAW" }, REVISION);
	},
});

/** Post these exact words previews exactly the words that go on the work. */
export const PostExactWords = meta.story({
	args: {
		state: {
			status: "ready",
			copy: {
				copyState: "DEADLINE_PASSED",
				item: ITEM,
				composed: true,
				words: WORDS,
				revision: REVISION,
				allowedCommands: ["POST_EXACT", "REQUEST_NEW_COPY"],
			},
		},
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Post these exact words" }));
		const dialog = await screenDialog("Post these exact words?");
		await expect(await dialog.findByText(/A refund of zero passes this check/u)).toBeVisible();
		await expect(
			dialog.getByText(
				"Hephaestus posts exactly these words on the work. The card shows whether they are on it.",
			),
		).toBeVisible();
		await expect(
			dialog.getByText("Later, you may be able to withdraw them. The card shows it when you can."),
		).toBeVisible();
		await userEvent.click(dialog.getByRole("button", { name: "Post these exact words" }));
		await expect(args.onConfirm).toHaveBeenCalledOnce();
		await expect(args.onConfirm).toHaveBeenCalledWith({ command: "POST_EXACT" }, REVISION);
	},
});

export const RequestNewCopy = meta.story({
	args: {
		state: {
			status: "ready",
			copy: {
				copyState: "WITHHELD",
				item: ITEM,
				reason: "DELIVERY_FAILED",
				revision: REVISION,
				allowedCommands: ["REQUEST_NEW_COPY"],
			},
		},
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Request a new copy" }));
		const dialog = await screenDialog("Request a new copy?");
		await expect(
			dialog.getByText(/^Hephaestus writes a new copy\. Nothing is posted before it is written\./u),
		).toBeVisible();
		await expect(dialog.getByText("On #42.")).toBeVisible();
		await expect(
			dialog.getByText(
				"Once it is posted, you may be able to withdraw it. The card shows it when you can.",
			),
		).toBeVisible();
		await userEvent.click(dialog.getByRole("button", { name: "Request a new copy" }));
		await expect(args.onConfirm).toHaveBeenCalledOnce();
		await expect(args.onConfirm).toHaveBeenCalledWith({ command: "REQUEST_NEW_COPY" }, REVISION);
	},
});

/** Before the copy is posted, Exclude changes what will be posted. */
export const ExcludeProblem = meta.story({
	args: {
		state: {
			status: "ready",
			copy: {
				copyState: "STAGED",
				item: ITEM,
				deadlineAt: minutesAfter(30),
				words: WORDS,
				problems: [{ ...ZERO_REFUND, exclusionAllowed: true }],
				revision: REVISION,
				allowedCommands: [],
			},
		},
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: "Exclude: A refund of zero is not tested" }),
		);
		const dialog = await screenDialog("Leave this problem out of the copy?");
		await expect(dialog.getByText("A refund of zero is not tested")).toBeVisible();
		await expect(dialog.getByText("The copy leaves it out.")).toBeVisible();
		await expect(dialog.getByText("Later, you can include it again.")).toBeVisible();
		await userEvent.click(dialog.getByRole("button", { name: "Exclude" }));
		await expect(args.onConfirm).toHaveBeenCalledOnce();
		await expect(args.onConfirm).toHaveBeenCalledWith(
			{ command: "EXCLUDE_PROBLEM", problemId: "p-1" },
			REVISION,
		);
	},
});

/** On a posted copy, Include again edits the copy on the work. */
export const IncludeAgainPosted = meta.story({
	args: {
		state: {
			status: "ready",
			copy: {
				...postedCopy(),
				problems: [{ ...REASON_DOCS, exclusionAllowed: true }],
				allowedCommands: ["WITHDRAW"],
			},
		},
	},
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(
			canvas.getByRole("button", { name: "Include again: The refund reason is not documented" }),
		);
		const dialog = await screenDialog("State this problem in the copy again?");
		await expect(dialog.getByText("The refund reason is not documented")).toBeVisible();
		await expect(dialog.getByText("The posted copy is edited.")).toBeVisible();
		await expect(dialog.getByText("Later, you can exclude it again.")).toBeVisible();
		await userEvent.click(dialog.getByRole("button", { name: "Include again" }));
		await expect(args.onConfirm).toHaveBeenCalledOnce();
		await expect(args.onConfirm).toHaveBeenCalledWith(
			{ command: "INCLUDE_PROBLEM", problemId: "p-2" },
			REVISION,
		);
	},
});

/** While a command runs, the card says so and offers nothing else. */
export const CommandRunning = meta.story({
	args: {
		state: {
			status: "ready",
			copy: {
				...postedCopy(),
				problems: [{ ...ZERO_REFUND, exclusionAllowed: false }],
				allowedCommands: [],
				pendingCommand: { command: "WITHDRAW" },
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent("Taking the copy off the work…");
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

/**
 * A confirmation is on its way, and the card read after it has not come back: the old read's commands
 * are gone, and the card says only that something is sent.
 */
export const Sending = meta.story({
	args: {
		state: {
			status: "ready",
			copy: { ...postedCopy(), allowedCommands: ["WITHDRAW"] },
		},
		sending: true,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent("Sending your command…");
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

/**
 * The card is read again after a command, and the read has not come back: what it shows may be out of
 * date, so it says it checks, and offers no command.
 */
export const CheckingTheCopyAgain = meta.story({
	args: {
		state: {
			status: "ready",
			copy: { ...postedCopy(), allowedCommands: ["WITHDRAW"] },
		},
		checking: true,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent("Checking the copy again…");
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

/** A running command that this build does not know says only that something runs. */
export const UnknownCommandRunning = meta.story({
	args: {
		state: {
			status: "ready",
			copy: {
				...postedCopy(),
				allowedCommands: [],
				pendingCommand: { command: "SOMETHING_NEW" },
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent("A change to the copy is running…");
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

/** A known command whose state this build does not know: the card does not name the command. */
export const KnownCommandInUnknownState = meta.story({
	args: {
		commandUnknown: true,
		state: {
			status: "ready",
			copy: {
				...postedCopy(),
				allowedCommands: [],
				pendingCommand: { command: "WITHDRAW" },
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("status")).toHaveTextContent("A change to the copy is running…");
		await expect(canvas.queryByText("Taking the copy off the work…")).toBeNull();
	},
});

const OUTCOMES = {
	StaleRevision: [
		{ kind: "rejected", code: "card-command.rejected.stale-revision" },
		"The copy changed while you looked at it. Check it again, then confirm.",
	],
	NotAllowedNow: [
		{ kind: "rejected", code: "card-command.rejected.not-allowed-now" },
		"This is not possible now. The card shows what you can do.",
	],
	NotYetAvailable: [
		{ kind: "rejected", code: "card-command.rejected.not-yet-available" },
		"This is not available yet.",
	],
	ExclusionForbidden: [
		{ kind: "rejected", code: "card-command.rejected.exclusion-forbidden" },
		"Your workspace keeps this problem in the copy.",
	],
	OpenProposal: [
		{ kind: "rejected", code: "card-command.rejected.open-proposal" },
		"Hephaestus is already writing a new copy.",
	],
	PersonErased: [
		{ kind: "rejected", code: "card-command.person-erased" },
		"Your data was erased, so the copy cannot change.",
	],
	OperationIdReused: [
		{ kind: "rejected", code: "card-command.rejected.operation-id-reused" },
		"This confirmation was already used for another change. Choose the command again.",
	],
	RejectedOtherCode: [
		{ kind: "rejected", code: "card-command.rejected.something-new" },
		"We could not confirm this. Try again.",
	],
	RefusedAttemptLimit: [
		{ kind: "refused", reason: "attempt-limit" },
		"Hephaestus stopped after too many attempts.",
	],
	RefusedEditRefused: [
		{ kind: "refused", reason: "edit-refused" },
		"The work's host refused the edit twice. The posted copy stays as it was.",
	],
	RefusedDeadline: [{ kind: "refused", reason: "deadline" }, "Could not post in time."],
	RefusedPublishRefused: [
		{ kind: "refused", reason: "publish-refused" },
		"The new copy did not pass its checks twice, so it was not posted.",
	],
	RefusedWorkMovedOn: [
		{ kind: "refused", reason: "work-moved-on" },
		"The work was merged, closed or updated first, so nothing was posted.",
	],
	RefusedRestored: [
		{ kind: "refused", reason: "restored" },
		"The withdrawal was undone, so the copy stays on the work.",
	],
	RefusedOtherReason: [{ kind: "refused", reason: "something-new" }, "This did not work."],
} satisfies Record<string, [CopyCommandOutcome, string]>;

/** The card as posted, with what the last confirmation came back with. */
function outcomeInput([outcome, says]: [CopyCommandOutcome, string]) {
	const args: Partial<CopyOnTheWorkProps> = {
		state: { status: "ready", copy: { ...postedCopy(), allowedCommands: ["WITHDRAW"] } },
		outcome,
	};
	return {
		args,
		play: async ({ canvas }: StoryContext<CopyOnTheWorkProps>) => {
			await expect(canvas.getByText(says)).toBeVisible();
		},
	};
}

/** A confirmation that the server rejected: the copy did not change. One story per code. */
export const StaleRevision = meta.story(outcomeInput(OUTCOMES.StaleRevision));
export const NotAllowedNow = meta.story(outcomeInput(OUTCOMES.NotAllowedNow));
export const NotYetAvailable = meta.story(outcomeInput(OUTCOMES.NotYetAvailable));
export const ExclusionForbidden = meta.story(outcomeInput(OUTCOMES.ExclusionForbidden));
export const OpenProposal = meta.story(outcomeInput(OUTCOMES.OpenProposal));
export const PersonErased = meta.story(outcomeInput(OUTCOMES.PersonErased));
export const OperationIdReused = meta.story(outcomeInput(OUTCOMES.OperationIdReused));
export const RejectedOtherCode = meta.story(outcomeInput(OUTCOMES.RejectedOtherCode));
/** A command that settled refused. One story per reason. */
export const RefusedAttemptLimit = meta.story(outcomeInput(OUTCOMES.RefusedAttemptLimit));
export const RefusedEditRefused = meta.story(outcomeInput(OUTCOMES.RefusedEditRefused));
export const RefusedDeadline = meta.story(outcomeInput(OUTCOMES.RefusedDeadline));
export const RefusedPublishRefused = meta.story(outcomeInput(OUTCOMES.RefusedPublishRefused));
export const RefusedWorkMovedOn = meta.story(outcomeInput(OUTCOMES.RefusedWorkMovedOn));
export const RefusedRestored = meta.story(outcomeInput(OUTCOMES.RefusedRestored));
export const RefusedOtherReason = meta.story(outcomeInput(OUTCOMES.RefusedOtherReason));
