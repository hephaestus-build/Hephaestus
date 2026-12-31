import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";
import { EvidenceReaderContext, type OwnReaderProps } from "@/integrations/citations/readers";
import { first as recordedDiff } from "@/integrations/citations/reviewed-examples";
import { openProfileReview, tracedMergeRequest } from "@/stories/profile-reviews-story-mock-data";

import type { ResultDetail, ResultList } from "@/api/types.gen";
import { SEVERITY_DEFS } from "@/components/practice-vocabulary/severity-defs";
import { WRITTEN_BY_HEPHAESTUS } from "@/components/practice-vocabulary/WrittenByHephaestusNote";
import { formatDate, formatDay, formatTime } from "@/lib/dates";
import { observationFeedbackRows } from "@/stories/feedback-rows";
import { expectSettledVisible } from "@/stories/overlay";
import {
	detailResult,
	listedResult,
	ownFeedback,
	metWithExample,
	metWithoutSummary,
	searchedAndFoundNothing,
	undeterminedResult,
} from "@/stories/practice-detail-story-mock-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { daysBefore } from "@/stories/story-clock";

import { ObservationDetailSkeleton, ReviewResultDetails, ReviewResultRow } from "./ReviewResultRow";

/** The section a detail label heads. */
function sectionOf(label: HTMLElement): HTMLElement {
	const section = label.parentElement;
	if (section === null) {
		throw new Error(`"${label.textContent}" has no section around it.`);
	}
	return section;
}

const strength: ResultDetail = {
	...metWithExample,
	id: "00000000-0000-4000-8000-000000000401",
	reviewId: openProfileReview.review.id,
	item: tracedMergeRequest,
	origin: openProfileReview.review.origin,
	recordedAt: openProfileReview.review.createdAt,
	practiceSlug: "explains-decisions",
	practiceName: "Explain significant decisions",
	summary: "The reasoning is recorded next to the changed behavior",
	example: null,
	explanation:
		"The comment above the changed branch states why the timeout was raised, so a later reader does not have to reconstruct it from the diff.",
	evidence: {
		search: null,
		inapplicability: null,
		openQuestions: [],
		citations: [
			{
				sourceKind: "scm.pull-request.diff",
				hidden: null,
				sourcePath: "acme/api!1423",
				path: "server/application/src/main/java/de/tum/cit/aet/hephaestus/agent/AgentClient.java",
				side: "NEW",
				commit: null,
				startLine: 88,
				endLine: 90,
				quote:
					"// Raised from 30s: the practice script step regularly needs 45s on a cold cache.\n" +
					"private static final Duration TIMEOUT = Duration.ofSeconds(90);",
				piece: null,
				verification: null,
			},
			{
				sourceKind: "scm.pull-request.diff",
				hidden: null,
				sourcePath: "acme/api!1423",
				path: "server/application/src/main/resources/application.yml",
				side: "NEW",
				commit: null,
				startLine: 12,
				endLine: 12,
				quote: "agent.timeout: 90s",
				piece: null,
				verification: null,
			},
		],
	},
	feedback: openProfileReview.feedback,
};

const outcomes: ResultList[] = [
	{ ...listedResult(detailResult), problems: [], summary: "The exception is caught and discarded" },
	{
		...listedResult(metWithExample),
		summary: "The boundary does not fall back to an unsafe value",
	},
	{
		...listedResult(metWithExample),
		id: "00000000-0000-0000-0000-000000000401",
		outcome: "DOES_NOT_APPLY",
		summary: "This change performs no network request",
	},
	{
		...listedResult(undeterminedResult),
		summary: "The evidence does not settle whether the page is current",
	},
];

const meta = preview.meta({
	component: ReviewResultRow,
	parameters: { layout: "padded" },
	// The feedback rows are the caller's, as the practice profile route draws them.
	args: { result: strength, renderFeedback: observationFeedbackRows() },
	decorators: [
		(Story) => (
			<div className="rounded-lg border">
				<Story />
			</div>
		),
	],
});

