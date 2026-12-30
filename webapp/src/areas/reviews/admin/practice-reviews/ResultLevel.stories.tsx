import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview, { isolatedDocs } from "#.storybook/preview";
import { gitlabMergeRequest } from "@/areas/reviews/practice-trace/fixtures";
import { RESULT_WORDS_UNAVAILABLE } from "./result-words";

import type { AccountRef, ResultMark, ReviewResultDetail } from "@/api/types.gen";
import {
	DELIVERY_STATE_DEFS,
	deliveryOutcome,
} from "@/areas/reviews/vocabulary/delivery-state-defs";
import { FEEDBACK_DECISION_DEFS } from "@/areas/reviews/vocabulary/feedback-decision-defs";
import { FEEDBACK_DESTINATION_DEFS } from "@/components/practice-vocabulary/feedback-destination-defs";
import { WRITTEN_BY_HEPHAESTUS } from "@/components/practice-vocabulary/WrittenByHephaestusNote";
import { first as recordedDiff } from "@/integrations/citations/reviewed-examples";
import { formatDate, formatTime } from "@/lib/dates";
import { withPageBehind } from "@/stories/decorators";
import { InLevelStack } from "@/stories/level-stack";
import { expectSettledVisible, settledDrawerPanel } from "@/stories/overlay";
import { expectNoPanelOverflow } from "@/stories/reflow";
import {
	expectSectionHeadings,
	expectSectionLines,
	expectSectionsFold,
} from "@/stories/section-lines";
import { Stateful } from "@/stories/stateful";
import { daysBefore, hoursBefore } from "@/stories/story-clock";
import { expectGenuinelyDisabled } from "@/test/controls";
import { levelsOpenedBy } from "@/test/detail-stack";
import { precedes } from "@/test/dom";

import { resultDetail, reviewResultDetail } from "./fixtures";
import { forgetLevelFolds } from "./level-folds";
import { SHEET_SECTIONS } from "./RecordSheet";
import { ResultLevel, type ResultLevelProps } from "./ResultLevel";
import { resultLevel } from "./review-levels";

const ready = (result: ReviewResultDetail) => ({ status: "ready" as const, result });

const ADA_ADMIN: AccountRef = {
	id: "3",
	displayName: "Ada Admin",
	status: "ACTIVE",
	identities: [],
};

function mark(
	overrides: Partial<ResultMark> & Pick<ResultMark, "id" | "kind" | "reason">,
): ResultMark {
	return {
		resultId: reviewResultDetail.id,
		createdAt: hoursBefore(2),
		createdBy: ADA_ADMIN,
		removedAt: null,
		removedBy: null,
		removalReason: null,
		...overrides,
	};
}

const markedIncorrect: ReviewResultDetail = {
	...reviewResultDetail,
	markedIncorrectAt: hoursBefore(2),
	marks: [
		mark({
			id: "mark-2",
			kind: "INCORRECT",
			reason: "The 404 comes from the router, not the cache.",
		}),
		mark({
			id: "mark-1",
			kind: "INCORRECT",
			reason: "Looked like a false positive at first.",
			createdAt: daysBefore(3),
			removedAt: daysBefore(2),
			removalReason: "The diff does conflate the two after all.",
		}),
	],
};

const markedAccepted: ReviewResultDetail = {
	...reviewResultDetail,
	acceptedAt: daysBefore(1),
	marks: [
		mark({
			id: "mark-3",
			kind: "ACCEPTED",
			reason: "The two cases do need different answers.",
			createdAt: daysBefore(1),
		}),
	],
};

const markActions = {
	pending: false,
	onMark: fn(async () => undefined),
	onRemoveMark: fn(async () => undefined),
};

