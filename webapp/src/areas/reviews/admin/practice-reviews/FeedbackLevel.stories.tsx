import { expect, fn, screen, userEvent as interactions, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import type { FeedbackBasis, ReviewFeedbackDetail } from "@/api/types.gen";
import { FEEDBACK_LOCATION_DEFS } from "@/areas/reviews/vocabulary/feedback-location-defs";
import { ModelLinkHostsContext } from "@/components/patterns/content/model-links";
import { withPageBehind } from "@/stories/decorators";
import { InLevelStack } from "@/stories/level-stack";
import { settledDrawerPanel } from "@/stories/overlay";
import { expectNoPanelOverflow } from "@/stories/reflow";
import { hoursBefore } from "@/stories/story-clock";
import { expectGenuinelyDisabled } from "@/test/controls";
import { levelsOpenedBy } from "@/test/detail-stack";
import { precedes } from "@/test/dom";

import {
	notFoundOnWork,
	RETRACTABLE_AND_UNKNOWN,
	UNACKNOWLEDGED_REMOVAL,
	unknownWriteOnWork,
	withdrawnFromWork,
} from "./feedback-delivery-fixtures";
import { feedbackMarkdownLoader } from "./feedback-markdown-loader";
import { FeedbackLevel } from "./FeedbackLevel";
import {
	awaitingApprovalFeedbackDetail,
	deliveredFeedbackDetail,
	failedFeedbackDetail,
	feedbackDetail,
	longFeedbackDetail,
	partialPackageFeedbackDetail,
	POSTED_SUMMARY_COMMENT_WITH_FOOTER_MARKER,
	PRACTICE_PAGE_TEXT,
	rejectedFeedbackDetail,
	replacedFeedbackDetail,
	restoredFeedbackDetail,
	reviewFeedbackDetail,
	uncertainWriteFeedbackDetail,
	withdrawnFeedbackDetail,
} from "./fixtures";
import { forgetLevelFolds } from "./level-folds";
import { SHEET_SECTIONS } from "./RecordSheet";
import { resultSummary } from "./result-words";
import { ResultEvidence } from "./ResultEvidence";
import { developerLabel } from "./review-format";
import { feedbackLevel } from "./review-levels";

const ready = (feedback: ReviewFeedbackDetail) => ({ status: "ready" as const, feedback });

/** A card shown on the developer's practice pages; its text is theirs alone. */
const practicePageCard = feedbackDetail("44444444-5555-5555-5555-555555555555");

const UNKNOWN_ON_WORK_NOW =
	"A comment was being written to the work, but the provider has not confirmed whether it appeared. It does not count as delivered until that is known. Until then, later reviews post no new feedback for this developer on this work.";

const meta = preview.meta({
	component: FeedbackLevel,
	loaders: [feedbackMarkdownLoader],
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	// A workspace page lists the hosts that model-written links may reach; here, the fixtures' hosts.
	decorators: [
		withPageBehind,
		(Story) => (
			<ModelLinkHostsContext value={["example.com", "hephaestus.example"]}>
				<Story />
			</ModelLinkHostsContext>
		),
	],
	tags: ["drawer-level"],
	args: {
		path: { behind: [{ label: "Practice reviews", depth: 0 }], onClose: fn() },
		feedback: ready(reviewFeedbackDetail),
		onRetryRemoval: fn(),
		isRetryingRemoval: false,
		onCheckDelivery: fn(),
		isCheckingDelivery: false,
	},
	argTypes: { path: { control: false } },
	render: (args) => (
		<InLevelStack entry={feedbackLevel(reviewFeedbackDetail.id)} path={args.path}>
			{(level) => <FeedbackLevel {...args} {...level} />}
		</InLevelStack>
	),
	// A fold is kept in this browser, so every story starts with all sections open.
	beforeEach: () => {
		forgetLevelFolds("feedback");
		return () => forgetLevelFolds("feedback");
	},
});

/** A chip in the header: what became of the feedback, under the title, where standing goes. */
async function expectHeaderChip(panel: HTMLElement, label: string) {
	const [chip] = within(panel).getAllByText(label);
	if (!chip) {
		throw new Error(`No "${label}" on the level`);
	}
	await expect(precedes(within(panel).getByRole("heading", { level: 2 }), chip)).toBe(true);
}

/** The sheet's title: the developer of feedback on the work and where it goes, never its text. */
function titleOf(feedback: ReviewFeedbackDetail): string {
	const where = FEEDBACK_LOCATION_DEFS[feedback.location].label;
	return feedback.person === null
		? `Feedback · ${where}`
		: `For ${developerLabel(feedback.person)} · ${where}`;
}

async function history(panel: HTMLElement) {
	const trigger = within(panel).getByRole("button", { name: SHEET_SECTIONS.state });
	if (trigger.getAttribute("aria-expanded") !== "true") {
		await interactions.click(trigger);
	}
	return within(within(panel).getByRole("list", { name: "History" }));
}

export const Withheld = meta.story({
	play: async () => {
		const panelElement = await settledDrawerPanel();
		const panel = within(panelElement);
		// Titled by who it is for and where it goes, as its row is named; its text is said once, below.
		const heading = panel.getByRole("heading", { level: 2 });
		await expect(heading).toHaveTextContent(titleOf(reviewFeedbackDetail));
		await expect(heading).not.toHaveTextContent(/public response/u);
		await expectHeaderChip(panelElement, "Withheld");
		const sections = ["Based on", "What it says"];
		await expect(panel.getByRole("button", { name: SHEET_SECTIONS.state })).toHaveAttribute(
			"aria-expanded",
			"false",
		);
		await expect(
			panel
				.getAllByRole("heading", { level: 3 })
				.map((sectionHeading) => sectionHeading.textContent)
				.filter((text) => sections.includes(text)),
		).toStrictEqual(sections);

		for (const link of panel.queryAllByRole("link")) {
			await expect(String(link.getAttribute("href"))).toMatch(
				/^(?:https:\/\/|null$)|\?detail=(?:review|practice|result|problem):[^&]+$/u,
			);
		}
		const historyList = await history(panelElement);
		historyList.getByText("Found while reviewing past work, which is measured but never sent.");
	},
});

/** Feedback on a practice page: who it is for, and its text. */
export const OnThePracticePage = meta.story({
	args: { feedback: ready(practicePageCard) },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(await panel.findByText(PRACTICE_PAGE_TEXT)).toBeVisible();
		panel.getByText("Card on their practice pages");
		await expect(panel.getByRole("heading", { level: 2 })).toHaveTextContent(
			titleOf(practicePageCard),
		);
	},
});