function CitationReader({ request, children }: OwnReaderProps) {
	const { locator } = request;
	const passage =
		locator.piece === "CITATION" ? strength.evidence?.citations[locator.index]?.quote : undefined;
	return children({
		status: "ready",
		piece:
			passage == null
				? { kind: "UNAVAILABLE" }
				: {
						kind: "QUOTE",
						quote: passage,
						omissions: ["The review kept the quote without the surrounding lines."],
					},
	});
}

/** Both released quotations remain visible when the source has no surrounding lines. */
export const OpenedCitation = meta.story({
	args: { ownEvidence: true, result: { ...strength, feedback: [] } },
	decorators: [
		(Story) => (
			<EvidenceReaderContext
				value={{ workspaceSlug: "sample", reader: "author", Reader: CitationReader }}
			>
				<Story />
			</EvidenceReaderContext>
		),
	],
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getAllByText(/without the surrounding lines/u)).toHaveLength(2);
		await expect(canvas.getByText("agent.timeout: 90s")).toBeVisible();
		const unavailable = "This evidence isn’t available.";
		await expect(canvas.queryByText(unavailable)).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Show work details" }));
		await expect(await canvas.findByText(unavailable)).toBeVisible();
		await expect(canvas.getByText("agent.timeout: 90s")).toBeVisible();
	},
});

const sharedCitation = {
	sourceKind: "scm.pull-request.diff",
	hidden: null,
	sourcePath: "harbor/timetable#93",
	path: recordedDiff.path,
	side: recordedDiff.side,
	commit: recordedDiff.version,
	startLine: recordedDiff.startLine,
	endLine: recordedDiff.endLine,
	quote: "return size > 6 ? 10 : 0;",
	verification: { status: "VERIFIED" as const, itemSha256: "b".repeat(64) },
	piece: null,
};
const sharedProblem = detailResult.problems[0];
if (!sharedProblem) {
	throw new Error("Missing problem");
}
const sharedResult = {
	...detailResult,
	item: {
		id: recordedDiff.source.id,
		kind: recordedDiff.source.kind,
		reference: recordedDiff.source,
	},
	itemVersion: recordedDiff.version,
	feedback: [],
	summary: "Groups of six miss the discount.",
	explanation: "The offer starts at six passengers.",
	problems: [
		{
			...sharedProblem,
			resultId: detailResult.id,
			summary: "The boundary excludes six.",
			explanation: "A strict comparison excludes the first eligible group.",
			nextStep: "Include six in the test.",
			citations: [sharedCitation],
		},
	],
	evidence: { citations: [sharedCitation], search: null, inapplicability: null, openQuestions: [] },
} satisfies ResultDetail;

function ProblemReader({ request: { locator }, children }: OwnReaderProps) {
	if (
		locator.piece !== "PROBLEM" ||
		locator.problemId !== sharedProblem?.id ||
		locator.index !== 0
	) {
		throw new Error("Only the cited problem should be requested");
	}
	return children({ status: "ready", piece: recordedDiff });
}

/** The problem and its observation point to one verified occurrence. */
export const SharedLine = meta.story({
	args: { ownEvidence: true, result: sharedResult },
	decorators: [
		(Story) => (
			<EvidenceReaderContext
				value={{ workspaceSlug: "sample", reader: "author", Reader: ProblemReader }}
			>
				<Story />
			</EvidenceReaderContext>
		),
	],
	play: async ({ canvas }) => {
		const line = await canvas.findByText("Selected new line");
		const passage = line.closest("figure");
		await expect(passage).toHaveTextContent(sharedResult.explanation);
		await expect(passage).toHaveTextContent("Include six in the test.");
		await expect(canvas.getAllByText(sharedResult.explanation)).toHaveLength(1);
		await expectNoPageOverflow();
	},
});

const readFollowUp = fn(() => null);
const publicExample = { ...detailResult, itemVersion: "example-version" };

/** A public example has no own-result reader, even if its fixture has full problem text. */
export const PublicExample = meta.story({
	args: {
		result: publicExample,
		details: <ReviewResultDetails result={publicExample} followUp={readFollowUp} />,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list", { name: "Problems" })).toBeVisible();
		await expect(readFollowUp).not.toHaveBeenCalled();
	},
});

const openDraft = fn();

