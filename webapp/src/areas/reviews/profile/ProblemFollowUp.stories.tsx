import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import type { EvidenceCitation, Problem, ResultDetail, ResultFollowUp } from "@/api/types.gen";
import { InlineLink } from "@/components/ui/inline-link";
import { EvidenceReaderContext } from "@/integrations/citations/readers";
import {
	first,
	second,
	priorId,
	nextId,
	problemId,
	readPair,
	original,
	revision,
} from "@/integrations/citations/reviewed-fixtures";
import { detailResult } from "@/stories/practice-detail-story-mock-data";
import { expectNoPageOverflow } from "@/stories/reflow";
import { precedes } from "@/test/dom";

import { ProblemFollowUp } from "./ProblemFollowUp";
import { ReviewResultDetails, ReviewResultRow } from "./ReviewResultRow";

function codeQuote(piece: typeof first, quote: string): EvidenceCitation {
	return {
		sourceKind: "scm.pull-request.diff",
		hidden: null,
		sourcePath: "harbor/timetable#93",
		path: piece.path,
		side: piece.side,
		commit: piece.version,
		startLine: piece.startLine,
		endLine: piece.endLine,
		quote,
		piece: null,
		verification: null,
	};
}

const problem: Problem = {
	id: problemId,
	resultId: priorId,
	position: 0,
	key: null,
	basis: null,
	severity: "MAJOR",
	summary: "The discount starts at seven passengers.",
	explanation: "The group fare applies to six passengers too.",
	nextStep: "Include six in the comparison.",
	citations: [codeQuote(first, "return size > 6 ? 10 : 0;")],
};
const later: ResultDetail = {
	...detailResult,
	id: nextId,
	reviewId: "c57dbda0-ac8a-41f0-b12a-5528f811a16d",
	item: { id: "93", kind: first.source.kind, reference: first.source },
	practiceSlug: "check-boundaries",
	practiceName: "Check boundary values",
	recordedAt: second.observedAt,
	reviewedHead: second.version,
	itemVersion: second.version,
	outcome: "MET",
	severity: null,
	summary: "The new comparison includes groups of six.",
	problems: [],
	explanation: null,
	feedback: [],
	evidence: {
		citations: [codeQuote(second, "return size >= 6 ? 10 : 0;")],
		openQuestions: [],
		search: null,
		inapplicability: null,
	},
};
const absent = {
	resultId: nextId,
	priorProblemId: problem.id,
	comparison: "ABSENT",
	recordedAt: later.recordedAt,
} as const;
const link = {
	...absent,
	itemVersion: second.version,
	reviewedHead: second.version,
} satisfies ResultFollowUp;
const earlier: ResultDetail = {
	...later,
	id: priorId,
	reviewId: detailResult.reviewId,
	recordedAt: first.observedAt,
	reviewedHead: first.version,
	itemVersion: first.version,
	currentness: "STALE",
	outcome: "NOT_MET",
	summary: "A group of six pays the full fare.",
	problems: [problem],
	severity: problem.severity,
	evidence: null,
	followUps: [link],
};
const open = fn();
const codeReader = readPair(first, second);
const documentReader = readPair(original, revision);

const meta = preview.meta({
	component: ProblemFollowUp,
	parameters: {
		layout: "padded",
		docs: {
			description: {
				component:
					"An author opens an observation with a recorded comparison. The examples supply the two authorized observation reads and the exact evidence responses separately. The later outcome comes from that observation.",
			},
		},
	},
	args: {
		earlier,
		problem,
		later,
		link,
		open: <InlineLink onClick={open}>Open later observation</InlineLink>,
	},
	render: (args) => (
		<EvidenceReaderContext
			value={{
				workspaceSlug: "harbor",
				reader: "lane",
				Reader: args.earlier.item.kind === original.source.kind ? documentReader : codeReader,
			}}
		>
			<div className="mx-auto max-w-3xl rounded-xl border">
				<ReviewResultRow
					result={args.earlier}
					details={
						<ReviewResultDetails
							ownEvidence
							result={args.earlier}
							followUp={(entry) =>
								entry.id === args.link.priorProblemId && (
									<ProblemFollowUp {...args} problem={entry} />
								)
							}
						/>
					}
				/>
			</div>
		</EvidenceReaderContext>
	),
});