/** The story stays visible while delivery history opens from the keyboard. */
export const Delivered = meta.story({
	args: { feedback: ready(deliveredFeedbackDetail) },
	play: async ({ userEvent }) => {
		const panelElement = await settledDrawerPanel();
		const panel = within(panelElement);

		const trigger = panel.getByRole("button", { name: SHEET_SECTIONS.state });
		await expect(trigger).toHaveAttribute("aria-expanded", "false");
		trigger.focus();
		await userEvent.keyboard("{Enter}");
		await expect(trigger).toHaveAttribute("aria-expanded", "true");
		await expectHeaderChip(panelElement, "Delivered");
		// The section is called "Checks", so the box under it says no title of its own, and its steps
		// sit one level below the section.
		const checks = within(panel.getByRole("region", { name: "Checks" }));
		await expect(checks.queryByRole("heading", { name: "Feedback checks" })).toBeNull();
		await expect(checks.getAllByRole("heading", { level: 4 }).length).toBeGreaterThan(0);
		const events = await history(panelElement);
		events.getByText("Summary posted");
		await expect(events.getByRole("link", { name: /Open the comment/u })).toHaveAttribute(
			"href",
			expect.stringContaining("#issuecomment-"),
		);
		await expect(events.queryByText("Done")).toBeNull();
		// The answer appears separately from delivery events.
		await expect(events.queryByText("Answered")).toBeNull();
		await expect(events.queryByText("Addressed")).toBeNull();
		await expect(events.queryByText("Helpful")).toBeNull();
		// Where it went, by provider: once, among What it is.
		panel.getByText(/^Comment on GitHub pull request/u);
		await expect(panel.queryByRole("button", { name: "Reject feedback" })).not.toBeInTheDocument();
		await expect(panel.queryByRole("button", { name: /Withdraw/u })).toBeNull();
	},
});

/**
 * A summary comment on the pull request: "What it says" shows the posted text as the developer saw
 * it on GitHub, without the hidden marker and the hidden line where its footer starts, and with the
 * footer as small print.
 */
export const DeliveredSummaryCommentWithFooterMarker = meta.story({
	args: {
		feedback: ready({
			...deliveredFeedbackDetail,
			destination: "ON_WORK",
			body: POSTED_SUMMARY_COMMENT_WITH_FOOTER_MARKER,
			copies: deliveredFeedbackDetail.copies.map((copy) => ({
				...copy,
				body: POSTED_SUMMARY_COMMENT_WITH_FOOTER_MARKER,
			})),
		}),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		const rendered = panel.getByRole("tabpanel", { name: "Rendered" });
		await expect(rendered.textContent).toContain("The description needs its purpose and coverage.");
		await expect(rendered.textContent).not.toMatch(/<!--|<sub>|hephaestus-disclosure/u);
		await expect(
			within(rendered).getByRole("link", {
				name: "Why you see this and how to stop it (opens in a new tab)",
			}),
		).toBeVisible();
	},
});