/** The signed-in author can open an unsent question when Hephaestus can answer. */
export const AskAboutObservation = meta.story({
	args: { details: <ReviewResultDetails result={strength} ownEvidence onAsk={openDraft} /> },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Ask Hephaestus" }));
		await expect(openDraft).toHaveBeenCalledOnce();
	},
});

export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.queryByRole("button", { name: "Ask Hephaestus" })).toBeNull();
		const row = canvas.getByRole("button", { name: /The reasoning is recorded/u });
		await expect(row).toHaveAttribute("aria-expanded", "true");
		await expect(canvas.getByText("Explain significant decisions")).toBeVisible();
		await expect(canvas.getByText("Met")).toBeVisible();
		await expect(canvas.queryByText(formatDay(strength.recordedAt))).toBeNull();
		const labels = ["Why it was noted", "Evidence", "Feedback from this observation"];
		const positions = labels.map((label) => canvas.getByText(label).getBoundingClientRect().top);
		await expect([...positions].sort((a, b) => a - b)).toStrictEqual(positions);
		await expect(
			canvas.getByText("private static final Duration TIMEOUT = Duration.ofSeconds(90);"),
		).toBeVisible();
		await expect(canvas.getByText("agent.timeout: 90s")).toBeVisible();
		// The feedback the observation gave, in a box: where it went, its delivery state and the way
		// to read it there. No response controls inside the observation.
		const feedback = canvas.getByRole("list", { name: "Feedback from this observation" });
		await expect(within(feedback).getByText("On the work")).toBeVisible();
		await expect(
			within(feedback).getAllByRole("link", { name: /^Read (?:the )?comment/u })[0],
		).toBeVisible();
		await expect(
			canvas.queryByRole("group", { name: /^Your response to the feedback/u }),
		).toBeNull();
		// Each destination is numbered as the problems are, and its links read as links at rest.
		await expect(feedback.querySelector("[data-destination-number]")).toHaveTextContent("1");
		const [comment] = within(feedback).getAllByRole("link", { name: /^Read (?:the )?comment/u });
		await expect(comment).toHaveAttribute(
			"href",
			`${tracedMergeRequest.reference.url ?? ""}#note_2481902`,
		);
		await expect(getComputedStyle(comment ?? feedback).textDecorationLine).toContain("underline");
		await expect(
			getComputedStyle(feedback.querySelector("[data-observation-feedback]") ?? feedback)
				.backgroundColor,
		).not.toBe("rgba(0, 0, 0, 0)");

		await userEvent.tab();
		await expect(row).toHaveFocus();
		await userEvent.keyboard(" ");
		await waitFor(async () => {
			await expect(
				canvas.queryByRole("list", { name: "Feedback from this observation" }),
			).toBeNull();
		});
		await expect(row).toHaveAttribute("aria-expanded", "false");
		await expect(row).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await canvas.findByRole("list", { name: "Feedback from this observation" });
		await expect(row).toHaveAttribute("aria-expanded", "true");
		await expect(row).toHaveFocus();
	},
});

/** A caller that draws no feedback rows: the observation lists no feedback. */
export const WithoutFeedbackRows = meta.story({
	args: { renderFeedback: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Why it was noted")).toBeVisible();
		await expect(canvas.queryByText("Feedback from this observation")).toBeNull();
	},
});

export const ListedResult = meta.story({
	args: { result: listedResult(detailResult) },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("button", { name: /The refactor and the fix arrived together/u }),
		).toHaveTextContent("Not met · 3 problems");
		const problems = canvas.getByRole("list", { name: "Problems" });
		await expect(within(problems).getAllByRole("listitem")).toHaveLength(3);
		// Each problem carries its number in a small circle before its title.
		const numbers = [...problems.querySelectorAll("[data-problem-number]")];
		await expect(numbers.map((number) => number.textContent)).toStrictEqual(["1", "2", "3"]);
		const [first] = numbers;
		if (first === undefined) {
			throw new Error("Expected a numbered problem.");
		}
		const circle = getComputedStyle(first);
		await expect(circle.borderRadius).not.toBe("0px");
		await expect(first.getBoundingClientRect().width).toBeCloseTo(
			first.getBoundingClientRect().height,
			0,
		);
		const rows = within(problems).getAllByRole("listitem");
		await expect(rows.map((row) => getComputedStyle(row).borderBottomWidth)).toEqual([
			"1px",
			"1px",
			"0px",
		]);
		await expect(rows.every((row) => getComputedStyle(row).boxShadow === "none")).toBe(true);
		await expect(canvas.queryByText("Why it was noted")).toBeNull();
		await expect(canvas.queryByText("Feedback from this observation")).toBeNull();
		await expect(canvas.queryByRole("group")).toBeNull();
	},
});