const meta = preview.meta({
	component: ResultLevel,
	parameters: { docs: isolatedDocs, layout: "fullscreen" },
	decorators: [withPageBehind],
	tags: ["drawer-level"],
	args: {
		workspaceSlug: "demo",
		path: { behind: [{ label: "Practice reviews", depth: 0 }], onClose: fn() },
		result: ready(reviewResultDetail),
		marks: markActions,
	},
	argTypes: { path: { control: false } },
	render: (args) => (
		<InLevelStack entry={resultLevel(reviewResultDetail.id)} path={args.path}>
			{(level) => <ResultLevel {...args} {...level} />}
		</InLevelStack>
	),
	// A fold is kept in this browser, so every story starts with the default folds.
	beforeEach: () => {
		forgetLevelFolds("result");
		return () => forgetLevelFolds("result");
	},
});

export const Default = meta.story({
	play: async ({ userEvent }) => {
		const panelElement = await settledDrawerPanel();
		const panel = within(panelElement);
		await expect(
			panel.getByRole("heading", {
				name: "A cache miss and a permission failure come back as the same 404",
				level: 2,
			}),
		).toBeVisible();
		await expect(
			panel.queryByRole("group", { name: "How this came about" }),
		).not.toBeInTheDocument();
		await expect(
			levelsOpenedBy(panel.getByRole("link", { name: reviewResultDetail.practiceName })),
		).toEqual([`practice:${reviewResultDetail.practiceSlug}`]);
		await expect(
			panel.getByRole("group", { name: /Observation from .*All 3 problems/u }),
		).toBeVisible();
		const reviewLink = panel.getByRole("link", { name: "Open the review that recorded it" });
		await expect(reviewLink).toHaveAttribute(
			"href",
			`/w/demo/reviews/${reviewResultDetail.reviewId}?view=workspace`,
		);
		const links = panel.queryAllByRole("link").filter((link) => link !== reviewLink);
		// A sheet links its own relatives: its practice, its review, its problems and its feedback. A reference with nowhere
		// to go has no address.
		for (const link of links) {
			await expect(String(link.getAttribute("href"))).toMatch(
				/^(?:https:\/\/|null$)|\?detail=(?:practice|problem|feedback):[^&]+$/u,
			);
		}
		await expect(
			panel.getAllByRole("heading", { level: 3 }).map((heading) => heading.textContent),
		).toStrictEqual([
			SHEET_SECTIONS.details,
			SHEET_SECTIONS.what,
			SHEET_SECTIONS.state,
			SHEET_SECTIONS.technical,
		]);
		panel.getByRole("heading", { name: "Why this observation", level: 4 });
		// The admin reads the same words the developer does, with the same AI label.
		await expect(panel.getByText(WRITTEN_BY_HEPHAESTUS)).toBeVisible();
		const rows = [...panel.getByRole("list", { name: "Problems" }).children].filter(
			(row): row is HTMLElement => row instanceof HTMLElement,
		);
		await expect(rows.map((row) => row.querySelector("p")?.textContent)).toEqual([
			"A missing row and a missing grant both become a 404",
			"The guard’s 403 never reaches this endpoint",
			"The NotFoundException carries no message",
		]);
		const [first, second, third] = rows.map((row) => within(row));
		if (first === undefined || second === undefined || third === undefined) {
			throw new Error("The sheet does not list three problems");
		}
		await expect(first.getByText("Major")).toBeVisible();
		await expect(second.getByText("Minor")).toBeVisible();
		await expect(third.getByText("Trivial")).toBeVisible();
		await expect(first.getByText("findVisible", { selector: "code" })).toBeVisible();
		first.getByText(/ReviewQueryService\.java:116–119$/u);
		await expect(
			first.getByText(
				"Fetch the row first, then check the grant, and answer 403 when the caller may not read it.",
			),
		).toBeVisible();
		await expect(second.queryByText("Next step")).not.toBeInTheDocument();
		const evidence = within(panel.getByRole("region", { name: "Evidence" }));
		await expect(evidence.getByRole("blockquote")).toHaveTextContent(
			"Do we lose the difference between 'gone' and 'not yours' here?",
		);
		await expect(panel.queryByText("Example from this work")).not.toBeInTheDocument();
		await expect(panel.queryByText(/maps every error in one handler/u)).not.toBeInTheDocument();
		await expect(panel.queryByRole("region", { name: "Open questions" })).not.toBeInTheDocument();
		// A developer's answer never shows here (ADR 0164).
		await expect(panel.queryByText(/disagree/iu)).toBeNull();
		await expect(panel.queryByRole("alert")).toBeNull();
		// One line between each two sections, one section size, and every section folds.
		await expectSectionLines(panelElement, 3);
		await expectSectionHeadings(panelElement);
		const technical = panel.getByRole("button", { name: "Technical" });
		await expect(technical).toHaveAttribute("aria-expanded", "false");
		await userEvent.click(technical);
		await expect(panel.getByRole("button", { name: "Copy observation id" })).toBeVisible();
		await expectSectionsFold(panelElement, userEvent);
		await expect(panel.getByText("Not met · 3 problems")).toBeVisible();
		await expect(panel.getAllByText("Major")).toHaveLength(2);
		await expect(panel.queryByText(/citations/u)).not.toBeInTheDocument();
		await expect(panel.getByRole("button", { name: "Mark incorrect" })).toBeEnabled();
		await expect(panel.getByRole("button", { name: "Mark accepted" })).toBeEnabled();
		await expect(panel.queryByRole("button", { name: "Remove mark" })).not.toBeInTheDocument();
	},
});