/** The summary is on the work and the line notes failed: partly delivered. */
export const PartialPackage = meta.story({
	args: { feedback: ready(partialPackageFeedbackDetail) },
	play: async () => {
		const panelElement = await settledDrawerPanel();
		await expectHeaderChip(panelElement, "Partly delivered");
		within(panelElement).getByText(
			"Part of this feedback appeared on the work. Another part failed to post.",
		);
		await expect(panelElement.querySelector("[data-sheet-status]")).toHaveTextContent(
			/1 posted · 2 failed/u,
		);
		const events = await history(panelElement);
		events.getByText("Summary posted");
		await expect(events.getAllByText("Line note failed")).toHaveLength(2);
		events.getByText("ReviewQueryService.java:116–119");
		await expect(events.getAllByText(/the line is no longer part of the diff/u)).toHaveLength(2);
		events.getByText("Waiting to be sent");
		events.getByText("Post the copies · 2 attempts");
		events.getByText(/Next attempt/u);
		events.getByText(/422 for both line notes/u);
	},
});

// An uncertain provider write must be checked before another send.
export const UncertainWrite = meta.story({
	args: { feedback: ready(uncertainWriteFeedbackDetail) },
	play: async () => {
		const panelElement = await settledDrawerPanel();
		await expectHeaderChip(panelElement, "Ready to send");
		const events = await history(panelElement);
		events.getByText("Not confirmed");
		events.getByText("Read the work for the unconfirmed comment · 1 attempt");
		events.getByText("This check posts nothing.");
		events.getByText("Summary writing");
		events.getByText(/The connection closed before GitHub answered/u);
		within(panelElement).getByText(
			"A write was not confirmed. The provider is checked before anything is posted again.",
		);
	},
});

/** A complete read did not find the comment, so there is nothing to check and nothing is posted again. */
export const CommentNotFound = meta.story({
	args: { feedback: ready(notFoundOnWork()) },
	play: async () => {
		const panelElement = await settledDrawerPanel();
		await expectHeaderChip(panelElement, "Delivery unconfirmed");
		const panel = within(panelElement);
		panel.getByText(/did not find it there\. It does not count as delivered/u);
		await expect(panel.queryByRole("button", { name: "Check delivery" })).toBeNull();
		const events = await history(panelElement);
		events.getByText("Summary not found");
		events.getByText(/A person may have removed it, so Hephaestus does not post it again/u);
		await expect(events.queryByText(/failed before any text appeared/u)).toBeNull();
	},
});

export const DeliveryFailed = meta.story({
	args: { feedback: ready(failedFeedbackDetail) },
	play: async () => {
		const panelElement = await settledDrawerPanel();
		await expectHeaderChip(panelElement, "Failed to deliver");
		const events = await history(panelElement);
		events.getByText("Stopped trying");
		events.getByText("Summary failed");
		events.getByText("Post the copies · 5 attempts");
		await expect(events.getAllByText(/Resource not accessible by integration/u).length).toBe(2);
		// Each error is its own block, titled and copyable as the provider wrote it.
		await expect(events.getAllByText("Last error")).toHaveLength(2);
		await expect(events.getAllByRole("button", { name: "Copy last error" })).toHaveLength(2);
		await expect(events.queryByText(/Next attempt/u)).toBeNull();
	},
});

function withheldAfterChange(
	reason:
		| "REVIEWED_VERSION_CHANGED"
		| "PRACTICE_CHANGED"
		| "WORK_CHANGED"
		| "WORK_AND_PRACTICE_CHANGED",
) {
	return ready({
		...deliveredFeedbackDetail,
		state: "WITHHELD",
		stopReason: reason,
		deliveredAt: null,
		copies: deliveredFeedbackDetail.copies.map((copy) => ({
			...copy,
			state: "WITHHELD" as const,
			stopReason: reason,
			postedAt: null,
			externalRef: null,
			externalUrl: null,
		})),
		sends: [],
	});
}

export const WithheldAfterTheWorkChanged = meta.story({
	args: { feedback: withheldAfterChange("WORK_CHANGED") },
	play: async () => {
		const events = await history(await settledDrawerPanel());
		await expect(
			events.getAllByText("The work changed before Hephaestus could send this feedback."),
		).toHaveLength(1);
		events.getByText("Summary withheld");
	},
});

export const WithheldAfterThePracticeChanged = meta.story({
	args: { feedback: withheldAfterChange("PRACTICE_CHANGED") },
	play: async () => {
		const events = await history(await settledDrawerPanel());
		await expect(
			events.getAllByText("The practice changed before Hephaestus could send this feedback."),
		).toHaveLength(1);
		events.getByText("Summary withheld");
	},
});

