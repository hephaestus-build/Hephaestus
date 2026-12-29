import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import type { ReviewDetail, ReviewFileCoverage, ReviewJob } from "@/api/types.gen";
import { eventLabel } from "@/areas/reviews/practice-trace/fixtures";
import { ReviewRequestedNotice } from "@/areas/reviews/practice-trace/ReviewRequestedNotice";
import {
	PERSONAL_OUTCOMES,
	PERSONAL_CALLS,
	UTC_DAY_TITLE,
	WITHHELD_CONTENT,
} from "@/areas/reviews/vocabulary/review-content-state";
import { nothingPostedSentence } from "@/areas/reviews/vocabulary/withholding-defs";
import { DetailStackLink } from "@/components/patterns/details/drawer/DetailStackLink";
import { REVIEW_STATUS_DEFS } from "@/components/practice-vocabulary/review-status-defs";
import { formatCalendarDate } from "@/lib/dates";
import { withPageBehind } from "@/stories/decorators";
import { InLevelStack } from "@/stories/level-stack";
import { settledDrawerPanel } from "@/stories/overlay";
import { expectNoOverflowingElement, expectNoPanelOverflow } from "@/stories/reflow";
import {
	expectSectionHeadings,
	expectSectionLines,
	expectSectionsFold,
} from "@/stories/section-lines";
import { Stateful } from "@/stories/stateful";
import { minutesBefore } from "@/stories/story-clock";
import { deferred } from "@/test/async";
import { levelsOpenedBy, listOpenedBy } from "@/test/detail-stack";

import {
	personalReview,
	reviewAccounts,
	reviewDetailBackingOff,
	reviewDetailCancelledOnBudget,
	reviewDetailCompleted,
	reviewDetailExpiredRuntime,
	reviewDetailPreparationFailed,
	reviewDetailProcessingFailed,
	reviewDetailQueued,
	reviewDetailRunning,
	reviewDetailScanManyJobs,
	reviewDetailTimed,
	reviewDetailTimedOut,
	reviewFeedbackChecksOf,
	reviewTraceOf,
	reviewCostTwoAttempts,
	reviewUsageTwoAttempts,
	utcDayOf,
	withheldReview,
} from "./fixtures";
import { forgetLevelFolds } from "./level-folds";
import { SHEET_SECTIONS } from "./RecordSheet";
import { REQUEST_BLOCKED } from "./RequestReviewAction";
import { callJournal, reviewCall } from "./review-call-fixtures";
import { reviewLevel } from "./review-levels";
import { CALLS_DESCRIPTION } from "./ReviewCalls";
import { ReviewLevel, type ReviewLevelProps, JOBS_EXPIRED } from "./ReviewLevel";

const ready = (review: ReviewDetail): ReviewLevelProps["review"] => ({ status: "ready", review });

const REQUESTED_REVIEW_ID = "0f2b7c1e-9a3d-4c5b-8e1f-2d6a7b8c9d01";

const PRACTICES = "Every planned practice";

/** The row of one practice in the list of practices. */
const practiceRow = (panel: Pick<typeof screen, "getByRole">, practiceName: string) => {
	const row = panel.getByRole("rowheader", { name: practiceName }).closest("tr");
	if (row === null) {
		throw new Error(`${practiceName} has no row`);
	}
	return row;
};

/** The practices of one status, below the heading that names it. */
const practiceGroup = (panel: Pick<typeof screen, "getByRole">, name: string) => {
	const body = panel.getByRole("rowheader", { name }).closest("tbody");
	if (body === null) {
		throw new Error(`${name} has no practices`);
	}
	return body;
};

/** The value beside one of the sheet's fact labels. */
const factValue = (panel: HTMLElement, label: string) =>
	within(panel).getByText(label, { selector: "dt" }).nextElementSibling;

const meta = preview.meta({
	component: ReviewLevel,
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	decorators: [withPageBehind],
	tags: ["drawer-level"],
	args: {
		workspaceSlug: "demo",
		path: { behind: [{ label: "Practice reviews", depth: 0 }], onClose: fn() },
		review: ready(reviewDetailCompleted),
		eventLabel,
		feedbackChecks: { status: "ready", checks: [] },
		cancellation: { onCancel: fn(), pending: false },
		onRequestReview: fn(),
	},
	argTypes: { path: { control: false }, eventLabel: { control: false } },
	render: (args) => (
		<InLevelStack
			entry={reviewLevel(
				args.review.status === "ready" ? args.review.review.id : reviewDetailCompleted.id,
			)}
			path={args.path}
		>
			{(level) => <ReviewLevel {...args} {...level} />}
		</InLevelStack>
	),
	// A fold is kept in this browser, so every story starts with all sections open.
	beforeEach: () => {
		forgetLevelFolds("review");
		return () => forgetLevelFolds("review");
	},
});

const testReview = ready({
	...reviewDetailCompleted,
	origin: "TRIAL",
	practices: reviewDetailCompleted.practices.slice(0, 1),
});
async function expectPrivateTest() {
	const panel = within(await settledDrawerPanel());
	await expect(panel.getByText("This was a test of a practice.")).toBeVisible();
	await expect(panel.queryByText("No observation")).toBeNull();
	await expect(panel.queryByText("Private test answer")).toBeNull();
	await expect(panel.queryByRole("alert")).toBeNull();
}
export const TrialRefused = meta.story({
	args: { review: testReview, trial: undefined },
	play: expectPrivateTest,
});
export const TrialRemoved = meta.story({
	args: { review: testReview, trial: { outcomeRemoved: true } },
	play: expectPrivateTest,
});
export const TrialWithheld = meta.story({
	args: { review: testReview, trial: { outcomeRemoved: false, withheldReason: "RESULT_WITHHELD" } },
	play: expectPrivateTest,
});
export const TrialResult = meta.story({
	args: {
		review: testReview,
		trial: {
			outcomeRemoved: false,
			outcome: {
				outcome: "NOT_MET",
				summary: "Private test answer",
				explanation: "The guide omits the timeout.",
				citations: [],
				problems: [
					{
						summary: "Missing timeout",
						explanation: "The timeout has no unit.",
						severity: "MINOR",
						citations: [],
					},
				],
			},
		},
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("Not met · 1 problem")).toBeVisible();
		await expect(panel.getByText("Private test answer")).toBeVisible();
		await expect(panel.queryByText("No observation")).toBeNull();
	},
});