export const StaleWithoutEvidence = meta.story({
	args: {
		result: { ...strength, currentness: "STALE", explanation: null, evidence: null },
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("The practice or the reviewed work changed after this observation."),
		).toBeVisible();
		await expect(canvas.queryByText("Why it was noted")).not.toBeInTheDocument();
		await expect(canvas.queryByText("Evidence")).not.toBeInTheDocument();
		await expect(canvas.getByText("Feedback from this observation")).toBeVisible();
	},
});

/** Its record is missing or from an earlier review version: no later read can verify it. */
export const UnverifiableRecordMissing = meta.story({
	args: {
		result: {
			...strength,
			currentness: "UNVERIFIABLE",
			unverifiableReason: "RECORD_MISSING",
			capturedAt: null,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("note")).toHaveTextContent(
			"We cannot verify what this observation was based on.",
		);
	},
});

/** Its record is there, but the current work could not be read: the note says which work it is based on. */
export const UnverifiableWorkUnreadable = meta.story({
	args: {
		result: {
			...strength,
			currentness: "UNVERIFIABLE",
			unverifiableReason: "WORK_UNREADABLE",
			capturedAt: daysBefore(3),
		},
	},
	play: async ({ canvas }) => {
		const note = canvas.getByRole("note");
		await expect(note).toHaveTextContent(
			"We could not read the current work to check this observation.",
		);
		await expect(note).toHaveTextContent(
			`It is based on the work as of ${formatDate(daysBefore(3))}, ${formatTime(daysBefore(3))}.`,
		);
		await expect(note).not.toHaveTextContent(/missing|earlier version/u);
	},
});

export const MarkedIncorrect = meta.story({
	args: { result: { ...strength, markedIncorrectAt: daysBefore(1) } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Marked incorrect")).toBeVisible();
		await expect(
			canvas.getByText("A workspace admin marked this observation as incorrect."),
		).toBeVisible();
		await expect(canvas.queryByText(/^Reason:/u)).toBeNull();
	},
});

const adminReason =
	"The change covers the **empty list** in a regression test.\nSee the new test case.";

export const MarkedIncorrectWithReason = meta.story({
	args: {
		result: {
			...strength,
			markedIncorrectAt: daysBefore(1),
			markedIncorrectReason: adminReason,
		},
	},
	play: async ({ canvas }) => {
		const reason = canvas.getByText(/The change covers the \*\*empty list\*\*/u);
		await expect(reason).toBeVisible();
		await expect(reason.textContent).toContain(adminReason);
		await expect(getComputedStyle(reason).whiteSpace).toBe("pre-wrap");
	},
});

/** The capture of the work left something out, and the open observation says what. */
export const PartlyReadWork = meta.story({
	args: { result: { ...strength, notRead: "The review did not read binary files." } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The review did not read binary files.")).toBeVisible();
	},
});

export const MetWithoutSummary = meta.story({
	args: { result: metWithoutSummary },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText(metWithoutSummary.practiceName)).toHaveLength(1);
		await expect(canvas.getByText(metWithoutSummary.practiceName)).toBeVisible();
	},
});

export const EveryOutcome = meta.story({
	render: (args) => (
		<ul className="divide-y">
			{outcomes.map((result) => (
				<li key={result.id}>
					<ReviewResultRow {...args} result={result} />
				</li>
			))}
		</ul>
	),
	play: async ({ canvas }) => {
		const buttons = canvas.getAllByRole("button");
		await expect(buttons.map((button) => button.textContent)).toStrictEqual([
			"Not met",
			"Met",
			"Does not apply",
			"Could not determine",
		]);
		for (const button of buttons) {
			await expect(button).not.toHaveAttribute("aria-expanded");
		}
		await expect(canvas.queryByText("Major")).toBeNull();
		await expect(canvas.queryByText("Critical")).toBeNull();
	},
});