export const WithheldAfterBothChanged = meta.story({
	args: { feedback: withheldAfterChange("WORK_AND_PRACTICE_CHANGED") },
	play: async () => {
		const events = await history(await settledDrawerPanel());
		await expect(
			events.getAllByText(
				"Both the work and the practice changed before Hephaestus could send this feedback.",
			),
		).toHaveLength(1);
		events.getByText("Summary withheld");
	},
});

export const WithheldWithoutASpecificChange = meta.story({
	args: { feedback: withheldAfterChange("REVIEWED_VERSION_CHANGED") },
	play: async () => {
		const events = await history(await settledDrawerPanel());
		await expect(
			events.getAllByText(
				"Hephaestus could not confirm that the result still applied, so it did not send this feedback.",
			),
		).toHaveLength(1);
		events.getByText("Summary withheld");
	},
});

export const Replaced = meta.story({
	args: { feedback: ready(replacedFeedbackDetail) },
	play: async () => {
		await expectHeaderChip(await settledDrawerPanel(), "Replaced by newer");
	},
});

export const Rejected = meta.story({
	args: { feedback: ready(rejectedFeedbackDetail) },
	play: async () => {
		const panelElement = await settledDrawerPanel();
		await expectHeaderChip(panelElement, "Rejected");
		// Approve first has ended, so nothing offers to approve it again.
		await expect(
			within(panelElement).queryByRole("button", { name: "Approve after all" }),
		).toBeNull();
	},
});

/** The developer answered: their answer, their rating and their note, in their words. */
export const Answered = meta.story({
	args: {
		feedback: ready({
			...deliveredFeedbackDetail,
			response: {
				resolution: "DISAGREE",
				usefulness: "UNHELPFUL",
				comment: "The rename was its own pull request.",
				createdAt: hoursBefore(1),
			},
		}),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		const answer = within(panel.getByRole("region", { name: "Answer" }));
		await expect(answer.getByText("Disagree")).toBeVisible();
		await expect(answer.getByText("Not helpful")).toBeVisible();
		await expect(answer.getByText("The rename was its own pull request.")).toBeVisible();
	},
});

/** Withdrawn in an earlier release: it stays withdrawn, and the sheet offers no way back. */
export const Withdrawn = meta.story({
	args: { feedback: ready(withdrawnFeedbackDetail) },
	play: async () => {
		const panelElement = await settledDrawerPanel();
		const panel = within(panelElement);
		await expectHeaderChip(panelElement, "Withdrawn");
		panel.getByText(/It is off the developer’s practice pages/u);
		await expect(panel.queryByRole("alert")).toBeNull();
		await expect(panel.queryByRole("button", { name: /Restore|withdrawal/u })).toBeNull();
		const events = await history(panelElement);
		events.getByText("Withdrawn");
		events.getByText("by Grace Hopper");
		events.getByText(/Already covered elsewhere/u);
	},
});

/** The account that withdrew it was erased since, so the history names nobody for that decision. */
export const Restored = meta.story({
	args: {
		feedback: ready({
			...restoredFeedbackDetail,
			decisions: restoredFeedbackDetail.decisions.map((decision) =>
				decision.action === "WITHDRAW" ? { ...decision, actor: null } : decision,
			),
		}),
	},
	play: async () => {
		const panelElement = await settledDrawerPanel();
		const events = await history(panelElement);
		events.getByText("Withdrawn");
		events.getByText("Restored");
		events.getByText(/The observation stands after all/u);
		await expect(events.getByText(/an account that no longer exists/u)).toBeVisible();
	},
});

/**
 * The removal stopped trying while the provider had not acknowledged removing the line notes. The
 * withdrawal stands, the receipts stay posted, and the admin can try the removal again.
 */
export const WithdrawalNotConfirmed = meta.story({
	args: {
		feedback: ready(
			withdrawnFromWork(UNACKNOWLEDGED_REMOVAL, {
				state: "DONE",
				attemptCount: 8,
				lastError: "Provider visibility is unknown.",
			}),
		),
	},
	play: async () => {
		const panelElement = await settledDrawerPanel();
		const panel = within(panelElement);
		await expectHeaderChip(panelElement, "Delivered");
		await expectHeaderChip(panelElement, "Withdrawn");
		panel.getByText(
			/2 copies may still be on the work\. At least one removal is unconfirmed\. Check each copy above for details\./u,
		);
		const events = await history(panelElement);
		events.getByText("Retraction incomplete");
		await expect(events.queryByText("Retracted")).toBeNull();
		await expect(events.getAllByText("Provider correction is not confirmed.")).toHaveLength(2);
		events.getByText("Provider visibility is unknown.");
		await expect(panel.getByRole("button", { name: "Retry removal" })).toBeEnabled();
	},
});