/** The capture of the work left something out, and the details say what. */
export const PartlyReadWork = meta.story({
	args: { result: ready({ ...reviewResultDetail, notRead: "Some messages were not read." }) },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("Some messages were not read.")).toBeVisible();
	},
});

export const MarkdownExplanation = meta.story({
	args: {
		result: ready({
			...reviewResultDetail,
			explanation:
				"### Access check\n\n`CacheService.find` returns 404 for a cache miss and for a caller who may not read the entry. The second case is a `403`.",
		}),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		panel.getByRole("heading", { name: "Why this observation", level: 4 });
		await expect(panel.getByRole("heading", { name: "Access check", level: 5 })).toBeVisible();
		const code = panel.getByText("CacheService.find", { selector: "code" });
		await expect(code).toBeVisible();
		// The typography plugin draws a backtick on each side of inline code unless told not to.
		await expect(getComputedStyle(code, "::before").content).toBe("none");
	},
});

export const OpenQuestions = meta.story({
	args: { result: ready(resultDetail("22222222-5555-5555-5555-555555555555")) },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getAllByText("Could not determine")[0]).toBeVisible();
		const questions = within(panel.getByRole("list", { name: "Open questions" }));
		await expect(questions.getAllByRole("listitem")).toHaveLength(2);
		await expect(
			questions.getByText("Was the restore order agreed with the on-call team?"),
		).toBeVisible();
		questions.getByText(
			"Would settle it: A link to the discussion or incident that chose this order.",
		);
		await expect(
			panel.getByRole("link", { name: /^Runbook: restoring a workspace from backup/u }),
		).toBeVisible();
		await expect(
			questions.queryByText("Runbook: restoring a workspace from backup", { selector: "code" }),
		).not.toBeInTheDocument();
		await expect(questions.queryByText(/^At/u)).not.toBeInTheDocument();
		await expect(panel.queryByRole("list", { name: "Problems" })).not.toBeInTheDocument();
		await expect(panel.queryByText(/problems?$/u)).not.toBeInTheDocument();
	},
});

export const OneProblem = meta.story({
	args: { result: ready(resultDetail("88888888-8888-8888-8888-888888888888")) },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("Not met · 1 problem")).toBeVisible();
		await expect(panel.getAllByText("Trivial").length).toBeGreaterThan(0);
		await expect(panel.queryByRole("region", { name: "Evidence" })).not.toBeInTheDocument();
	},
});