export const Default = meta.story({
	play: async ({ args, userEvent }) => {
		const panelElement = await settledDrawerPanel();
		const panel = within(panelElement);
		// The fixed order of every sheet.
		const headings = panel
			.getAllByRole("heading", { level: 3 })
			.map((heading) => heading.textContent);
		await expect(headings).toStrictEqual([
			SHEET_SECTIONS.what,
			SHEET_SECTIONS.state,
			"Every practice",
			SHEET_SECTIONS.technical,
		]);
		// Each practice stands under its state, and a withheld one says why.
		await expect(practiceGroup(panel, "Withheld (1)")).toHaveTextContent(
			/provider did not return them/u,
		);
		await expect(practiceGroup(panel, "Done (4)")).toHaveTextContent(/Met/u);
		await expect(panel.getByText(/It says nothing about feedback\./u)).toBeVisible();
		// One line between each two sections, one section size, and every section folds.
		await expectSectionLines(panelElement, 3);
		await expectSectionHeadings(panelElement);
		await expectSectionsFold(panelElement, userEvent);
		// Status, time from request and the finishing time once, in the status line.
		const status = panelElement.querySelector("[data-sheet-status]");
		await expect(status).toHaveTextContent(/Complete.*5 min from request.*finished/u);
		// The first attempt still holds its own start, so the queue and run stay split.
		const history = within(panel.getByRole("list", { name: "History" }));
		history.getByText("Asked for");
		history.getByText("Started");
		history.getByText("after 40 s in the queue");
		history.getByText("5 min after it was asked for");
		panel.getByText("Started by");
		panel.getByText(/Marked ready for review/u);
		panel.getByText("Review ID");
		// Inside Practice reviews the sheet links only its own lists, scoped to this review.
		for (const link of panel.queryAllByRole("link")) {
			const href = String(link.getAttribute("href"));
			if (href.includes("/admin/practices/reviews")) {
				await expect(href).toContain(`reviewId=${reviewDetailCompleted.id}`);
			}
		}
		await userEvent.click(panel.getByRole("button", { name: "Request another review" }));
		await expect(args.onRequestReview).toHaveBeenCalledOnce();
	},
});

/**
 * A board review on an admin route: its status, cost and coverage, and none of its observations
 * (ADR 0167 decision 3). Its title is the kind of work, and no list of observations opens from it.
 * Each of its times is a UTC day, so it says the date only and no wait or run time (ADR 0125
 * decision 14).
 */
export const BoardReview = meta.story({
	args: { review: ready(withheldReview(reviewDetailCompleted, "HIDDEN")) },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getAllByText(WITHHELD_CONTENT.HIDDEN)).toHaveLength(2);
		await expect(panel.queryByRole("table", { name: PRACTICES })).toBeNull();
		await expect(panel.queryByRole("link", { name: /met/iu })).toBeNull();
		const history = panel.getByRole("list", { name: "History" });
		panel.getByText("Review ID");
		const finished = formatCalendarDate(utcDayOf(reviewDetailCompleted.completedAt ?? new Date(0)));
		await expect(panel.getAllByTitle(UTC_DAY_TITLE).length).toBeGreaterThan(1);
		await expect(panel.getAllByText(finished).length).toBeGreaterThan(0);
		await expect(panel.queryByText(/from request/u)).toBeNull();
		await expect(history).not.toHaveTextContent(/in the queue|after it was asked for/u);
	},
});

/** Under how the review started, the person who asked for it. */
export const RequestedByAPerson = meta.story({
	args: {
		review: ready({
			...reviewDetailCompleted,
			origin: "REQUEST",
			requestedBy: reviewAccounts.grace,
		}),
	},
	play: async () => {
		await expect(factValue(await settledDrawerPanel(), "Started by")).toHaveTextContent(
			"Grace Hopper",
		);
	},
});

/** An admin can cancel a running board review. */
export const BoardReviewRunning = meta.story({
	args: { review: ready(withheldReview(reviewDetailRunning, "HIDDEN")) },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("button", { name: "Cancel review" })).toBeEnabled();
		await expect(panel.getAllByText(WITHHELD_CONTENT.HIDDEN)).toHaveLength(2);
	},
});

/** The submitted version that the review read ended: the row stays, the evidence does not. */
export const EvidenceNoLongerAvailable = meta.story({
	args: { review: ready(withheldReview(reviewDetailCompleted, "UNAVAILABLE")) },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getAllByText(WITHHELD_CONTENT.UNAVAILABLE)).toHaveLength(2);
		await expect(panel.queryByText(WITHHELD_CONTENT.HIDDEN)).toBeNull();
		await expect(panel.queryByRole("table", { name: PRACTICES })).toBeNull();
		await expect(panel.queryByText(/withdrawn|expired|erased/iu)).toBeNull();
	},
});

/**
 * The review of one person's work: staff read its work, status and practices, and no outcome. No row
 * claims that a practice recorded nothing.
 */
export const PersonalReview = meta.story({
	args: { review: ready(personalReview(reviewDetailCompleted)) },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getAllByText(PERSONAL_OUTCOMES, { exact: false })).toHaveLength(2);
		await expect(panel.getByText(PERSONAL_CALLS)).toBeVisible();
		await expect(practiceGroup(panel, "Done (4)")).toHaveTextContent("Private");
		await expect(panel.getByRole("table", { name: PRACTICES })).not.toHaveTextContent(
			/No observation|Met|Not met/u,
		);
		for (const column of ["Model calls", "Length", "When"]) {
			await expect(panel.queryByRole("columnheader", { name: column })).toBeNull();
		}
		await expect(panel.queryByRole("link", { name: /met|problems/iu })).toBeNull();
		await expect(panel.getByText("Cost").closest("div")).toHaveTextContent("$");
		await expect(panel.queryByText(/Review model calls|Tokens|Input from cache/u)).toBeNull();
		await expect(panel.queryByText(/^Jobs$|Attempt/u)).toBeNull();
		await expect(panel.queryByText(JOBS_EXPIRED)).toBeNull();
	},
});

const [firstPractice, secondPractice] = reviewDetailCompleted.practices;
if (firstPractice === undefined || secondPractice === undefined) {
	throw new Error("The completed review must have two practices");
}

/**
 * Each finished practice's counts open the Observations tab at exactly that practice's observations of this
 * review and that outcome, and its problems where it has a Not met result. Each link is named for
 * its practice too, since the same count can stand on several rows.
 */
export const PracticeCountsOpenTheirResults = meta.story({
	args: {
		review: ready({
			...reviewDetailCompleted,
			practices: [
				{
					...firstPractice,
					status: "DONE",
					reason: null,
					results: { met: 0, notMet: 2, doesNotApply: 0, couldNotDetermine: 1 },
				},
				{
					...secondPractice,
					status: "DONE",
					reason: null,
					results: { met: 1, notMet: 0, doesNotApply: 0, couldNotDetermine: 0 },
				},
			],
		}),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		const list = within(panel.getByRole("table", { name: PRACTICES }));
		const reviewId = reviewDetailCompleted.id;
		for (const [name, practice, outcome] of [
			[`2 not met, ${firstPractice.practiceName}`, firstPractice, "NOT_MET"],
			[
				`1 could not determine, ${firstPractice.practiceName}`,
				firstPractice,
				"COULD_NOT_DETERMINE",
			],
			[`Met, ${secondPractice.practiceName}`, secondPractice, "MET"],
		] as const) {
			const opened = listOpenedBy(list.getByRole("link", { name }));
			await expect(opened.list).toBe("results");
			await expect(opened.search).toMatchObject({
				reviewId,
				practiceSlug: practice.practiceSlug,
				outcome,
			});
		}
		const problems = listOpenedBy(
			list.getByRole("link", { name: `View problems, ${firstPractice.practiceName}` }),
		);
		await expect(problems.list).toBe("problems");
		await expect(problems.search).toMatchObject({
			reviewId,
			practiceSlug: firstPractice.practiceSlug,
		});
		await expect(
			list.queryByRole("link", { name: `View problems, ${secondPractice.practiceName}` }),
		).toBeNull();
	},
});