/**
 * The workspace changed its token to another account, which may not change the line notes. The page
 * names no account, and it says how a person can remove the notes.
 */
export const WithdrawalStoppedByAnotherAccount = meta.story({
	args: {
		feedback: ready(
			withdrawnFromWork(
				{
					state: "POSTED",
					readback: null,
					stopReason: "WRITTEN_BY_ANOTHER_ACCOUNT",
					lastError: "Another account than the current one wrote the posted copy.",
				},
				{ state: "DONE", attemptCount: 1, lastError: null },
			),
		),
	},
	play: async ({ args, userEvent }) => {
		const panelElement = await settledDrawerPanel();
		const panel = within(panelElement);
		panel.getByText(
			"It is withdrawn, but 2 copies may still be on the work. Another account than the one Hephaestus uses now wrote them, so Hephaestus could not remove them. Someone who can delete other people’s comments there can remove them. Or connect the earlier account again and select Retry removal. The observations behind it are unchanged.",
		);
		const events = await history(panelElement);
		events.getByText("Retraction incomplete");
		await expect(
			events.getAllByText(
				"Another account than the one Hephaestus uses now wrote it, so Hephaestus could not remove it.",
			),
		).toHaveLength(2);
		await expect(events.queryByText("Last error")).toBeNull();
		await userEvent.click(panel.getByRole("button", { name: "Retry removal" }));
		await expect(args.onRetryRemoval).toHaveBeenCalledOnce();
	},
});

/**
 * An observation behind the feedback is marked as incorrect, and its comment can still be on the work.
 * The page says no more, also while a try runs.
 */
export const MarkedCommentOnWork = meta.story({
	args: { feedback: ready({ ...deliveredFeedbackDetail, markedComment: "ON_WORK" }) },
	play: async ({ args, userEvent }) => {
		const panelElement = await settledDrawerPanel();
		const panel = within(panelElement);
		panel.getByText(/can still be on the work\./u);
		await expect(panel.queryByText(/retract/iu)).toBeNull();
		await userEvent.click(panel.getByRole("button", { name: "Retry removal" }));
		await expect(args.onRetryRemoval).toHaveBeenCalledOnce();
	},
});

/** Hephaestus took the comment back, so nothing is left to try. */
export const MarkedCommentTakenBack = meta.story({
	args: {
		feedback: ready({
			...deliveredFeedbackDetail,
			markedComment: "TAKEN_BACK",
			copies: deliveredFeedbackDetail.copies.map((copy) => ({ ...copy, state: "RETRACTED" })),
		}),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		panel.getByText(
			"Hephaestus took back each comment that rests on an observation marked as incorrect.",
		);
		await expect(panel.queryByRole("button", { name: "Retry removal" })).toBeNull();
	},
});

/**
 * Both recoveries apply when one removal is unacknowledged and another write is unknown. A check in
 * flight holds the retry too: both queue the feedback's one send.
 */
export const CheckingWhileRetractable = meta.story({
	args: { feedback: ready(RETRACTABLE_AND_UNKNOWN), isCheckingDelivery: true },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expectGenuinelyDisabled(panel.getByRole("button", { name: "Check delivery" }));
		await expectGenuinelyDisabled(panel.getByRole("button", { name: "Retry removal" }));
	},
});

/** A retry in flight holds the check the same way. */
export const RetryingRemovalWhileUnknown = meta.story({
	args: { feedback: ready(RETRACTABLE_AND_UNKNOWN), isRetryingRemoval: true },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expectGenuinelyDisabled(panel.getByRole("button", { name: "Retry removal" }));
		await expectGenuinelyDisabled(panel.getByRole("button", { name: "Check delivery" }));
	},
});

/**
 * The post stopped trying while the provider never confirmed whether the summary appeared. Reading
 * the work again is offered, not another write.
 */
export const DeliveryUnknownOnWork = meta.story({
	args: { feedback: ready(unknownWriteOnWork("DONE")) },
	play: async ({ args, userEvent }) => {
		const panelElement = await settledDrawerPanel();
		const panel = within(panelElement);
		await expectHeaderChip(panelElement, "Delivery unconfirmed");
		panel.getByText(UNKNOWN_ON_WORK_NOW);
		await expect(panel.queryByText(/conversation linked/iu)).toBeNull();
		const historyList = await history(panelElement);
		historyList.getByText("Summary writing");
		await expect(panel.queryByRole("button", { name: "Retry removal" })).toBeNull();
		await userEvent.click(panel.getByRole("button", { name: "Check delivery" }));
		await expect(args.onCheckDelivery).toHaveBeenCalledOnce();
	},
});