export const OutcomeExplained = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.hover(canvas.getByText("Met"));
		await expectSettledVisible(
			await screen.findByText(/practice standard is met in the reviewed evidence/u),
		);
	},
});

export const OutcomeWithoutDetails = meta.story({
	args: { result: listedResult(metWithExample) },
	play: async ({ canvas, userEvent }) => {
		const outcome = canvas.getByRole("button", { name: "Met" });
		await userEvent.tab();
		await expect(outcome).toHaveFocus();
		const name = /practice standard is met in the reviewed evidence/u;
		const explanation = await screen.findByRole("tooltip", { name });
		await expectSettledVisible(explanation);

		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(screen.queryByRole("tooltip", { name })).toBeNull());
		await expect(outcome).toHaveFocus();
	},
});

export const MobileReflow = meta.story({
	args: {
		result: { ...detailResult, origin: "BACKFILL", feedback: [] },
	},
	parameters: { chromatic: { viewports: [320] } },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		// How the review began is the review's to say, not the observation's.
		await expect(canvas.queryByText("Backfilled")).not.toBeInTheDocument();
		await expectNoPageOverflow();
	},
});

export const SearchedAndFoundNothing = meta.story({
	args: { result: searchedAndFoundNothing },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("What was checked")).toBeVisible();
		await expect(canvas.getByText("Looked for")).toBeVisible();
		await expect(
			canvas.getByText("a test exercising the new caching branch of the loader"),
		).toBeVisible();
		await expect(
			canvas.getByText("The code changes and Files and history in the repository"),
		).toBeVisible();
		await expect(canvas.getByText("How far it reached")).toBeVisible();
		await expect(
			canvas.getByText(/^every test file the diff touches/u, { selector: "p" }),
		).toBeVisible();
		const explanation = canvas.getByText(/^The branch is new in this change/u, { selector: "p" });
		await expect(within(explanation).getByText("loadFromCache").tagName).toBe("CODE");
		await expect(canvas.queryByText(/`/u)).toBeNull();
	},
});

export const RejectedSuggestion = meta.story({
	args: { result: { ...detailResult, markedIncorrectAt: daysBefore(1) } },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("Original suggestion")[0]).toBeVisible();
		await expect(canvas.queryByText("Next step")).toBeNull();
	},
});
export const NotMetWithProblems = meta.story({
	args: { result: detailResult },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("button", { name: /The refactor and the fix arrived together/u }),
		).toHaveTextContent("Not met · 3 problems");
		const problems = canvas.getByRole("list", { name: "Problems" });
		const items = within(problems).getAllByRole("listitem");
		await expect(items).toHaveLength(3);
		// The open observation says once that Hephaestus wrote its words.
		await expect(canvas.getByText(WRITTEN_BY_HEPHAESTUS)).toBeVisible();
		await expect(
			within(items[0] ?? problems).getByText("The caching change hides inside the package move"),
		).toBeVisible();
		await expect(within(problems).getByText("PracticeCatalogLoader").tagName).toBe("CODE");
		await expect(
			within(problems).getByText("Move the class in one commit and add the cache in the next."),
		).toBeVisible();
		// Each problem shows its severity, from the registry the admin pages use, right after its
		// number, so a problem that blocks the work and a small gap no longer look alike.
		for (const item of items) {
			const number = item.querySelector("[data-problem-number]");
			await expect(number?.nextElementSibling).toHaveAttribute("data-slot", "badge");
		}
		await expect(
			items.map((item) => item.querySelector("[data-slot=badge]")?.textContent),
		).toStrictEqual(
			[...detailResult.problems]
				.sort((a, b) => a.position - b.position)
				.map((problem) => SEVERITY_DEFS[problem.severity].label),
		);
		await expect(
			within(problems).getByText(
				'@Cacheable(cacheNames = "practice-catalog", key = "#workspaceId")',
			),
		).toBeVisible();
	},
});

export const CouldNotDetermine = meta.story({
	args: { result: undeterminedResult },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Could not determine")).toBeVisible();
		const questions = canvas.getByRole("list", { name: "Open questions" });
		await expect(within(questions).getAllByRole("listitem")).toHaveLength(2);
		await expect(
			within(questions).getByText("Was the package move asked for in the linked issue?"),
		).toBeVisible();
		await expect(within(questions).getAllByText("Would settle it")).toHaveLength(2);
		await expect(
			within(questions).getByText("The text of issue #880, which the description links."),
		).toBeVisible();
		await expect(within(questions).getByText('"body" : "Closes #880"')).toBeVisible();
		await expect(canvas.queryByText("Problems")).toBeNull();
		await expect(canvas.queryByText("What was checked")).toBeNull();
		// A Could not determine cites what it rests on, beside the questions it leaves open.
		const evidence = sectionOf(canvas.getByText("Evidence"));
		await expect(
			within(evidence).getByText(/Move the loader into the catalogue package/u),
		).toBeVisible();
	},
});

export const ExampleFromThisWork = meta.story({
	args: { result: metWithExample },
	play: async ({ canvas }) => {
		const example = sectionOf(canvas.getByText("Example from this work"));
		await expect(
			within(example).getByText(
				"This commit moves the loader and changes nothing else, so it can be reverted on its own.",
			),
		).toBeVisible();
		await expect(
			within(example).getByText("package de.tum.cit.aet.hephaestus.practices.catalog;"),
		).toBeVisible();
		await expect(example.querySelector("[class*='success']")).toBeNull();
		await expect(canvas.queryByText(/great|well done|nice work/iu)).toBeNull();
		// A Met cites what it rests on; the example is one instance, not the whole evidence.
		const evidence = sectionOf(canvas.getByText("Evidence"));
		await expect(
			within(evidence).getByText(
				'@Cacheable(cacheNames = "practice-catalog", key = "#workspaceId")',
			),
		).toBeVisible();
	},
});

/**
 * A Does not apply that the practice's Applies when check proved quotes nothing. It shows its own
 * reason and what was checked, with no evidence section and no word of unavailable text.
 */
export const DoesNotApplyByPathCheck = meta.story({
	args: {
		result: {
			...strength,
			id: "00000000-0000-0000-0000-000000000501",
			outcome: "DOES_NOT_APPLY",
			summary: "This practice does not apply",
			explanation: "No changed path is under docs/.",
			example: null,
			problems: [],
			feedback: [],
			evidence: {
				search: null,
				openQuestions: [],
				citations: [],
				inapplicability: {
					consulted: ["scm.pull-request.diff"],
					prerequisite: "At least one Applies when condition must match",
					ruledOutBy: "No changed path is under docs/.",
				},
			},
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This practice does not apply")).toBeVisible();
		await expect(canvas.getByText("What was checked")).toBeVisible();
		await expect(canvas.getByText("Nothing to judge because")).toBeVisible();
		await expect(canvas.queryByText("Evidence")).toBeNull();
		await expect(canvas.queryByText("Observation text unavailable")).toBeNull();
	},
});

/**
 * A migrated observation: the server cannot verify its record (`RECORD_MISSING`, no capture time)
 * and so never shows its words. The facts stay, the words do not.
 */
export const HiddenHistoryText = meta.story({
	args: {
		result: {
			...metWithoutSummary,
			summary: null,
			explanation: null,
			evidence: null,
			problems: [],
			currentness: "UNVERIFIABLE",
			unverifiableReason: "RECORD_MISSING",
			capturedAt: null,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Observation text unavailable")).toBeVisible();
		await expect(canvas.getByText(metWithoutSummary.practiceName)).toBeVisible();
		await expect(canvas.getByRole("note")).toHaveTextContent(
			"We cannot verify what this observation was based on.",
		);
	},
});

/**
 * A Not met whose source check refused its text. The server keeps each problem's place and severity
 * and replaces its words with "Evidence hidden": no explanation, no next step, no citation.
 */
export const NotMetEvidenceHidden = meta.story({
	args: {
		result: {
			...detailResult,
			summary: null,
			explanation: null,
			evidence: null,
			example: null,
			feedback: [],
			problems: detailResult.problems.map((problem) => ({
				...problem,
				summary: "Evidence hidden",
				key: null,
				explanation: null,
				citations: [],
				basis: null,
				nextStep: null,
			})),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Observation text unavailable")).toBeVisible();
		const problems = canvas.getByRole("list", { name: "Problems" });
		const items = within(problems).getAllByRole("listitem");
		await expect(items).toHaveLength(detailResult.problems.length);
		for (const item of items) {
			await expect(within(item).getByText("Evidence hidden")).toBeVisible();
		}
		await expect(canvas.queryByText("PracticeCatalogLoader")).toBeNull();
		await expect(canvas.queryByText("Evidence")).toBeNull();
	},
});

/** Opened while its details still load: a placeholder in their shape fills the open row. */
export const LoadingDetail = meta.story({
	args: { result: listedResult(detailResult), details: <ObservationDetailSkeleton /> },
	play: async ({ canvasElement }) => {
		const loading = canvasElement.querySelector("[aria-busy='true']");
		await expect(loading).toHaveAttribute("aria-hidden", "true");
		await expect(loading?.querySelectorAll("[data-slot=skeleton]").length).toBeGreaterThan(3);
	},
});

function LocatorReader({ request }: OwnReaderProps) {
	return <code>{JSON.stringify(request.locator)}</code>;
}
const locatorScope = { workspaceSlug: "sample", reader: "author", Reader: LocatorReader };
export const NoAccess = meta.story({
	args: {
		ownEvidence: true,
		result: {
			...detailResult,
			item: { ...detailResult.item, reference: { availability: "UNAVAILABLE" } },
		},
	},
	decorators: [
		(Story) => (
			<EvidenceReaderContext value={locatorScope}>
				<Story />
			</EvidenceReaderContext>
		),
	],
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(/"piece":/u)).toBeNull();
	},
});
function repeatedQuotes(): ResultDetail {
	const problem = detailResult.problems[0];
	if (!problem) {
		throw new Error("Missing problem");
	}
	const quoted = {
		sourceKind: "scm.pull-request.core",
		hidden: null,
		sourcePath: "HephaestusTest/practice-validation#902",
		path: "inputs/context/metadata.json",
		side: null,
		commit: null,
		startLine: 1,
		endLine: 1,
		quote: "Repeated quote",
		piece: null,
		verification: null,
	};
	const hidden = { ...quoted, quote: null };
	const verified = {
		...quoted,
		verification: { status: "VERIFIED" as const, itemSha256: "a".repeat(64) },
	};
	const question = { openQuestion: "Is the limit documented?", wouldSettleIt: "The design notes." };
	return {
		...detailResult,
		evidence: {
			search: null,
			inapplicability: null,
			citations: [hidden, quoted, verified, quoted],
			openQuestions: [
				{ ...question, citation: null },
				{ ...question, citation: quoted },
			],
		},
		problems: [{ ...problem, citations: [hidden, quoted, verified] }],
		example: { note: "The description names a limit.", citation: quoted },
		feedback: [ownFeedback("on-work")],
	};
}
export const RepeatedQuotes = meta.story({
	args: { ownEvidence: true, result: repeatedQuotes() },
	decorators: [
		(Story) => (
			<EvidenceReaderContext value={locatorScope}>
				<Story />
			</EvidenceReaderContext>
		),
	],
	play: async ({ canvas }) => {
		await expect(canvas.queryByText(JSON.stringify({ piece: "HEADER" }))).toBeNull();
		for (const locator of [
			{ piece: "PROBLEM", problemId: detailResult.problems[0]?.id, index: 1 },
			{ piece: "QUESTION", index: 1 },
			{ piece: "EXAMPLE" },
			{ piece: "CITATION", index: 1 },
			{ piece: "CITATION", index: 3 },
			{ piece: "COMMENT" },
		]) {
			await expect(canvas.getByText(JSON.stringify(locator))).toBeVisible();
		}
	},
});
