import { expect, fn, screen, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";

import type { ReviewFeedbackDetail } from "@/api/types.gen";
import { ModelLinkHostsContext } from "@/components/patterns/content/model-links";
import { feedbackDestinationDef } from "@/modules/mentoring/conversations/feedback-destination";
import { withPageBehind } from "@/stories/decorators";
import { InLevelStack } from "@/stories/level-stack";
import { settledDrawerPanel } from "@/stories/overlay";
import { expectNoPanelOverflow } from "@/stories/reflow";
import {
	expectSectionHeadings,
	expectSectionLines,
	expectSectionsFold,
} from "@/stories/section-lines";
import { hoursBefore } from "@/stories/story-clock";
import { levelsOpenedBy } from "@/test/detail-stack";
import { precedes } from "@/test/dom";

import { feedbackMarkdownLoader } from "@/app/feedback-markdown-example";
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
} from "@/mocks/fixtures/review-records";
import { feedbackLevel } from "@/modules/reviews/history/shared/record-levels";
import { developerLabel } from "@/modules/reviews/history/shared/ReviewPerson";
import { forgetFolds } from "@/stories/section-folds";
import { notFoundOnWork } from "./feedback-delivery-fixtures";
import { FeedbackLevel } from "./FeedbackLevel";

const ready = (feedback: ReviewFeedbackDetail) => ({ status: "ready" as const, feedback });

/** A card shown on the developer's practice pages; its text is theirs alone. */
const practicePageCard = feedbackDetail("44444444-5555-5555-5555-555555555555");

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
		path: { behind: [{ label: "Reviews", depth: 0 }], onClose: fn() },
		feedback: ready(reviewFeedbackDetail),
	},
	argTypes: { path: { control: false } },
	render: (args) => (
		<InLevelStack entry={feedbackLevel(reviewFeedbackDetail.id)} path={args.path}>
			{(level) => <FeedbackLevel {...args} {...level} />}
		</InLevelStack>
	),
	// A fold is kept in this browser, so every story starts with all sections open.
	beforeEach: () => {
		forgetFolds("feedback-level:");
		return () => forgetFolds("feedback-level:");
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
	const where = feedbackDestinationDef(feedback).label;
	return feedback.person === null
		? `Feedback · ${where}`
		: `For ${developerLabel(feedback.person)} · ${where}`;
}