/** Only the two reviewed lines appear in the comparison. */
export const GroupFare = meta.story({
	play: async ({ canvas, userEvent }) => {
		const compare = canvas.getByRole("button", { name: "Compare reviewed passages" });
		const suggestion = await canvas.findByText("Original suggestion");
		await expect(precedes(suggestion, compare)).toBe(true);
		await userEvent.click(compare);
		await expect(await canvas.findByText("src/fares.ts:43")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Open later observation" }));
		await expect(open).toHaveBeenCalledOnce();
	},
});

function instruction(quote: string): EvidenceCitation {
	return {
		sourceKind: "docs.document.core",
		hidden: null,
		sourcePath: "Overnight service",
		path: null,
		side: null,
		commit: null,
		startLine: null,
		endLine: null,
		quote,
		piece: null,
		verification: null,
	};
}
const item = { id: "142", kind: original.source.kind, reference: original.source };
const docLink = { ...absent, itemVersion: revision.version } satisfies ResultFollowUp;
const docProblem = {
	...problem,
	summary: "The sign instructions give a date for departure only.",
	explanation: "An overnight trip ends on a different day.",
	nextStep: "Show the date beside the arrival time too.",
	citations: [instruction(original.quote)],
};
const practice = {
	practiceSlug: "overnight-dates",
	practiceName: "Show both dates on overnight trips",
	item,
	reviewedHead: null,
};
export const OvernightTrip = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	args: {
		earlier: {
			...earlier,
			...practice,
			itemVersion: original.version,
			summary: "The arrival date is missing from the sign instructions.",
			problems: [docProblem],
			followUps: [docLink],
		},
		problem: docProblem,
		link: docLink,
		later: {
			...later,
			...practice,
			itemVersion: revision.version,
			summary: "The new instructions put a date beside the arrival time.",
			evidence: {
				citations: [instruction(revision.quote)],
				openQuestions: [],
				search: null,
				inapplicability: null,
			},
		},
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Compare reviewed passages" }));
		await expect(await canvas.findByText(revision.quote)).toBeVisible();
		await expectNoPageOverflow();
	},
});

const otherProblem = {
	...problem,
	id: "a5fb63f6-3dd7-4e8c-a3a1-f9e2ecbbbe34",
	resultId: nextId,
	summary: "The discount also applies above the maximum group size.",
	explanation: "Groups above twenty passengers need a separate fare.",
	nextStep: "Limit the discount to groups of six to twenty passengers.",
	citations: [codeQuote(second, "return size >= 6 ? 10 : 0;")],
};

/** The lower limit is now inclusive. A different problem keeps the practice at Not met. */
export const DifferentProblem = meta.story({
	args: {
		later: {
			...later,
			outcome: "NOT_MET",
			severity: "MAJOR",
			summary: "Groups larger than twenty still get the discount.",
			problems: [otherProblem],
			evidence: null,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This review did not report the same problem.")).toBeVisible();
		await expect(
			canvas.getByText("Groups larger than twenty still get the discount."),
		).toBeVisible();
		await expect(canvas.queryByText("Met")).toBeNull();
		await expect(canvas.queryByRole("button", { name: "Compare reviewed passages" })).toBeNull();
	},
});

const changedVersion = "05a154a3d4b8c5c4840be795c94f08ad7b28d1c5";
const changedProblem = {
	...problem,
	id: "b49c743e-adc4-48e8-9471-76b62002ff63",
	resultId: nextId,
	summary: "The group fare now starts at eight.",
	citations: [
		{ ...codeQuote(second, "return size > 7 ? 10 : 0;"), commit: changedVersion, quote: null },
	],
	nextStep: "Include six in the comparison.",
	explanation: "The group fare applies at six passengers.",
};
const changedLink = {
	...link,
	itemVersion: changedVersion,
	reviewedHead: changedVersion,
	problemId: changedProblem.id,
	comparison: "UPDATED" as const,
};
export const StillNotMet = meta.story({
	args: {
		earlier: { ...earlier, followUps: [changedLink] },
		link: changedLink,
		later: {
			...later,
			outcome: "NOT_MET",
			severity: "MAJOR",
			itemVersion: changedVersion,
			reviewedHead: changedVersion,
			currentness: "STALE",
			summary: "Groups of six and seven pay the full fare.",
			problems: [changedProblem],
			evidence: null,
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(changedProblem.summary)).toBeVisible();
		await expect(
			canvas.getByText("This review reported the problem with different details."),
		).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Compare reviewed passages" })).toBeNull();
	},
});

/** A successful read of a different version cannot fill the link. */
export const MismatchedObservation = meta.story({
	args: { later: { ...later, itemVersion: changedVersion, summary: "This is another version." } },
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("This is another version.")).toBeNull();
		await expect(canvas.queryByRole("button", { name: "Open later observation" })).toBeNull();
	},
});