export const ReadyForPracticePages = meta.story({
	args: {
		feedback: ready({ ...practicePageCard, state: "READY", deliveredAt: null }),
	},
	play: async () => {
		const panelElement = await settledDrawerPanel();
		await expectHeaderChip(panelElement, "Ready for their practice pages");
		await expect(
			within(panelElement).getByText(/counts as delivered when they open it/u),
		).toBeVisible();
		await expect(within(panelElement).queryByText(/tried again/u)).toBeNull();
	},
});

/** Long feedback reads whole at 320 px, Rendered or as its Source. */
export const Reflow = meta.story({
	args: { feedback: ready({ ...longFeedbackDetail, destination: "ON_WORK" }) },
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ userEvent }) => {
		const panelElement = await settledDrawerPanel();
		await expectNoPanelOverflow(panelElement);
		const panel = within(panelElement);
		const rendered = panel.getByRole("tabpanel", { name: "Rendered" });
		await expect(within(rendered).getByText(/2 issues to tighten in this change/u)).toBeVisible();
		await userEvent.click(panel.getByRole("tab", { name: "Source" }));
		await expect(panel.getByRole("tabpanel", { name: "Source" }).textContent).toContain("```java");
		// Back to where the reader starts, which the accessibility check then reads at this width.
		await userEvent.click(panel.getByRole("tab", { name: "Rendered" }));
		await expect(panel.getByRole("tabpanel", { name: "Rendered" })).toBeVisible();
	},
});

/**
 * A row stored while Approve first still ran. Nothing can approve it now, so the sheet shows what
 * it holds and offers no decision.
 */
export const StoredAwaitingApproval = meta.story({
	args: { feedback: ready(awaitingApprovalFeedbackDetail) },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.queryByRole("button", { name: "Approve for delivery" })).toBeNull();
		await expect(panel.queryByRole("button", { name: "Reject feedback" })).toBeNull();
		await expect(panel.queryByText(/Approval authorizes every copy above/u)).toBeNull();
	},
});

/**
 * The drawer is named by its title, so the heading stands while the record loads; the path stays
 * usable, and no decision is offered about feedback not yet read.
 */
export const Loading = meta.story({
	args: { feedback: { status: "loading" } },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("heading", { level: 2 })).toHaveAccessibleName("Loading feedback");
		panel.getByRole("button", { name: "Practice reviews" });
		await expect(panel.queryByText("Couldn’t load this feedback")).not.toBeInTheDocument();
	},
});

export const LoadFailed = meta.story({
	args: {
		feedback: {
			status: "error",
			pending: false,
			error: { status: 500 },
			onRetry: fn(),
		},
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("Couldn’t load this feedback")).toBeVisible();
		// With no record to name it, the level is named for what it is.
		await expect(screen.getByRole("dialog")).toHaveAccessibleName("Feedback");
		await expect(panel.getByRole("button", { name: "Retry" })).toBeEnabled();
	},
});

export const HiddenSource = meta.story({
	args: {
		feedback: ready({
			...partialPackageFeedbackDetail,
			textHidden: true,
			body: null,
			bodyPreview: null,
		}),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		panel.getByRole("heading", { level: 2, name: titleOf(partialPackageFeedbackDetail) });
		panel.getByText("Feedback text is hidden because access to its sources couldn’t be verified.");
		await expect(panel.queryByText(/No feedback text is recorded/u)).toBeNull();
	},
});

const [basisSource] = reviewFeedbackDetail.basis;
if (basisSource === undefined) {
	throw new Error("The feedback fixtures must rest on a result");
}
const RESULT_ID = basisSource.resultId;
const SUMMARY = resultSummary(basisSource.result);
const PRACTICE = basisSource.result.practiceName;
const OTHER_RESULT_ID = "cccccccc-0000-4000-8000-000000000001";
const UNAVAILABLE_RESULT_ID = "cccccccc-0000-4000-8000-000000000002";
const PROBLEM_ID = "dddddddd-0000-4000-8000-000000000001";
const SECOND_PROBLEM_ID = "dddddddd-0000-4000-8000-000000000002";
const OTHER_PROBLEM_ID = "dddddddd-0000-4000-8000-000000000003";

/** The feedback, resting on each basis in the order given. */
function restingOn(basis: Omit<FeedbackBasis, "ordinal" | "later">[]): ReviewFeedbackDetail {
	return {
		...reviewFeedbackDetail,
		basis: basis.map((entry, ordinal) => ({ ...entry, ordinal, later: null })),
	};
}

function basisEntries(panel: HTMLElement): HTMLElement[] {
	return within(within(panel).getByRole("list", { name: "Based on" })).getAllByRole("listitem");
}