/**
 * A practice whose run produced an observation that Hephaestus refused is done, and it says why it holds no
 * observation, so it never reads as a practice that found nothing.
 */
export const PracticeWithRefusedObservation = meta.story({
	args: {
		review: ready({
			...reviewDetailCompleted,
			practices: [
				{
					...firstPractice,
					status: "DONE",
					reason: "quote_unverified",
					results: { met: 0, notMet: 0, doesNotApply: 0, couldNotDetermine: 0 },
				},
				{
					...secondPractice,
					status: "DONE",
					reason: null,
					results: { met: 1, notMet: 0, doesNotApply: 0, couldNotDetermine: 0 },
				},
			],
		}),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		const refused = practiceRow(panel, firstPractice.practiceName);
		const recorded = practiceRow(panel, secondPractice.practiceName);
		await expect(refused).toHaveTextContent(/failed one of Hephaestus’s checks/u);
		await expect(recorded).toHaveTextContent(/Met/u);
		await expect(recorded).not.toHaveTextContent(/failed one of Hephaestus’s checks/u);
	},
});

export const ResultsRecordedWhileReady = meta.story({
	args: {
		review: ready({
			...reviewDetailRunning,
			results: { met: 2, notMet: 1, doesNotApply: 0, couldNotDetermine: 0 },
			practices: [
				{
					...firstPractice,
					status: "READY",
					reason: null,
					results: { met: 1, notMet: 1, doesNotApply: 0, couldNotDetermine: 0 },
				},
				{
					...secondPractice,
					status: "READY",
					reason: null,
					results: { met: 0, notMet: 0, doesNotApply: 0, couldNotDetermine: 0 },
				},
				...reviewDetailCompleted.practices
					.filter((practice) => practice.status === "WITHHELD")
					.map((practice) => ({
						...practice,
						results: { met: 1, notMet: 0, doesNotApply: 0, couldNotDetermine: 0 },
					})),
			],
		}),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		const recorded = practiceRow(panel, firstPractice.practiceName);
		const captured = practiceRow(panel, secondPractice.practiceName);
		// Both wait for the same reason, so it stands once, in the heading of the group.
		await expect(
			practiceGroup(panel, "Ready (2) Everything it reads was captured."),
		).toContainElement(captured);
		for (const [name, outcome] of [
			["1 met", "MET"],
			["1 not met", "NOT_MET"],
		] as const) {
			const opened = listOpenedBy(
				within(recorded).getByRole("link", { name: `${name}, ${firstPractice.practiceName}` }),
			);
			await expect(opened.list).toBe("results");
			await expect(opened.search).toMatchObject({
				reviewId: reviewDetailRunning.id,
				practiceSlug: firstPractice.practiceSlug,
				outcome,
			});
		}
		await expect(within(captured).getAllByRole("link")).toHaveLength(1);
		const withheld = practiceGroup(panel, "Withheld (1)");
		await expect(withheld).toHaveTextContent(/provider did not return them/u);
		await expect(withheld).toHaveTextContent("Met");
	},
});

export const ActiveUsageNotRecordedYet = meta.story({
	args: {
		review: ready({
			...reviewDetailRunning,
			usage: {
				attempts: [],
				calls: 0,
				inputTokens: 0,
				outputTokens: 0,
			},
			cost: { costUsd: "0", priced: true, includesUpperBound: false },
		}),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		for (const label of [
			"Cost",
			"Review model calls",
			"Tokens read",
			"Tokens written",
			"Cache tokens",
			"Input from cache",
		]) {
			const fact = panel.getByText(label).closest("div");
			await expect(fact).toHaveTextContent("Not recorded yet");
		}
	},
});

/**
 * The review's feedback counts open the Feedback tab at exactly this review's feedback in that
 * delivery family, as its observation counts open the Observations tab. Each count carries its family's mark.
 */
export const FeedbackCountsOpenTheirFeedback = meta.story({
	args: {
		review: ready({
			...reviewDetailCompleted,
			feedback: {
				ready: 0,
				delivered: 2,
				unconfirmed: 0,
				withheld: 1,
				rejected: 1,
				replaced: 0,
				failed: 0,
			},
		}),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		const reviewId = reviewDetailCompleted.id;
		for (const [name, state] of [
			["2 delivered", "DELIVERED"],
			["2 withheld", ["WITHHELD", "REJECTED", "REPLACED"]],
		] as const) {
			const link = panel.getByRole("link", { name });
			const opened = listOpenedBy(link);
			await expect(opened.list).toBe("feedback");
			await expect(opened.search).toMatchObject({ reviewId, state });
			await expect(link.parentElement?.querySelector("svg[aria-hidden]")).not.toBeNull();
		}
	},
});

const onlyWithheld: ReviewDetail = {
	...reviewDetailCompleted,
	feedbackAfterReview: { work: "NO_FEEDBACK" },
	feedback: {
		ready: 0,
		delivered: 0,
		unconfirmed: 0,
		withheld: 1,
		rejected: 0,
		replaced: 0,
		failed: 0,
	},
};

/** All of the review's feedback for the work was withheld, so one line under the counts says why. */
export const NothingPostedOnTheWork = meta.story({
	args: {
		review: ready(onlyWithheld),
		nothingPosted: nothingPostedSentence([{ state: "WITHHELD", stopReason: "WORK_COPY_OFF" }]),
	},
	play: async () => {
		const feedback = factValue(await settledDrawerPanel(), "Feedback");
		await expect(feedback).toHaveTextContent("1 withheld");
		await expect(feedback).toHaveTextContent(
			"Nothing was posted on the work. Posting on the work is off here, so no copy went to the work.",
		);
	},
});

/** A reason that can be private to a person stays unnamed, also in this line. */
export const NothingPostedForAReasonNotShown = meta.story({
	args: {
		review: ready(onlyWithheld),
		nothingPosted: nothingPostedSentence([{ state: "WITHHELD", stopReason: "NOT_SENT_AGAIN" }]),
	},
	play: async () => {
		await expect(factValue(await settledDrawerPanel(), "Feedback")).toHaveTextContent(
			"Nothing was posted on the work. Hephaestus does not show the reason here.",
		);
	},
});