export const Met = meta.story({
	args: {
		result: ready({
			...resultDetail("55555555-5555-5555-5555-555555555555"),
			item: gitlabMergeRequest,
			origin: "REQUEST",
			feedback: [],
		}),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		panel.getByText("Started by");
		await expect(panel.getByText("Requested")).toBeVisible();
		panel.getByText("Someone asked for this review.");
		// A record that lists no feedback has no feedback section, and claims none.
		await expect(panel.queryByRole("heading", { name: "Feedback", level: 4 })).toBeNull();
		await expect(
			panel.queryByRole("list", { name: "Feedback written from this observation" }),
		).toBeNull();
		await expect(panel.getAllByText("Met")[0]).toBeVisible();
		await expect(panel.queryByRole("list", { name: "Problems" })).not.toBeInTheDocument();
		within(panel.getByRole("region", { name: "Evidence" })).getByText("1 passage");
	},
});

const observed = "The discount starts above six passengers.";
export const CitedMergeRequest = meta.story({
	args: {
		result: ready({
			...resultDetail("55555555-5555-5555-5555-555555555555"),
			item: gitlabMergeRequest,
			explanation: observed,
			feedback: [],
			evidence: {
				search: null,
				inapplicability: null,
				openQuestions: [],
				citations: [
					{
						sourceKind: "scm.pull-request.diff",
						sourcePath: null,
						commit: recordedDiff.version,
						side: recordedDiff.side,
						path: recordedDiff.path,
						startLine: recordedDiff.startLine,
						endLine: recordedDiff.endLine,
						quote: "return size > 6 ? 10 : 0;",
						verification: null,
						piece: { ...recordedDiff, source: gitlabMergeRequest.reference },
					},
				],
			},
		}),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		const line = await panel.findByText("+43");
		await expect(line.closest("figure")).toHaveTextContent(observed);
		await expect(panel.getAllByText(observed)).toHaveLength(1);
	},
});

export const Reflow = meta.story({
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPanelOverflow(await settledDrawerPanel());
	},
});

export const NoLongerCurrent = meta.story({
	args: {
		result: ready({
			...resultDetail("bbbbbbbb-2222-2222-2222-222222222222"),
			endedAt: hoursBefore(5),
			endReason: "WORK_CHANGED",
		}),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		panel.getByText("Historical observation");
		panel.getByText("No longer current");
		panel.getByText("The work changed after this observation.");
		await expect(panel.queryByRole("alert")).toBeNull();
	},
});

/** Its record is there, but the current work could not be read: the panel says which work it is based on. */
export const UnverifiableWorkUnreadable = meta.story({
	args: {
		result: ready({
			...resultDetail("bbbbbbbb-2222-2222-2222-222222222222"),
			currentness: "UNVERIFIABLE",
			unverifiableReason: "WORK_UNREADABLE",
			capturedAt: daysBefore(3),
		}),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		panel.getByText("Cannot verify now");
		panel.getByText(
			`We could not read the current work to check this observation. It is based on the work as of ${formatDate(daysBefore(3))}, ${formatTime(daysBefore(3))}. It is not shown as current until we can check it again.`,
		);
		await expect(panel.queryByText(/is missing, or it comes from an earlier version/u)).toBeNull();
	},
});

export const EvidenceHidden = meta.story({
	args: {
		result: ready({
			...reviewResultDetail,
			evidenceHidden: true,
			evidence: null,
			problems: [],
		}),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		panel.getByText("The evidence of this observation is hidden.");
		await expect(panel.queryByText(/Nothing was quoted/u)).toBeNull();
	},
});

// A readable result whose evidence a person's erasure withheld: no claim that nothing was quoted.
export const EvidenceWithheld = meta.story({
	args: {
		result: ready({
			...reviewResultDetail,
			outcome: "MET",
			severity: null,
			summary: "Erased text",
			explanation: null,
			evidence: null,
			example: null,
			problems: [],
			evidenceHidden: false,
			evidenceVersion: 0,
		}),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("The evidence of this observation was withheld.")).toBeVisible();
		await expect(panel.queryByText(/Nothing was quoted/u)).toBeNull();
		await expect(panel.queryByText("The evidence of this observation is hidden.")).toBeNull();
	},
});