/**
 * Feedback that rests on a whole result and on one problem of the same result names that result
 * once, with both bases under it. The technical facts still list each basis.
 */
export const BasedOnAResultAndOneOfItsProblems = meta.story({
	args: {
		feedback: ready(
			restingOn([
				{ resultId: RESULT_ID, problemId: null, result: basisSource.result },
				{ resultId: RESULT_ID, problemId: PROBLEM_ID, result: basisSource.result },
			]),
		),
	},
	play: async () => {
		const panelElement = await settledDrawerPanel();
		const [entry, ...others] = basisEntries(panelElement);
		if (entry === undefined) {
			throw new Error("The feedback names no result it rests on");
		}
		await expect(others).toHaveLength(0);
		const result = within(entry);
		await expect(result.getAllByRole("link", { name: SUMMARY })).toHaveLength(1);
		await expect(entry).toHaveTextContent(
			`${PRACTICE} · The whole observation · One problem of this observation`,
		);
		await expect(levelsOpenedBy(result.getByRole("link", { name: SUMMARY }))).toEqual([
			`result:${RESULT_ID}`,
		]);
		await expect(
			levelsOpenedBy(
				result.getByRole("link", { name: `One problem of this observation: ${SUMMARY}` }),
			),
		).toEqual([`problem:${PROBLEM_ID}`]);
		const panel = within(panelElement);
		await history(panelElement);
		await expect(panel.getByRole("button", { name: "Copy basis observation 1" })).toBeVisible();
		await expect(panel.getByRole("button", { name: "Copy basis observation 2" })).toBeVisible();
		await expect(panel.getByRole("button", { name: "Copy basis problem 2" })).toBeVisible();
		await expect(panel.getByText(PROBLEM_ID)).toBeVisible();
	},
});

/** The server lists no observation of a personal review, so the section says what stays off it. */
export const BasedOnPersonalObservations = meta.story({
	args: { feedback: ready(restingOn([])) },
	play: async () => {
		const panelElement = await settledDrawerPanel();
		const panel = within(panelElement);
		await history(panelElement);
		const section = within(panel.getByRole("region", { name: "Based on" }));
		await expect(section.getByText("No observations listed.")).toBeVisible();
		await expect(section.queryByRole("list")).toBeNull();
		await expect(panel.queryByRole("button", { name: /^Copy basis/u })).toBeNull();
	},
});

/**
 * Each result once, in the order the feedback first names it: several problems of one result each
 * open their own, another result with the same summary keeps its own entry, and a result whose text
 * is unavailable still opens.
 */
export const BasedOnSeveralResults = meta.story({
	args: {
		feedback: ready(
			restingOn([
				{ resultId: RESULT_ID, problemId: PROBLEM_ID, result: basisSource.result },
				{
					resultId: OTHER_RESULT_ID,
					problemId: OTHER_PROBLEM_ID,
					result: { ...basisSource.result, id: OTHER_RESULT_ID },
				},
				{ resultId: RESULT_ID, problemId: null, result: basisSource.result },
				{ resultId: RESULT_ID, problemId: SECOND_PROBLEM_ID, result: basisSource.result },
				{
					resultId: UNAVAILABLE_RESULT_ID,
					problemId: null,
					result: { ...basisSource.result, id: UNAVAILABLE_RESULT_ID, summary: null },
				},
			]),
		),
	},
	play: async () => {
		const panelElement = await settledDrawerPanel();
		const [first, second, third, ...others] = basisEntries(panelElement);
		if (first === undefined || second === undefined || third === undefined) {
			throw new Error("The feedback names fewer than three results");
		}
		await expect(others).toHaveLength(0);

		// Two results with the same summary are still two entries, each opening its own result.
		await expect(
			within(panelElement)
				.getAllByRole("link", { name: SUMMARY })
				.map((link) => levelsOpenedBy(link)),
		).toEqual([[`result:${RESULT_ID}`], [`result:${OTHER_RESULT_ID}`]]);

		const result = within(first);
		await expect(result.getAllByRole("link", { name: SUMMARY })).toHaveLength(1);
		await expect(first).toHaveTextContent(
			`${PRACTICE} · The whole observation · One problem of this observation · Another problem of this observation`,
		);
		for (const [name, problemId] of [
			[`One problem of this observation: ${SUMMARY} (reference 1 of 2)`, PROBLEM_ID],
			[`Another problem of this observation: ${SUMMARY} (reference 2 of 2)`, SECOND_PROBLEM_ID],
		] as const) {
			await expect(levelsOpenedBy(result.getByRole("link", { name }))).toEqual([
				`problem:${problemId}`,
			]);
		}

		const other = within(second);
		await expect(other.getAllByRole("link", { name: SUMMARY })).toHaveLength(1);
		await expect(second).toHaveTextContent(`${PRACTICE} · One problem of this observation`);
		await expect(second).not.toHaveTextContent("The whole observation");
		await expect(second).not.toHaveTextContent("Another problem of this observation");
		await expect(
			levelsOpenedBy(
				other.getByRole("link", { name: `One problem of this observation: ${SUMMARY}` }),
			),
		).toEqual([`problem:${OTHER_PROBLEM_ID}`]);

		const unavailable = within(third);
		await expect(third).toHaveTextContent(`${PRACTICE} · The whole observation`);
		await expect(levelsOpenedBy(unavailable.getByRole("link", { name: PRACTICE }))).toEqual([
			`practice:${basisSource.result.practiceSlug}`,
		]);
		await expect(
			levelsOpenedBy(unavailable.getByRole("link", { name: "Observation text unavailable" })),
		).toEqual([`result:${UNAVAILABLE_RESULT_ID}`]);
		await expectNoPanelOverflow(panelElement);
	},
});