export const Running = meta.story({
	args: { review: ready(reviewDetailRunning) },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("button", { name: "Cancel review" })).toBeEnabled();
		await expect(panel.queryByRole("button", { name: "Request another review" })).toBeNull();
		// Processing starts when the attempt ends, so a running attempt shows only its own status.
		const execution = within(panel.getByRole("list", { name: "Jobs" }));
		execution.getByText("Running");
		await expect(execution.queryByText("Nothing to process")).toBeNull();
	},
});

/**
 * The route's answer to a cancel. The play settles it only after it has checked the cancel in
 * flight, so that check never races a timer.
 */
let cancelAnswer = deferred();

/**
 * Escape keeps the review open. Confirming returns focus to the pending action.
 * When the review stops, focus moves to Request another review.
 */
export const CancelByKeyboard = meta.story({
	args: { review: ready(reviewDetailRunning) },
	parameters: { chromatic: { disableSnapshot: true } },
	globals: { viewport: { value: "reflow" } },
	beforeEach: () => {
		cancelAnswer = deferred();
	},
	render: (args) => (
		<Stateful initial={{ review: reviewDetailRunning, cancelling: false }}>
			{({ review, cancelling }, set) => (
				<InLevelStack entry={reviewLevel(review.id)} path={args.path}>
					{(level) => (
						<ReviewLevel
							{...args}
							{...level}
							review={ready(review)}
							cancellation={{
								pending: cancelling,
								onCancel: () => {
									args.cancellation.onCancel();
									set({ review, cancelling: true });
									// The route's answer: the review stopped, and the read shows it.
									void cancelAnswer.promise.then(() => {
										set({ review: { ...review, status: "CANCELLED" }, cancelling: false });
									});
								},
							}}
						/>
					)}
				</InLevelStack>
			)}
		</Stateful>
	),
	play: async ({ args, userEvent }) => {
		await expect(window.innerWidth).toBe(320);
		const panelElement = await settledDrawerPanel();
		await expectNoPanelOverflow(panelElement);
		const panel = within(panelElement);
		const cancel = panel.getByRole("button", { name: "Cancel review" });
		cancel.focus();
		await userEvent.keyboard("{Enter}");
		const confirm = await screen.findByRole("alertdialog", { name: "Cancel this review?" });
		await expectNoOverflowingElement(confirm);
		await expect(confirm).toHaveAccessibleDescription(
			"The running review stops and cannot be resumed.",
		);
		const keep = within(confirm).getByRole("button", { name: "Keep review running" });
		await waitFor(async () => expect(keep).toHaveFocus());

		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(screen.queryByRole("alertdialog")).toBeNull());
		await expect(panelElement).toBeVisible();
		await expect(args.path.onClose).not.toHaveBeenCalled();
		await waitFor(async () => expect(cancel).toHaveFocus());

		await userEvent.keyboard("{Enter}");
		const again = await screen.findByRole("alertdialog", { name: "Cancel this review?" });
		await waitFor(async () =>
			expect(within(again).getByRole("button", { name: "Keep review running" })).toHaveFocus(),
		);
		await userEvent.tab();
		const confirmCancel = within(again).getByRole("button", { name: "Cancel review" });
		await expect(confirmCancel).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(args.cancellation.onCancel).toHaveBeenCalledOnce();
		await waitFor(async () => expect(screen.queryByRole("alertdialog")).toBeNull());
		await waitFor(async () => expect(cancel).toHaveFocus());
		await userEvent.keyboard("{Enter}");
		await expect(screen.queryByRole("alertdialog")).toBeNull();
		await expect(args.cancellation.onCancel).toHaveBeenCalledOnce();
		cancelAnswer.resolve();

		await waitFor(async () => expect(screen.queryByRole("alertdialog")).toBeNull());
		await waitFor(async () =>
			expect(panel.getByRole("button", { name: "Request another review" })).toHaveFocus(),
		);
	},
});

export const Queued = meta.story({
	args: { review: ready(reviewDetailQueued) },
	play: async () => {
		const panelElement = await settledDrawerPanel();
		await expect(panelElement.querySelector("[data-sheet-status]")).toHaveTextContent(
			/Queued.*asked for/u,
		);
		within(panelElement).getByText("Practices appear here as the review reaches them.");
		const execution = within(within(panelElement).getByRole("list", { name: "Jobs" }));
		execution.getByText("Queued");
		await expect(execution.queryByText("Nothing to process")).toBeNull();
	},
});

/** Between two attempts: the status line says the review moved on, and counts the practices it finished. */
export const Continuing = meta.story({
	args: {
		review: ready({
			...reviewDetailQueued,
			progress: {
				practicesEnded: 76,
				practicesTotal: 200,
				continuing: true,
				stage: "CONTINUING",
			},
		}),
	},
	play: async () => {
		const panelElement = await settledDrawerPanel();
		await expect(panelElement.querySelector("[data-sheet-status]")).toHaveTextContent(
			/Continuing.*76 of 200 practices finished/u,
		);
	},
});

export const BackingOff = meta.story({
	args: { review: ready(reviewDetailBackingOff) },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		within(panel.getByRole("list", { name: "History" })).getByText("Retry due");
		const execution = within(panel.getByRole("list", { name: "Jobs" }));
		execution.getByText("Attempt 1");
		execution.getByText("Attempt 2");
		execution.getByText(/out of memory/u);
		// The failed attempt ended with nothing to process; the queued retry has not reached processing.
		await expect(execution.getByText("Nothing to process").closest("li")).toHaveTextContent(
			"Attempt 1",
		);
	},
});

const REQUESTED = minutesBefore(30);
const afterRequest = (seconds: number) => new Date(REQUESTED.getTime() + seconds * 1000);

/**
 * A review whose job continued into a second attempt. The job keeps only that attempt's times; an
 * older review did not record its first start either.
 */
function continuedReview(
	status: ReviewDetail["status"],
	job: Partial<ReviewJob>,
	firstStartedAt: Date | null = null,
): ReviewDetail {
	const latest: ReviewJob = {
		id: "0a0a0a0a-1111-4111-8111-000000000101",
		attempt: 1,
		status: "COMPLETED",
		processingStatus: "DONE",
		availableAt: afterRequest(890),
		startedAt: afterRequest(894),
		completedAt: afterRequest(1117),
		errorMessage: null,
		traceId: "4bf92f3577b34da6a3ce929d0e0e4799",
		...job,
	};
	const done = status !== "RUNNING" && status !== "QUEUED";
	return {
		...reviewDetailCompleted,
		status,
		createdAt: REQUESTED,
		orderedAt: REQUESTED,
		completedAt: done ? afterRequest(1117) : null,
		activeJobCount: done ? 0 : 1,
		runtime: { firstStartedAt, jobs: [latest] },
	};
}

