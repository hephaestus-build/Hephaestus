import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import { CheckRecord } from "@/modules/reviews/checks/CheckRecord";
import { answered, DECISION, RUBRIC } from "@/modules/reviews/checks/fixtures";
import { SubjectChecks } from "@/modules/reviews/checks/SubjectChecks";
import { WorkEvidenceList } from "@/modules/reviews/checks/WorkEvidenceList";
import { DisputeRecord } from "@/modules/reviews/disputes/DisputeRecord";
import { FindingRecord } from "@/modules/reviews/findings/FindingRecord";
import { ReviewChecks } from "./ReviewChecks";

const quoted = (label: string, partType: string, quote: string) => (
	<WorkEvidenceList
		label={label}
		evidence={[
			{ kind: "LOCATION", ofReviewedWork: true, partType, quoteErased: false, open: true, quote },
		]}
	/>
);

const findings = (
	<FindingRecord
		kind="NEGATIVE"
		severity="MINOR"
		headingLevel={3}
		claim="The description names no issue."
		basis="the practice Linked work"
		answers={[{ question: DECISION.question, answer: "Not met" }]}
		evidence={quoted("Evidence", "text", "Speeds up the review path. No issue yet.")}
		action={<DisputeRecord onDispute={fn()} />}
	/>
);

const checks = (
	<>
		<SubjectChecks subject="Description">
			<CheckRecord
				question={DECISION.question}
				result={answered("decision", DECISION.options[1])}
				findings={
					<p className="text-xs text-muted-foreground">Finding: The description names no issue.</p>
				}
				action={<DisputeRecord onDispute={fn()} />}
			/>
		</SubjectChecks>
		<SubjectChecks
			subject="Comment"
			evidence={quoted("Quoted: Comment", "comment", "Please cache this per request.")}
		>
			<CheckRecord
				question={RUBRIC.question}
				result={answered("rubric", RUBRIC.options[0])}
				action={<DisputeRecord onDispute={fn()} />}
			/>
		</SubjectChecks>
	</>
);

/** The sentence stands in for the answers of each question, which `ReviewAnswers` draws. */
const questions = (
	<p className="text-sm text-muted-foreground">
		2 questions. Not checked: 1 comment too large to read.
	</p>
);

const meta = preview.meta({
	component: ReviewChecks,
	parameters: { layout: "padded" },
	args: { openFindingCount: 1, findings, checkCount: 2, questions, checks },
});

/** The result first: the open Finding. Then the questions, and the Checks as its basis. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(
			canvas.getAllByRole("heading", { level: 2 }).map((heading) => heading.textContent),
		).toStrictEqual(["Findings", "Checks"]);
		await expect(canvas.getByText("1 open")).toBeVisible();
		await expect(canvas.queryByText("This review has no open Finding.")).not.toBeInTheDocument();
		await expect(canvas.getByText("2 Checks")).toBeVisible();
		const finding = canvas.getByRole("heading", {
			level: 3,
			name: "The description names no issue.",
		});
		const question = canvas.getByText(/^2 questions\./u);
		const subject = canvas.getByRole("heading", { level: 3, name: "Description" });
		await expect(finding.compareDocumentPosition(question)).toBe(Node.DOCUMENT_POSITION_FOLLOWING);
		await expect(question.compareDocumentPosition(subject)).toBe(Node.DOCUMENT_POSITION_FOLLOWING);
	},
});

/** A review without an open Finding says so, in the place where a Finding would stand. */
export const NoOpenFinding = meta.story({
	args: { openFindingCount: 0, findings: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This review has no open Finding.")).toBeVisible();
		await expect(canvas.queryByText(/open$/u)).not.toBeInTheDocument();
	},
});

/** A review that asked nothing still says what it did not check. */
export const NoCheck = meta.story({
	args: { openFindingCount: 0, findings: undefined, checkCount: 0, checks: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("This review recorded no Check.")).toBeVisible();
		await expect(canvas.getByText(/^2 questions\./u)).toBeVisible();
	},
});

export const OnPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
