import { Link } from "@tanstack/react-router";
import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";

import { CheckRecord } from "./CheckRecord";
import {
	answered,
	CATEGORY,
	DECISION,
	MEASURED,
	MEASUREMENT,
	Person,
	RUBRIC,
	subject,
} from "./fixtures";
import { SubjectChecks } from "./SubjectChecks";

/** A Check names its Finding in a line. The Finding stands in full where the page has its Findings. */
const problem = (
	<p className="text-xs text-muted-foreground">Finding: The description names no issue.</p>
);

const meta = preview.meta({
	component: CheckRecord,
	parameters: { layout: "padded" },
	// A Check stands under what it was asked about.
	decorators: [
		(Story) => (
			<SubjectChecks subject={subject}>
				<Story />
			</SubjectChecks>
		),
	],
	args: {
		question: DECISION.question,
		result: answered("decision", DECISION.options[0]),
	},
});

/** A chosen option needs no Finding, and nothing says so. */
export const DecisionMetWithoutAFinding = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: DECISION.question })).toBeVisible();
		await expect(canvas.getByText("Met")).toBeVisible();
		await expect(canvas.queryByText(/^Expected:/u)).not.toBeInTheDocument();
	},
});

export const DecisionNotMetWithAProblem = meta.story({
	args: {
		result: answered("decision", DECISION.options[1]),
		expectation: "The description names the issue that the change closes.",
		explanation: "The description gives the reason for the change and names no issue.",
		findings: problem,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Not met")).toBeVisible();
		await expect(
			canvas.getByText("Expected: The description names the issue that the change closes."),
		).toBeVisible();
		await expect(canvas.getByText("Finding: The description names no issue.")).toBeVisible();
	},
});

export const RubricLevel = meta.story({
	args: {
		question: RUBRIC.question,
		result: answered("rubric", RUBRIC.options[1]),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Partly clear")).toBeVisible();
	},
});

/** The closed form leads to the opened Check, which has the evidence and how the Check was answered. */
export const WithALinkToTheOpenedCheck = meta.story({
	args: {
		question: RUBRIC.question,
		result: answered("rubric", RUBRIC.options[2]),
		explanation: "The comment names neither the part that is wrong nor another way.",
		detailLink: <Link to="/" />,
	},
	play: async ({ canvas }) => {
		// In a list each link names its own question.
		await expect(
			canvas.getByRole("link", { name: `Open check: ${RUBRIC.question}` }),
		).toBeVisible();
	},
});

export const Category = meta.story({
	args: {
		question: CATEGORY.question,
		result: answered("category", CATEGORY.options[1]),
		explanation: "The description lists three steps that were tried on staging.",
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Manual check")).toBeVisible();
	},
});

export const Measurement = meta.story({
	args: {
		question: MEASUREMENT.question,
		result: MEASURED,
		method: MEASUREMENT.method,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Review threads: 1 of 12")).toBeVisible();
		await expect(canvas.getByText(MEASUREMENT.method)).toBeVisible();
	},
});

/** The question declares one form of the unit, so a value of 1 stands after it. */
export const MeasurementOfOne = meta.story({
	args: {
		question: MEASUREMENT.question,
		result: {
			status: "ANSWERED",
			answer: { form: "measurement", value: 1, unit: MEASUREMENT.unit },
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Review threads: 1")).toBeVisible();
	},
});

export const DoesNotApply = meta.story({
	args: {
		result: { status: "NOT_APPLICABLE" },
		explanation: "This pull request updates a dependency. No issue is expected for it.",
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Does not apply")).toBeVisible();
	},
});

/**
 * The question names a role, and the Check the people in it. A person needs no account here. The
 * subject names them once where all of its questions name the same people.
 */
export const WithTheResponsiblePerson = meta.story({
	args: { responsible: { role: "Author", people: <Person name="Kim Lee" /> } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Author:")).toBeVisible();
		await expect(canvas.getByText("Kim Lee")).toBeVisible();
	},
});

/** Several people share one role, such as the co-authors of a commit. */
export const WithSeveralResponsiblePeople = meta.story({
	args: {
		responsible: {
			role: "Co-author",
			people: (
				<>
					<Person name="Kim Lee" />
					<Person name="Alexandria Konstantinopoulou-Papadimitriou" />
					<Person name="octo-bot" />
				</>
			),
		},
	},
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Co-author:")).toBeVisible();
		await expect(canvas.getByText("octo-bot")).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const CouldNotDetermine = meta.story({
	args: {
		question: RUBRIC.question,
		result: {
			status: "INCONCLUSIVE",
			reason: "NOT_ENOUGH_EVIDENCE",
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Could not determine")).toBeVisible();
		await expect(canvas.getByText("There was not enough evidence to answer.")).toBeVisible();
	},
});

export const LongTextOnPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		question:
			"Does each review comment on a file under server/src/main/java/de/tum/cit/aet/hephaestus/workspace say what to change, why, and which practice of the team it follows?",
		result: answered("rubric", RUBRIC.options[2]),
		explanation:
			"Three of the comments say only “please fix”. The author cannot tell which line is meant, or what a fix would be.",
		findings: problem,
	},
	play: async () => {
		await expectNoPageOverflow();
	},
});