/**
 * Asked for, then the first attempt ran for about a quarter of an hour, and its job continued as a
 * second attempt that started 4 s after it became available. The whole review took 19 min from its
 * request; the 15 min before the second attempt were not a queue, and its 4 min were not the run.
 */
export const ContinuedPastItsFirstAttempt = meta.story({
	args: {
		review: ready(
			continuedReview("PARTIAL", {
				errorMessage: "The repository was unavailable.",
				status: "FAILED",
			}),
		),
	},
	play: async () => {
		const panelElement = await settledDrawerPanel();
		const panel = within(panelElement);
		const status = panelElement.querySelector("[data-sheet-status]");
		await expect(status).toHaveTextContent(/Partial.*19 min from request.*finished/u);
		await expect(status).not.toHaveTextContent(/ran |4 min/u);
		const historyList = panel.getByRole("list", { name: "History" });
		const history = within(historyList);
		await expect(history.queryByText("Started")).toBeNull();
		await expect(history.getByText("Latest attempt started").closest("li")).toHaveTextContent(
			"Attempt 2, after 4 s in the queue. When the review first started is no longer recorded.",
		);
		history.getByText("19 min after it was asked for");
		await expect(historyList).not.toHaveTextContent(/15 min|running|Retry due/u);
		const execution = panel.getByRole("list", { name: "Jobs" });
		await expect(execution).toHaveTextContent("Attempt 2");
		await expect(
			within(execution).getByRole("button", { name: "Copy error for Attempt 2" }),
		).toBeEnabled();
		await expect(execution).toHaveTextContent("The repository was unavailable.");
		// Traces and logs find an attempt by its job id; the random submission reference finds nothing.
		await expect(execution).toHaveTextContent(
			"Job ID 0a0a0a0a-1111-4111-8111-000000000101, as hephaestus.job.id in traces and job.id in logs",
		);
		await expect(execution).not.toHaveTextContent(/Trace ID|4bf92f3577b34da6a3ce929d0e0e4799/u);
	},
});

/**
 * A first attempt keeps its start, but the review finishes a minute after the worker. The history
 * gives the whole elapsed time.
 */
export const FirstAttemptKeepsItsStart = meta.story({
	args: {
		review: ready({
			...continuedReview("COMPLETE", { attempt: 0, availableAt: REQUESTED }),
			completedAt: afterRequest(1177),
		}),
	},
	play: async () => {
		const panelElement = await settledDrawerPanel();
		const panel = within(panelElement);
		await expect(panelElement.querySelector("[data-sheet-status]")).toHaveTextContent(
			/Complete.*20 min from request.*finished/u,
		);
		const history = within(panel.getByRole("list", { name: "History" }));
		history.getByText("Started");
		history.getByText("after 15 min in the queue");
		history.getByText("20 min after it was asked for");
		await expect(panel.getByRole("list", { name: "History" })).not.toHaveTextContent(/running/u);
		await expect(history.queryByText("Latest attempt started")).toBeNull();
		await expect(panel.getByRole("list", { name: "Jobs" })).toHaveTextContent("Attempt 1");
	},
});

/** The review recorded its first start, so a second attempt takes nothing away from the history. */
export const FirstStartStays = meta.story({
	args: { review: ready(continuedReview("PARTIAL", {}, afterRequest(5))) },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		const historyList = panel.getByRole("list", { name: "History" });
		const history = within(historyList);
		await expect(history.getByText("Started").closest("li")).toHaveTextContent(
			"after 5 s in the queue",
		);
		await expect(history.getByText("Latest attempt started").closest("li")).toHaveTextContent(
			"Attempt 2, after 4 s in the queue.",
		);
		await expect(historyList).not.toHaveTextContent(/no longer recorded/u);
	},
});

/** The second attempt still runs: it names when that attempt started and claims no end. */
export const ContinuedAndRunning = meta.story({
	args: {
		review: ready(
			continuedReview("RUNNING", {
				status: "RUNNING",
				processingStatus: "NONE",
				completedAt: null,
			}),
		),
	},
	play: async () => {
		const panelElement = await settledDrawerPanel();
		const panel = within(panelElement);
		const status = panelElement.querySelector("[data-sheet-status]");
		await expect(status).toHaveTextContent(/Running.*asked for/u);
		await expect(status).not.toHaveTextContent(/from request|started/u);
		const historyList = panel.getByRole("list", { name: "History" });
		const history = within(historyList);
		history.getByText("Asked for");
		history.getByText("Latest attempt started");
		await expect(history.getAllByRole("listitem")).toHaveLength(2);
		await expect(historyList).not.toHaveTextContent(/after it was asked for|running/u);
	},
});

export const ScanWithManyRuns = meta.story({
	args: { review: ready(reviewDetailScanManyJobs), onRequestReview: undefined },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		panel.getByText("Review of the repository");
		await expect(
			panel.queryByRole("link", { name: "See every review of this work" }),
		).not.toBeInTheDocument();
		await expect(panel.queryByText("Feedback", { exact: true })).not.toBeInTheDocument();
		await expect(panel.queryByText(/observations and feedback/u)).not.toBeInTheDocument();
		await expect(panel.getByRole("link", { name: "Open the report" })).toHaveAttribute(
			"href",
			expect.stringContaining(`/admin/practices/reviews/${reviewDetailScanManyJobs.id}/report`),
		);
		const runs = within(panel.getByRole("list", { name: "Jobs" })).getAllByRole("listitem");
		await expect(runs).toHaveLength(reviewDetailScanManyJobs.runtime?.jobs.length ?? 0);
	},
});

export const PartialScan = meta.story({
	args: {
		review: ready({
			...reviewDetailScanManyJobs,
			status: "PARTIAL",
			practices: reviewDetailScanManyJobs.practices.slice(0, 1).flatMap((practice) => [
				{
					...practice,
					itemCounts: { listed: 4, reviewed: 4, withheld: 0, notReviewed: 0 },
				},
				{
					...practice,
					practiceSlug: "states-its-license",
					practiceName: "The repository states its license",
					level: "ITEM" as const,
					itemCounts: { listed: 1, reviewed: 1, withheld: 0, notReviewed: 0 },
				},
			]),
		}),
		onRequestReview: undefined,
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("Its observations cover only the work it reached.")).toBeVisible();
		await expect(panel.getByText("Files: 4 reviewed, 4 listed")).toBeVisible();
		// A practice about the repository itself judges no file, so its row counts none.
		await expect(panel.getByText("The repository states its license")).toBeVisible();
		await expect(panel.getAllByText(/^Files:/u)).toHaveLength(1);
		await expect(panel.queryByText("Feedback", { exact: true })).not.toBeInTheDocument();
	},
});