const testFeedback =
	"The new token check has no test for an empty token. Add a test that submits the form without a token and checks for the error message.";
const firstAssessment = {
	...basisSource.result,
	item: {
		...basisSource.result.item,
		container: "orbit-labs/dashboard",
		label: "#219",
		title: "Page the dashboard query",
		provider: "GITHUB",
		url: "https://github.com/orbit-labs/dashboard/pull/219",
	},
	practiceSlug: "ships-tests-with-the-change",
	practiceName: "Include tests with the change",
	recordedAt: new Date("2026-10-15T10:00:00Z"),
	reviewId: deliveredFeedbackDetail.reviewId,
	summary: "The new token check has no test for an empty token.",
};
export const ClearedAnswer = meta.story({
	args: {
		feedback: {
			status: "ready",
			feedback: {
				...deliveredFeedbackDetail,
				response: { createdAt: new Date("2026-10-19T10:00:00Z") },
			},
		},
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("heading", { name: "What it says" })).toBeVisible();
		await expect(panel.queryByRole("heading", { name: "Answer" })).toBeNull();
	},
});

export const AnswerAndLaterReview = meta.story({
	args: {
		renderEvidence: (resultId: string) => (
			<ResultEvidence
				citations={[
					{
						commit: null,
						startLine: 24,
						endLine: 24,
						side: null,
						sourceKind: "scm.pull-request.diff",
						sourcePath: null,
						verification: null,
						path: resultId === OTHER_RESULT_ID ? "src/token.test.ts" : "src/token.ts",
						quote:
							resultId === OTHER_RESULT_ID
								? 'expect(validate("")).toBe("Missing token");'
								: 'if (!token) return "Missing token";',
					},
				]}
			/>
		),
		feedback: {
			status: "ready",
			feedback: {
				...deliveredFeedbackDetail,
				person: {
					accountId: "7",
					displayName: "Alex Rivera",
					avatarUrl: null,
					providerLogin: "alex-rivera",
				},
				item: firstAssessment.item,
				body: testFeedback,
				bodyPreview: testFeedback,
				checks: [],
				sends: [],
				decisions: [],
				createdAt: new Date("2026-10-15T10:01:00Z"),
				deliveredAt: new Date("2026-10-15T10:02:00Z"),
				copies: deliveredFeedbackDetail.copies.map((copy) => ({
					...copy,
					body: testFeedback,
					postedAt: new Date("2026-10-15T10:02:00Z"),
					writeStartedAt: new Date("2026-10-15T10:01:00Z"),
					externalUrl: "https://github.com/orbit-labs/dashboard/pull/219#issuecomment-2481933",
				})),
				response: {
					resolution: "ADDRESSED",
					comment: "I added a test for a missing token.",
					createdAt: new Date("2026-10-19T10:00:00Z"),
				},
				basis: [
					{
						...basisSource,
						result: firstAssessment,
						later: {
							...firstAssessment,
							severity: null,
							id: OTHER_RESULT_ID,
							reviewId: "c341862b-b5a3-4f09-9da2-d256b776b076",
							outcome: "MET",
							recordedAt: new Date("2026-10-20T14:00:00Z"),
							summary: "The test now covers the missing token.",
						},
					},
				],
			},
		},
	},
	play: async ({ userEvent }) => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("I added a test for a missing token.")).toBeVisible();
		await expect(
			levelsOpenedBy(panel.getByRole("link", { name: "The test now covers the missing token." })),
		).toEqual([`result:${OTHER_RESULT_ID}`]);
		const evidence = panel.getByRole("button", {
			name: "Evidence for The test now covers the missing token.",
		});
		await userEvent.click(evidence);
		await expect(await panel.findByText(/src\/token.test.ts/u)).toBeVisible();
		await userEvent.click(evidence);
	},
});
