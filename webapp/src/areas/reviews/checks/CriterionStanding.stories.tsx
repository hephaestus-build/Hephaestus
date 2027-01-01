import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import { CheckRecord } from "./CheckRecord";
import { CriterionStanding } from "./CriterionStanding";
import { FindingRecord } from "./FindingRecord";
import {
	answered,
	CATEGORY,
	COMMENT,
	commentEvidence,
	DECISION,
	PULL_REQUEST,
	RUBRIC,
	subject,
	time,
} from "./fixtures";
import { SubjectChecks } from "./SubjectChecks";

const [clear, partlyClear, unclear] = RUBRIC.options;

const meta = preview.meta({
	component: CriterionStanding,
	parameters: { layout: "padded" },
	args: {
		question: RUBRIC.question,
		standing: "STRENGTH",
		answers: [
			{ ...clear, count: 9 },
			{ ...partlyClear, count: 3 },
			{ ...unclear, count: 2 },
		],
		coverage: { eligible: 18, examined: 14, doesNotApply: 2, couldNotDetermine: 0 },
		subject: COMMENT,
		period: "October to December",
	},
});

export const Rubric = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: RUBRIC.question, level: 3 })).toBeVisible();
		const answers = canvas.getByRole("list", { name: `Answers: ${RUBRIC.question}` });
		await expect(answers).toHaveTextContent("9 Clear");
		await expect(answers).toHaveTextContent("3 Partly clear");
		await expect(answers).toHaveTextContent("2 Unclear");
		await expect(
			canvas.getByText("14 of 18 comments examined · 2 did not apply · October to December"),
		).toBeVisible();
		await expect(canvas.getByText("Going well")).toBeVisible();
	},
});

export const NoReadingHasMoreThanHalf = meta.story({
	args: {
		standing: undefined,
		answers: [
			{ ...clear, count: 5 },
			{ ...partlyClear, count: 5 },
			{ ...unclear, count: 4 },
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list", { name: /^Answers: /u })).toHaveTextContent("5 Clear");
		await expect(canvas.queryByText("Going well")).not.toBeInTheDocument();
		await expect(canvas.queryByText("Mixed feedback")).not.toBeInTheDocument();
	},
});

export const Decision = meta.story({
	args: {
		question: DECISION.question,
		standing: "STRENGTH",
		answers: [
			{ ...DECISION.options[0], count: 11 },
			{ ...DECISION.options[1], count: 1 },
		],
		coverage: { eligible: 14, examined: 12, doesNotApply: 2, couldNotDetermine: 1 },
		subject: PULL_REQUEST,
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText(
				"12 of 14 pull requests examined · 2 did not apply · 1 could not be determined · October to December",
			),
		).toBeVisible();
	},
});

export const CategoryHasNoStanding = meta.story({
	args: {
		question: CATEGORY.question,
		standing: undefined,
		answers: [
			{ ...CATEGORY.options[0], count: 7 },
			{ ...CATEGORY.options[1], count: 4 },
			{ ...CATEGORY.options[2], count: 1 },
		],
		coverage: { eligible: 12, examined: 12, doesNotApply: 0, couldNotDetermine: 0 },
		subject: PULL_REQUEST,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list", { name: /^Answers: /u })).toHaveTextContent(
			"7 Automated test",
		);
		await expect(canvas.queryByText("Going well")).not.toBeInTheDocument();
	},
});

export const ManyCategories = meta.story({
	args: {
		question: "What kind of change is this pull request?",
		standing: undefined,
		answers: ["Feature", "Fix", "Refactoring", "Documentation", "Test", "Dependency", "Build"].map(
			(label, index) => ({ key: label, label, count: 7 - index }),
		),
		coverage: { eligible: 28, examined: 28, doesNotApply: 0, couldNotDetermine: 0 },
		subject: PULL_REQUEST,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("list", { name: /^Answers: /u }).children).toHaveLength(7);
	},
});

export const NoAnswerInThePeriod = meta.story({
	args: {
		standing: "NOT_OBSERVED",
		answers: RUBRIC.options.map((option) => ({ ...option, count: 0 })),
		coverage: { eligible: 3, examined: 0, doesNotApply: 2, couldNotDetermine: 1 },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("No answer in this period.")).toBeVisible();
		await expect(
			canvas.getByText(
				"0 of 3 comments examined · 2 did not apply · 1 could not be determined · October to December",
			),
		).toBeVisible();
	},
});

export const WithTheChecksBehindIt = meta.story({
	args: {
		children: (
			<div className="flex flex-col gap-3">
				<SubjectChecks subject={subject} headingLevel={4}>
					<CheckRecord
						headingLevel={5}
						time={time}
						question={RUBRIC.question}
						result={answered("rubric", clear)}
						findings={
							<FindingRecord
								kind="POSITIVE"
								headingLevel={5}
								claim="Your comment on the cache names the change and the reason for it."
								basis="the practice Clear review comments"
								answers={[{ question: RUBRIC.question, answer: clear.label }]}
								evidence={commentEvidence}
							/>
						}
					/>
				</SubjectChecks>
				<SubjectChecks subject={subject} headingLevel={4}>
					<CheckRecord
						headingLevel={5}
						time={time}
						question={RUBRIC.question}
						result={answered("rubric", partlyClear)}
					/>
				</SubjectChecks>
			</div>
		),
	},
	play: async ({ canvas }) => {
		// Two pieces of work, and the Finding of the first.
		await expect(canvas.getAllByRole("article")).toHaveLength(3);
		await expect(
			canvas.getByText("Partly clear", { selector: "[data-slot=badge] *" }),
		).toBeVisible();
	},
});

export const LongTextOnPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		question:
			"How clear is each review comment on files of the workspace module and of the practice review pipeline about what to change, why to change it, and which practice of the team the change follows?",
		coverage: { eligible: 1180, examined: 60, doesNotApply: 12, couldNotDetermine: 3 },
	},
	play: async () => {
		await expectNoPageOverflow();
	},
});