/** Without its execution details the review keeps its request and its end, and claims no start. */
export const RuntimeExpired = meta.story({
	args: { review: ready(reviewDetailExpiredRuntime) },
	play: async () => {
		const panelElement = await settledDrawerPanel();
		const panel = within(panelElement);
		panel.getByText(JOBS_EXPIRED);
		panel.getByRole("table", { name: PRACTICES });
		await expect(panelElement.querySelector("[data-sheet-status]")).toHaveTextContent(
			/Failed.*5 min from request.*finished/u,
		);
		const history = within(panel.getByRole("list", { name: "History" }));
		history.getByText("5 min after it was asked for");
		await expect(history.queryByText(/^(?:Started|Latest attempt started)$/u)).toBeNull();
		await expect(history.queryByText(/in the queue/u)).toBeNull();
	},
});

/** A review that stops after a practice finished keeps that practice's results. */
export const TimedOutAfterSomeResults = meta.story({
	args: {
		review: ready({
			...reviewDetailTimedOut,
			results: { met: 1, notMet: 1, doesNotApply: 0, couldNotDetermine: 0 },
			practices: [
				{
					...firstPractice,
					status: "DONE",
					reason: null,
					results: { met: 1, notMet: 1, doesNotApply: 0, couldNotDetermine: 0 },
				},
			],
		}),
	},
	play: async () => {
		const panelElement = await settledDrawerPanel();
		const panel = within(panelElement);
		within(panel.getByRole("list", { name: "History" })).getByText(
			"It ran past the time it is allowed and was stopped.",
		);
		panel.getByText(/exceeded the 1200s timeout/u);
		panel.getByText("Observations recorded before it stopped remain in this review.");
		await expect(factValue(panelElement, "Observations")).toHaveTextContent(
			"1 met, 1 not met · View problems",
		);
	},
});

/**
 * A review with no results or feedback to show says "None available", not "None": "None" would read
 * as a clean result, and a review that failed in preparation checked nothing. Its version is an
 * identifier, so it sits under Technical.
 */
export const FailedInPreparation = meta.story({
	args: { review: ready(reviewDetailPreparationFailed) },
	play: async () => {
		const panelElement = await settledDrawerPanel();
		const panel = within(panelElement);
		await expect(factValue(panelElement, "Observations")).toHaveTextContent(/^None available$/u);
		await expect(factValue(panelElement, "Feedback")).toHaveTextContent(/^None available$/u);
		await expect(panel.queryByText(/before it stopped/u)).toBeNull();
		// One label in the whole sheet, and it is in Technical, not with the primary facts.
		const version = panel.getByText("Reviewed version");
		await expect(version.closest("[data-sheet-section]")).toHaveAttribute(
			"data-sheet-section",
			"technical",
		);
		await expect(version.nextElementSibling).toHaveTextContent(
			String(reviewDetailPreparationFailed.itemVersion),
		);
		panel.getByRole("button", { name: "Copy reviewed version" });
	},
});

export const ProcessingFailed = meta.story({
	args: { review: ready(reviewDetailProcessingFailed) },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		within(panel.getByRole("list", { name: "Jobs" })).getByText("Processing failed");
	},
});

export const CancelledOnBudget = meta.story({
	args: { review: ready(reviewDetailCancelledOnBudget) },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		within(panel.getByRole("list", { name: "History" })).getByText(
			"The review’s budget was used up.",
		);
	},
});

/** The words for each cost and cache figure are in `review-usage.test.ts`. */
export const CostPerAttempt = meta.story({
	args: {
		review: ready({
			...reviewDetailCompleted,
			cost: reviewCostTwoAttempts,
			usage: reviewUsageTwoAttempts,
		}),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		panel.getByText(/^\$0\.04 over 2 attempts/u);
		panel.getByText("7.7% of 26,000 tokens");
		await expect(panel.getByText("Attempt 2: $0.03")).toBeVisible();
		await expect(panel.getByText("13,000 tokens read · 614 written · 4 calls")).toBeVisible();
		await expect(panel.getByRole("link", { name: "Usage and budget" })).toHaveAttribute(
			"href",
			"/w/demo/admin/usage",
		);
	},
});

export const WithFeedbackChecks = meta.story({
	args: {
		feedbackChecks: { status: "ready", checks: reviewFeedbackChecksOf(reviewDetailCompleted) },
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		panel.getByRole("heading", { name: "Feedback checks of the review" });
	},
});

export const FeedbackChecksLoading = meta.story({
	args: { feedbackChecks: { status: "loading" } },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		panel.getByRole("heading", { name: "Feedback checks of the review" });
	},
});

/** A saved fold must not conceal a later failed read or its retry. */
export const FoldedFeedbackChecksFail = meta.story({
	args: {
		feedbackChecks: { status: "ready", checks: reviewFeedbackChecksOf(reviewDetailCompleted) },
	},
	play: async ({ args, mount, userEvent }) => {
		await mount();
		let panel = within(await settledDrawerPanel());
		await userEvent.click(panel.getByRole("button", { name: "Feedback checks of the review" }));
		await expect(
			panel.getByRole("button", { name: "Feedback checks of the review" }),
		).toHaveAttribute("aria-expanded", "false");
		const retry = fn();
		await mount(
			<InLevelStack entry={reviewLevel(reviewDetailCompleted.id)} path={args.path}>
				{(level) => (
					<ReviewLevel
						{...args}
						{...level}
						feedbackChecks={{
							status: "error",
							pending: false,
							error: { status: 500 },
							onRetry: retry,
						}}
					/>
				)}
			</InLevelStack>,
		);
		panel = within(await settledDrawerPanel());
		await expect(panel.getByText("We could not load the feedback checks")).toBeVisible();
		await expect(panel.getByRole("button", { name: "Retry" })).toBeVisible();
		await expect(panel.getByRole("button", { name: "Retry" })).toBeEnabled();
		await mount(
			<InLevelStack entry={reviewLevel(reviewDetailCompleted.id)} path={args.path}>
				{(level) => <ReviewLevel {...args} {...level} />}
			</InLevelStack>,
		);
		panel = within(await settledDrawerPanel());
		const restored = panel.getByRole("button", { name: "Feedback checks of the review" });
		await expect(restored).toHaveAttribute("aria-expanded", "false");
		await userEvent.click(restored);
		await expect(restored).toHaveAttribute("aria-expanded", "true");
	},
});

const failedWorkflow = reviewCall("Check the repository", {
	id: "failed-workflow",
	kind: "WORKFLOW",
	state: "FAILED",
	failureReason: "WORKFLOW_FAILED",
	practiceSlugs: [firstPractice.practiceSlug],
});

const failedPractice = (contentState: "KEPT" | "DELETED" | "HIDDEN", total = 1) =>
	ready({
		...reviewDetailCompleted,
		status: "PARTIAL",
		practices: [
			{
				...firstPractice,
				status: "WITHHELD",
				reason: "WORKFLOW_FAILED",
				results: { met: 0, notMet: 0, doesNotApply: 0, couldNotDetermine: 0 },
				itemCounts: { listed: total, reviewed: 0, withheld: total, notReviewed: 0 },
				failures: {
					total,
					steps: Array.from({ length: Math.min(20, total) }, (_, i) => ({
						id: i === 0 ? failedWorkflow.id : `other-${i}`,
						reason: "WORKFLOW_FAILED",
						itemCount: 1,
						contentState,
						...(contentState === "KEPT" && {
							message: "The workflow gave no result for this practice",
							at: "workflow.ts:4:7",
						}),
					})),
				},
			},
			secondPractice,
		],
	});