function history(panel: HTMLElement) {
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
		const sections = ["What it is", "State and history", "What it says", "Based on", "Technical"];
		await expect(
			panel
				.getAllByRole("heading", { level: 3 })
				.map((sectionHeading) => sectionHeading.textContent)
				.filter((text) => sections.includes(text)),
		).toStrictEqual(sections);
		// A sheet links its own relatives only: the review that the feedback is from. A reference with
		// nowhere to go has no address.
		for (const link of panel.queryAllByRole("link")) {
			await expect(String(link.getAttribute("href"))).toMatch(
				/^(?:https:\/\/|null$)|\?detail=review:[^&]+$/u,
			);
		}
		history(panelElement).getByText(
			"Found while reviewing past work, which is measured but never sent.",
		);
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

/** The level's default: delivered feedback, with its sections parted, at one size, and foldable. */
export const Delivered = meta.story({
	args: { feedback: ready(deliveredFeedbackDetail) },
	play: async ({ userEvent }) => {
		const panelElement = await settledDrawerPanel();
		const panel = within(panelElement);
		// What it is, State and history, What it says, Based on, Technical.
		await expectSectionLines(panelElement, 4);
		await expectSectionHeadings(panelElement);
		await expectSectionsFold(panelElement, userEvent);
		await expectHeaderChip(panelElement, "Delivered");
		const events = history(panelElement);
		events.getByText("Summary posted");
		await expect(events.getByRole("link", { name: /^Comment/u })).toHaveAttribute(
			"href",
			expect.stringContaining("#issuecomment-"),
		);
		await expect(events.queryByText("Done")).toBeNull();
		// The developer's answer and rating stay theirs.
		await expect(events.queryByText("Answered")).toBeNull();
		await expect(events.queryByText("Addressed")).toBeNull();
		await expect(events.queryByText("Helpful")).toBeNull();
		// Where it went, by provider: once, among What it is.
		await expect(panel.getByText(/^Comment on/u)).toHaveTextContent(/GitHub/u);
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

/** The summary is on the work and the comments at specific places failed: partly delivered. */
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
		const events = history(panelElement);
		events.getByText("Summary posted");
		await expect(events.getAllByText("Comment at a place failed")).toHaveLength(2);
		events.getByText("ReviewQueryService.java:116–119");
		await expect(events.getAllByText(/the line is no longer part of the diff/u)).toHaveLength(2);
		events.getByText("Waiting to be sent");
		events.getByText("Post the copies · 2 attempts");
		events.getByText(/Next attempt/u);
		events.getByText(/422 for both comments at specific places/u);
	},
});

// An uncertain provider write must be checked before another send.
export const UncertainWrite = meta.story({
	args: { feedback: ready(uncertainWriteFeedbackDetail) },
	play: async () => {
		const panelElement = await settledDrawerPanel();
		await expectHeaderChip(panelElement, "Ready to send");
		const events = history(panelElement);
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
		const events = history(panelElement);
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
		const events = history(panelElement);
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
		| "UNCORROBORATED"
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
		const events = history(await settledDrawerPanel());
		await expect(
			events.getAllByText("The work changed before Hephaestus could send this feedback."),
		).toHaveLength(1);
		events.getByText("Summary withheld");
	},
});

export const WithheldAfterThePracticeChanged = meta.story({
	args: { feedback: withheldAfterChange("PRACTICE_CHANGED") },
	play: async () => {
		const events = history(await settledDrawerPanel());
		await expect(
			events.getAllByText("The practice changed before Hephaestus could send this feedback."),
		).toHaveLength(1);
		events.getByText("Summary withheld");
	},
});

export const WithheldAfterBothChanged = meta.story({
	args: { feedback: withheldAfterChange("WORK_AND_PRACTICE_CHANGED") },
	play: async () => {
		const events = history(await settledDrawerPanel());
		await expect(
			events.getAllByText(
				"Both the work and the practice changed before Hephaestus could send this feedback.",
			),
		).toHaveLength(1);
		events.getByText("Summary withheld");
	},
});

export const VersionUnavailable = meta.story({
	args: { feedback: withheldAfterChange("UNCORROBORATED") },
	play: async () => {
		const events = history(await settledDrawerPanel());
		await expect(
			events.getByText("Hephaestus could not check whether this version is still current."),
		).toBeVisible();
	},
});

export const WithheldWithoutASpecificChange = meta.story({
	args: { feedback: withheldAfterChange("REVIEWED_VERSION_CHANGED") },
	play: async () => {
		const events = history(await settledDrawerPanel());
		await expect(
			events.getAllByText(
				"Hephaestus could not confirm that the check still applied, so it did not send this feedback.",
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
		const events = history(panelElement);
		events.getByText("Withdrawn");
		await expect(events.getByText(/^by Grace Hopper/u)).toHaveTextContent(/Grace Hopper.*grace/u);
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
		const events = history(panelElement);
		events.getByText("Withdrawn");
		events.getByText("Restored");
		events.getByText(/The check stands after all/u);
		await expect(events.getByText(/an account that no longer exists/u)).toBeVisible();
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
		panel.getByText("Hephaestus took back each comment that rests on a check marked as incorrect.");
		await expect(panel.queryByRole("button", { name: "Retry removal" })).toBeNull();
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
		await expect(panel.getByRole("heading", { level: 2 })).toHaveAccessibleName(
			"Loading Feedback…",
		);
		panel.getByRole("button", { name: "Reviews" });
		await expect(panel.queryByText("We could not load this feedback")).not.toBeInTheDocument();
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
		await expect(panel.getByText("We could not load this feedback")).toBeVisible();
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
		panel.getByText("Feedback text is hidden because access to its sources could not be verified.");
		await expect(panel.queryByText(/No feedback text is recorded/u)).toBeNull();
	},
});

/** The question did not apply or stayed open, and nobody can read the work now. */
export const BasedOnHiddenWork = meta.story({
	args: {
		feedback: ready({
			...reviewFeedbackDetail,
			finding: {
				...reviewFeedbackDetail.finding,
				statement: null,
				checks: reviewFeedbackDetail.finding.checks.map((check) => ({ ...check, answer: null })),
			},
		}),
	},
	play: async () => {
		const basis = within(
			within(await settledDrawerPanel()).getByRole("region", { name: "Based on" }),
		);
		await expect(
			basis.getByText("What the review found is hidden because you can’t open this work now."),
		).toBeVisible();
		await expect(basis.getAllByText("No answer")).toHaveLength(
			reviewFeedbackDetail.finding.checks.length,
		);
	},
});

/** Two practices and two questions, each with its answer. The review opens in this sheet's place. */
export const BasedOnSeveralAnswers = meta.story({
	args: {
		feedback: ready({
			...reviewFeedbackDetail,
			finding: {
				id: "cccccccc-0000-4000-8000-000000000001",
				statement: "The error message names no failed operation.",
				practices: [
					{ slug: "error-state-visible", name: "Show the error state" },
					{ slug: "the-change-explains-itself", name: "The change explains itself" },
				],
				checks: [
					{
						id: "cccccccc-0000-4000-8000-000000000002",
						question: "Does each error message name the operation that failed?",
						answer: "No",
					},
					{
						id: "cccccccc-0000-4000-8000-000000000003",
						question: "Does the description say why the change is needed?",
						answer: "In part",
					},
				],
			},
		}),
	},
	play: async () => {
		const panelElement = await settledDrawerPanel();
		const basis = within(within(panelElement).getByRole("region", { name: "Based on" }));
		await expect(basis.getByText("The error message names no failed operation.")).toBeVisible();
		await expect(basis.getByText("Show the error state, The change explains itself")).toBeVisible();
		await expect(basis.getAllByRole("definition").map((answer) => answer.textContent)).toEqual([
			"No",
			"In part",
		]);
		await expect(levelsOpenedBy(basis.getByRole("link", { name: "Open the review" }))).toEqual([
			`review:${reviewFeedbackDetail.reviewId}`,
		]);
		await expectNoPanelOverflow(panelElement);
	},
});