const unmarked: ReviewResultDetail = { ...reviewResultDetail, marks: [] };
const markByKeyboard = fn<ResultLevelProps["marks"]["onMark"]>(async () => undefined);

/**
 * Marking from the keyboard. Escape closes only the popover, not the level under it. A mark that
 * saves turns the same trigger into Remove mark, so focus stays where the reader was.
 */
export const MarkIncorrectByKeyboard = meta.story({
	args: { result: ready(unmarked), marks: { ...markActions, onMark: markByKeyboard } },
	parameters: { chromatic: { disableSnapshot: true } },
	render: (args) => (
		<Stateful initial={unmarked}>
			{(result, setResult) => (
				<InLevelStack entry={resultLevel(result.id)} path={args.path}>
					{(level) => (
						<ResultLevel
							{...args}
							{...level}
							result={ready(result)}
							marks={{
								...args.marks,
								onMark: async (kind, reason) => {
									await markByKeyboard(kind, reason);
									// The route's answer: the result read again with its new mark.
									setResult({
										...result,
										markedIncorrectAt: hoursBefore(0),
										marks: [mark({ id: "mark-new", kind, reason, createdAt: hoursBefore(0) })],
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
		const panelElement = await settledDrawerPanel();
		const panel = within(panelElement);
		const trigger = panel.getByRole("button", { name: "Mark incorrect" });
		trigger.focus();
		await userEvent.keyboard("{Enter}");
		const popover = await screen.findByRole("dialog", {
			name: "Mark this observation incorrect",
		});
		const reason = within(popover).getByRole("textbox", { name: "Reason" });
		await waitFor(async () => expect(reason).toHaveFocus());
		await expectGenuinelyDisabled(within(popover).getByRole("button", { name: "Mark incorrect" }));

		await userEvent.keyboard("{Escape}");
		await waitFor(async () =>
			expect(screen.queryByRole("dialog", { name: "Mark this observation incorrect" })).toBeNull(),
		);
		await expect(panelElement).toBeVisible();
		await expect(args.path.onClose).not.toHaveBeenCalled();
		await waitFor(async () => expect(trigger).toHaveFocus());

		await userEvent.keyboard("{Enter}");
		const again = await screen.findByRole("dialog", { name: "Mark this observation incorrect" });
		await waitFor(async () =>
			expect(within(again).getByRole("textbox", { name: "Reason" })).toHaveFocus(),
		);
		await userEvent.paste("  The 404 comes from the router.  ");
		await userEvent.tab();
		await userEvent.tab();
		await expect(within(again).getByRole("button", { name: "Mark incorrect" })).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(markByKeyboard).toHaveBeenCalledWith(
			"INCORRECT",
			"The 404 comes from the router.",
		);

		await waitFor(async () =>
			expect(screen.queryByRole("dialog", { name: "Mark this observation incorrect" })).toBeNull(),
		);
		await waitFor(async () => expect(trigger).toHaveFocus());
		await expect(trigger).toHaveAccessibleName("Remove mark");
	},
});

export const MarkIncorrectFails = meta.story({
	args: {
		marks: {
			...markActions,
			onMark: fn(async () => {
				throw new Error("409");
			}),
		},
	},
	parameters: { chromatic: { disableSnapshot: true } },
	play: async ({ args, userEvent }) => {
		const panel = within(await settledDrawerPanel());
		await userEvent.click(panel.getByRole("button", { name: "Mark incorrect" }));
		const popover = await screen.findByRole("dialog", {
			name: "Mark this observation incorrect",
		});
		const reason = within(popover).getByRole("textbox", { name: "Reason" });
		await expectSettledVisible(reason);
		await userEvent.click(reason);
		await userEvent.paste("The 404 comes from the router.");
		await userEvent.click(within(popover).getByRole("button", { name: "Mark incorrect" }));
		await expect(args.marks.onMark).toHaveBeenCalledOnce();
		await expect(within(popover).getByRole("textbox", { name: "Reason" })).toHaveValue(
			"The 404 comes from the router.",
		);
	},
});

export const MarkedIncorrect = meta.story({
	args: { result: ready(markedIncorrect) },
	play: async ({ args, userEvent }) => {
		const panelElement = await settledDrawerPanel();
		const panel = within(panelElement);
		const [chip, ...others] = panel.getAllByText("Marked incorrect", {
			selector: "[data-sheet-status] *",
		});
		if (!chip) {
			throw new Error("The level does not say it was marked incorrect");
		}
		await expect(others).toHaveLength(0);
		await expect(precedes(panel.getByRole("heading", { level: 2 }), chip)).toBe(true);
		await expect(
			panel.getByText(/Its pending feedback stops and posted comments on the work are retracted/u),
		).toBeVisible();
		await expect(panel.getByRole("button", { name: "Remove mark" })).toBeEnabled();
		await expect(panel.queryByRole("button", { name: "Mark incorrect" })).not.toBeInTheDocument();
		await expect(panel.queryByRole("button", { name: "Mark accepted" })).not.toBeInTheDocument();
		await expect(panel.getAllByText("Original suggestion")[0]).toBeVisible();
		await expect(panel.queryByText("Next step")).toBeNull();
		const history = within(panel.getByRole("list", { name: "History" }));
		await expect(history.getAllByRole("listitem").map((entry) => entry.textContent)).toEqual([
			expect.stringMatching(/^Recorded/u),
			expect.stringMatching(/^Marked incorrect.*by Ada Admin/u),
			expect.stringMatching(/^Mark removed.*by an account that no longer exists/u),
			expect.stringMatching(/^Marked incorrect.*by Ada Admin/u),
		]);
		await userEvent.click(panel.getByRole("button", { name: "Remove mark" }));
		const popover = await screen.findByRole("dialog", { name: "Remove the incorrect mark" });
		await expectSettledVisible(
			within(popover).getByText(
				"The observation counts again. A comment that left the work because of the mark does not come back by itself.",
			),
		);
		const reason = within(popover).getByRole("textbox", { name: "Reason" });
		await userEvent.click(reason);
		await userEvent.paste("The router does return the cache's 404.");
		await userEvent.click(within(popover).getByRole("button", { name: "Remove mark" }));
		await expect(args.marks.onRemoveMark).toHaveBeenCalledWith(
			"mark-2",
			"The router does return the cache's 404.",
		);
		await waitFor(async () => expect(screen.queryByRole("textbox", { name: "Reason" })).toBeNull());
	},
});

export const MarkedAccepted = meta.story({
	args: { result: ready(markedAccepted) },
	play: async ({ args, userEvent }) => {
		const panel = within(await settledDrawerPanel());
		within(panel.getByRole("list", { name: "History" })).getByText("Marked accepted");
		await expect(panel.getByRole("button", { name: "Mark incorrect" })).toBeEnabled();
		await expect(panel.queryByRole("button", { name: "Mark accepted" })).not.toBeInTheDocument();
		await userEvent.click(panel.getByRole("button", { name: "Remove mark" }));
		const popover = await screen.findByRole("dialog", { name: "Remove the accepted mark" });
		const reason = within(popover).getByRole("textbox", { name: "Reason" });
		await expectSettledVisible(reason);
		await userEvent.click(reason);
		await userEvent.paste("Accepted by mistake.");
		await userEvent.click(within(popover).getByRole("button", { name: "Remove mark" }));
		await expect(args.marks.onRemoveMark).toHaveBeenCalledWith("mark-3", "Accepted by mistake.");
	},
});

export const Marking = meta.story({
	args: { marks: { ...markActions, pending: true } },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("button", { name: "Mark incorrect" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
		await expect(panel.getByRole("button", { name: "Mark accepted" })).toHaveAttribute(
			"aria-disabled",
			"true",
		);
	},
});

export const Loading = meta.story({
	args: { result: { status: "loading" } },
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByRole("heading", { level: 2 })).toHaveAccessibleName(
			"Loading observation…",
		);
		panel.getByRole("button", { name: "Practice reviews" });
		await expect(panel.queryByText("We could not load this observation")).not.toBeInTheDocument();
		await expect(panel.queryByRole("button", { name: "Mark incorrect" })).not.toBeInTheDocument();
	},
});

export const LoadFailed = meta.story({
	args: {
		result: {
			status: "error",
			pending: false,
			error: { status: 500 },
			onRetry: fn(),
		},
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(panel.getByText("We could not load this observation")).toBeVisible();
		await expect(screen.getByRole("dialog")).toHaveAccessibleName("Observation");
		await expect(panel.queryByRole("button", { name: "Mark incorrect" })).not.toBeInTheDocument();
		await expect(panel.getByRole("button", { name: "Retry" })).toBeEnabled();
	},
});

// A Does not apply that the practice's Applies when check proved quotes nothing. It shows its own
// reason, not a source denial, and no evidence section.
export const DoesNotApplyByPathCheck = meta.story({
	args: {
		result: ready({
			...reviewResultDetail,
			outcome: "DOES_NOT_APPLY",
			summary: "This practice does not apply",
			explanation: "No changed path is under docs/.",
			evidence: {
				citations: [],
				openQuestions: [],
				search: null,
				inapplicability: {
					consulted: ["scm.pull-request.diff"],
					prerequisite: "At least one Applies when condition must match",
					ruledOutBy: "No changed path is under docs/.",
				},
			},
			problems: [],
			evidenceHidden: false,
		}),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(
			panel.getByRole("heading", { name: "This practice does not apply", level: 2 }),
		).toBeVisible();
		await expect(panel.getByText("No changed path is under docs/.")).toBeVisible();
		await expect(panel.queryByRole("region", { name: "Evidence" })).not.toBeInTheDocument();
		await expect(panel.queryByText(RESULT_WORDS_UNAVAILABLE)).not.toBeInTheDocument();
		await expect(panel.queryByText(/could not be verified/u)).not.toBeInTheDocument();
	},
});

// Source denial must not imply that no evidence was captured.
export const WithheldObservation = meta.story({
	args: {
		result: ready({
			...reviewResultDetail,
			summary: null,
			explanation: null,
			evidence: null,
			problems: [],
			evidenceHidden: true,
		}),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		await expect(
			panel.getByRole("heading", {
				name: "This observation is withheld because its sources may not be used here.",
				level: 2,
			}),
		).toBeVisible();
		await expect(panel.getByText(RESULT_WORDS_UNAVAILABLE)).toBeVisible();
		await expect(panel.queryByText(/Nothing was quoted/u)).not.toBeInTheDocument();
		panel.getByText(reviewResultDetail.practiceName);
	},
});

export const ObservationWithoutSummary = meta.story({
	args: {
		result: ready({
			...reviewResultDetail,
			outcome: "MET",
			severity: null,
			summary: null,
			explanation: null,
			evidenceHidden: false,
			evidenceVersion: 0,
			problems: [],
		}),
	},
	play: async () => {
		await settledDrawerPanel();
		await expect(
			screen.getByRole("heading", { name: "This observation has no summary.", level: 2 }),
		).toBeVisible();
	},
});

export const HiddenProblemEvidence = meta.story({
	args: {
		result: ready({
			...reviewResultDetail,
			evidenceHidden: true,
			evidence: null,
			problems: reviewResultDetail.problems.map((problem) => ({
				...problem,
				summary: "Evidence hidden",
				explanation: null,
				citations: [],
			})),
		}),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		panel.getAllByText(
			"Quoted evidence is hidden because access to its sources could not be verified.",
		);
		await expect(panel.queryByText(/Nothing was quoted/u)).not.toBeInTheDocument();
	},
});

const WITHHELD_ID = "f0000000-0000-4000-8000-000000000001";
const CONVERSATION_ID = "f0000000-0000-4000-8000-000000000002";
const WITHDRAWN_ID = "f0000000-0000-4000-8000-000000000003";
const WITHDRAWN_READY_ID = "f0000000-0000-4000-8000-000000000004";

/**
 * The feedback written from the result, each named by where it went and how far it got, and each
 * opening its own sheet in this one's place. A withdrawn piece says so: one withdrawn after delivery
 * keeps its receipt and gains the flag, one withdrawn while ready is no longer offered as ready.
 */
export const WithItsFeedback = meta.story({
	args: {
		result: ready({
			...reviewResultDetail,
			feedback: [
				{
					id: WITHHELD_ID,
					destination: "ON_WORK",
					state: "WITHHELD",
					deliveredAt: null,
					withdrawn: false,
				},
				{
					id: CONVERSATION_ID,
					destination: "CONVERSATION",
					state: "DELIVERED",
					deliveredAt: hoursBefore(2),
					withdrawn: false,
				},
				{
					id: WITHDRAWN_ID,
					destination: "PRACTICE_PAGE",
					state: "DELIVERED",
					deliveredAt: daysBefore(1),
					withdrawn: true,
				},
				{
					id: WITHDRAWN_READY_ID,
					destination: "CONVERSATION",
					state: "READY",
					deliveredAt: null,
					withdrawn: true,
				},
			],
		}),
	},
	play: async () => {
		const panel = within(await settledDrawerPanel());
		const list = within(
			panel.getByRole("list", { name: "Feedback written from this observation" }),
		);
		await expect(list.getAllByRole("listitem")).toHaveLength(4);
		const conversation = deliveryOutcome({
			destination: "CONVERSATION",
			state: "DELIVERED",
			stopReason: null,
			withdrawn: false,
			deliveredAt: null,
		});
		for (const [name, id] of [
			[
				`${FEEDBACK_DESTINATION_DEFS.ON_WORK.label}, ${DELIVERY_STATE_DEFS.WITHHELD.label}`,
				WITHHELD_ID,
			],
			[`${FEEDBACK_DESTINATION_DEFS.CONVERSATION.label}, ${conversation.label}`, CONVERSATION_ID],
			[
				`${FEEDBACK_DESTINATION_DEFS.PRACTICE_PAGE.label}, ${DELIVERY_STATE_DEFS.DELIVERED.label}, withdrawn`,
				WITHDRAWN_ID,
			],
			[
				`${FEEDBACK_DESTINATION_DEFS.CONVERSATION.label}, Ready, then withdrawn`,
				WITHDRAWN_READY_ID,
			],
		] as const) {
			await expect(levelsOpenedBy(list.getByRole("link", { name }))).toEqual([`feedback:${id}`]);
		}
		// The withdrawn ready piece names its withdrawal in its outcome, so only the delivered one gets the flag.
		await expect(list.getAllByText(FEEDBACK_DECISION_DEFS.WITHDRAW.label)).toHaveLength(1);
		await expect(list.getByText(/^Previously delivered on /u)).toBeVisible();
		await expect(list.queryByText("Ready for conversation")).toBeNull();
	},
});

export const ReadingFacts = meta.story({
	args: {
		result: ready({
			...reviewResultDetail,
			facts: {
				read: [{ source: "scm.pull-request.diff", read: 1, of: 2, missed: ["src/clock.ts"] }],
				agents: { asked: 1, failed: 0 },
				notCaptured: [],
			},
		}),
	},
	play: async ({ userEvent }) => {
		const panel = within(await settledDrawerPanel());
		await userEvent.click(panel.getByRole("button", { name: "Read 1 of 2 files" }));
		await expect(panel.getByText("src/clock.ts")).toBeVisible();
	},
});