export const WithFailureMessage = meta.story({
	beforeEach: () => {
		window.localStorage.setItem("hephaestus:section-folded:review-level:calls", "true");
	},
	args: {
		review: failedPractice("KEPT"),
		calls: { status: "ready", journal: callJournal(reviewDetailCompleted.id, [failedWorkflow]) },
		callDetail: { state: { status: "loading" }, onSelect: fn() },
	},
	play: async ({ userEvent, args }) => {
		const panel = within(await settledDrawerPanel());
		const row = practiceRow(panel, firstPractice.practiceName);
		await expect(row).toHaveTextContent(
			"The workflow gave no result for this practice · workflow.ts:4:7",
		);
		await userEvent.click(
			within(row).getByRole("link", { name: `Show call for ${firstPractice.practiceName}` }),
		);
		await expect(args.callDetail?.onSelect).toHaveBeenCalledWith(failedWorkflow.id);
		await waitFor(async () =>
			expect(panel.getByText("Check the repository").closest("li")).toHaveFocus(),
		);
	},
});

export const MessageNoLongerStored = meta.story({
	args: {
		review: failedPractice("DELETED"),
		calls: {
			status: "ready",
			journal: callJournal(reviewDetailCompleted.id, [
				{ ...failedWorkflow, contentState: "DELETED" },
			]),
		},
	},
	play: async ({ userEvent }) => {
		const panel = within(await settledDrawerPanel());
		const row = practiceRow(panel, firstPractice.practiceName);
		await expect(row).toHaveTextContent("The details of this call are no longer available.");
		await expect(row).not.toHaveTextContent("workflow.ts");
		await userEvent.click(
			within(row).getByRole("link", { name: `Show call for ${firstPractice.practiceName}` }),
		);
		await waitFor(async () =>
			expect(panel.getByText("Check the repository").closest("li")).toHaveFocus(),
		);
	},
});

export const HiddenFailure = meta.story({
	args: {
		review: failedPractice("HIDDEN"),
		calls: {
			status: "ready",
			journal: callJournal(reviewDetailCompleted.id, [
				{ ...failedWorkflow, contentState: "HIDDEN" },
			]),
		},
	},
	play: async () => {
		const row = practiceRow(within(await settledDrawerPanel()), firstPractice.practiceName);
		await expect(row).toHaveTextContent("You do not have access to the details of this call.");
		await expect(row).not.toHaveTextContent("workflow.ts");
	},
});

export const MoreThanTwentyFailures = meta.story({
	args: {
		review: failedPractice("KEPT", 21),
		calls: {
			status: "ready",
			journal: callJournal(
				reviewDetailCompleted.id,
				Array.from({ length: 21 }, (_, i) => ({
					...failedWorkflow,
					id: i === 0 ? failedWorkflow.id : `other-${i}`,
				})),
			),
		},
	},
	play: async ({ userEvent }) => {
		const panel = within(await settledDrawerPanel());
		const row = practiceRow(panel, firstPractice.practiceName);
		await expect(row).toHaveTextContent("Showing the 20 most recent of 21 failed calls.");
		await expect(within(row).getAllByRole("link", { name: /Show call/u })).toHaveLength(20);
		await userEvent.click(
			within(row).getByRole("link", { name: `Show call 20 for ${firstPractice.practiceName}` }),
		);
		await waitFor(async () =>
			expect(panel.getAllByText("Check the repository").at(-1)?.closest("li")).toHaveFocus(),
		);
	},
});

/** Observations appear before the review calls. */
export const WithCalls = meta.story({
	args: { calls: { status: "ready", journal: callJournal(reviewDetailCompleted.id) } },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(await panel.findByText(CALLS_DESCRIPTION)).toBeVisible();
		const headings = panel
			.getAllByRole("heading", { level: 3 })
			.map((heading) => heading.textContent);
		await expect(headings.indexOf("Review calls")).toBe(headings.indexOf("Every practice") + 1);
		await expect(panel.getByText("Check issue link")).toBeVisible();
	},
});

/** A review with no recorded calls has no call section. */
export const WithoutCalls = meta.story({
	args: { calls: { status: "ready", journal: callJournal(reviewDetailCompleted.id, []) } },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.queryByRole("heading", { name: "Review calls" })).toBeNull();
	},
});

export const CallsLoading = meta.story({
	args: { calls: { status: "loading" } },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.queryByRole("heading", { name: "Review calls" })).toBeNull();
	},
});

export const CallsFailed = meta.story({
	args: { calls: { status: "error", pending: false, error: { status: 500 }, onRetry: fn() } },
	play: async ({ args, userEvent }) => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("We could not load the review calls")).toBeVisible();
		await userEvent.click(panel.getByRole("button", { name: "Retry" }));
		await expect(args.calls?.status === "error" && args.calls.onRetry).toHaveBeenCalledOnce();
	},
});

const COVERED: ReviewFileCoverage = {
	reviewId: reviewDetailCompleted.id,
	status: reviewDetailCompleted.status,
	practices: [
		{
			practiceSlug: "thin-controllers",
			practiceName: "Thin controllers",
			level: "MEMBER",
			item: null,
			counts: { listed: 0, notReviewed: 1, reviewed: 1, withheld: 0 },
		},
	],
	files: [
		{
			path: "server/src/review/ReviewController.java",
			pairs: [
				{ practiceSlug: "thin-controllers", status: "JUDGED", reason: null, resultId: "result-1" },
			],
		},
		{
			path: "server/src/review/ReviewService.java",
			pairs: [
				{ practiceSlug: "thin-controllers", status: "NOT_REVIEWED", reason: null, resultId: null },
			],
		},
	],
	fileCount: 2,
	truncated: false,
	excluded: [],
	excludedCount: 0,
	excludedTruncated: false,
};

/** The files each practice covered sit under every practice, and fold like the other sections. */
export const WithFiles = meta.story({
	args: { coverage: { status: "ready", coverage: COVERED } },
	play: async ({ userEvent }) => {
		const panel = within(await settledDrawerPanel());
		panel.getByRole("heading", { name: "Files" });
		const server = await panel.findByRole("treeitem", { name: "server" });
		// Its own headings sit under the section's.
		panel.getByRole("heading", { level: 4, name: "Per file" });
		await expect(server).toHaveTextContent("Partly reviewed");
		await userEvent.click(panel.getByRole("button", { name: "Files" }));
		await expect(panel.getByRole("button", { name: "Files" })).toHaveAttribute(
			"aria-expanded",
			"false",
		);
	},
});

export const FilesFailed = meta.story({
	args: { coverage: { status: "error", pending: false, error: { status: 404 }, onRetry: fn() } },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		// Not foldable while it fails, so a saved fold cannot hide the failure.
		await expect(panel.queryByRole("button", { name: "Files" })).toBeNull();
		await expect(
			await panel.findByText("We could not find the files this review covered"),
		).toBeVisible();
	},
});

/** What each observation says and its feedback stand in the row of the practice. */
export const WithObservations = meta.story({
	args: {
		review: ready(reviewDetailTimed),
		trace: { status: "ready", trace: reviewTraceOf(reviewDetailTimed) },
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("First feedback on the work delivered")).toBeVisible();
		const observation = panel.getByRole("link", {
			name: "The controller delegates before it does anything else",
		});
		await expect(levelsOpenedBy(observation)).toStrictEqual([
			"result:55555555-5555-5555-5555-555555555555",
		]);
	},
});

/**
 * The ask was accepted: the sheet keeps this review's own status and offers the way to the new one,
 * which says for itself whether it is queued or running.
 */
export const WithRequestedReview = meta.story({
	args: {
		review: ready({ ...reviewDetailCompleted, status: "PARTIAL", stopReason: "RESULT_WITHHELD" }),
		requestBlocked: REQUEST_BLOCKED.active,
		requestOutcome: (
			<ReviewRequestedNotice
				review={<DetailStackLink entry={reviewLevel(REQUESTED_REVIEW_ID)} single />}
			/>
		),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		const note = within(panel.getByRole("note"));
		// In this sheet's place, so Back returns to it.
		await expect(
			levelsOpenedBy(note.getByRole("link", { name: "View requested review" })),
		).toStrictEqual([`review:${REQUESTED_REVIEW_ID}`]);
		await expect(panel.getByRole("button", { name: "Request another review" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(panel.getAllByText(REVIEW_STATUS_DEFS.PARTIAL.label).length).toBeGreaterThan(0);
		await expect(panel.queryByText(REVIEW_STATUS_DEFS.RUNNING.label)).toBeNull();
	},
});

/** An admin turned practice reviews off while this review ran, and the history says so. */
export const StoppedWhenPracticeReviewsWereTurnedOff = meta.story({
	args: {
		review: ready({
			...reviewDetailCompleted,
			status: "PARTIAL",
			stopReason: "PRACTICES_DISABLED",
		}),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		const history = within(panel.getByRole("list", { name: "History" }));
		await expect(
			history.getByText(
				"Practice reviews were turned off while it ran, so it stopped. A later review can measure the rest.",
			),
		).toBeVisible();
	},
});

export const Loading = meta.story({
	args: { review: { status: "loading" } },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.queryByRole("heading", { name: SHEET_SECTIONS.what })).toBeNull();
	},
});

export const LoadFailed = meta.story({
	args: { review: { status: "error", pending: false, error: { status: 500 }, onRetry: fn() } },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		panel.getByText("We could not load this review");
		await expect(panel.getByRole("button", { name: "Retry" })).toBeEnabled();
	},
});

/** The connection is gone. The sheet keeps what it read, and one note says that this is not current. */
export const RefreshFailed = meta.story({
	args: {
		review: ready(reviewDetailRunning),
		refreshFailure: { error: new TypeError("Failed to fetch"), pending: false, onRetry: fn() },
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(
			panel.getByText("We could not refresh this review. It shows the last known state."),
		).toBeVisible();
		await expect(panel.getByRole("table", { name: PRACTICES })).toBeVisible();
	},
});

export const Reflow = meta.story({
	parameters: { chromatic: { disableSnapshot: true } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPanelOverflow(await settledDrawerPanel());
	},
});

export const AmbiguousHistoricalResults = meta.story({
	args: {
		review: ready({
			...reviewDetailCompleted,
			status: "PARTIAL",
			stopReason: "RESULT_WITHHELD",
			results: { met: 1, notMet: 1, doesNotApply: 0, couldNotDetermine: 0 },
			practices: reviewDetailCompleted.practices.slice(0, 1).map((practice) => ({
				...practice,
				status: "WITHHELD",
				reason: "LEGACY_AMBIGUOUS_RESULTS",
				results: { met: 1, notMet: 1, doesNotApply: 0, couldNotDetermine: 0 },
				itemCounts: { listed: 1, reviewed: 0, withheld: 1, notReviewed: 0 },
			})),
		}),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		const list = within(panel.getByRole("table", { name: PRACTICES }));
		await expect(list.getByText("Withheld (1)")).toBeVisible();
		await expect(
			list.getByText(
				"This review keeps several historical observations for the same practice and work without choosing one as its answer.",
			),
		).toBeVisible();
		await expect(list.queryByText("LEGACY_AMBIGUOUS_RESULTS")).toBeNull();
		// Partial is not an early stop: the History says why, and the sentence states only scope.
		within(panel.getByRole("list", { name: "History" })).getByText(
			"Its candidate observations were withheld.",
		);
		await expect(
			panel.getByText("Its observations and feedback cover only the practices it reviewed."),
		).toBeVisible();
		await expect(panel.queryByText(/ended early/u)).toBeNull();
	},
});

export const FeedbackNotWritten = meta.story({
	args: {
		review: ready({
			...reviewDetailCompleted,
			feedback: { ...onlyWithheld.feedback, withheld: 0 },
			feedbackAfterReview: { work: "NOT_WRITTEN" },
		}),
	},
	play: async () => {
		const panel = await settledDrawerPanel();
		await expect(factValue(panel, "Feedback")).toHaveTextContent(
			"Hephaestus could not write its comment on the work.",
		);
		await expect(panel).toHaveTextContent("Complete, feedback not written");
	},
});

export const NoComment = meta.story({
	args: {
		review: ready({
			...reviewDetailCompleted,
			feedback: { ...onlyWithheld.feedback, withheld: 0 },
			feedbackAfterReview: { work: "NO_FEEDBACK" },
		}),
	},
	play: async () => {
		const feedback = factValue(await settledDrawerPanel(), "Feedback");
		await expect(feedback).toHaveTextContent("Hephaestus has no comment on the work to show here.");
	},
});

export const CommentPosted = meta.story({
	args: { review: ready({ ...reviewDetailCompleted, feedbackAfterReview: { work: "FEEDBACK" } }) },
});

export const CommentPending = meta.story({
	args: { review: ready({ ...reviewDetailCompleted, feedbackAfterReview: { work: "PENDING" } }) },
});

export const FeedbackWritingFailed = meta.story({
	args: {
		review: ready({
			...reviewDetailCompleted,
			live: { ...reviewDetailCompleted.live, feedbackWriting: "FAILED" },
		}),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("No feedback was written for this review.")).toBeVisible();
	},
});
