import { Link } from "@tanstack/react-router";
import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { FeedbackResponseForm } from "@/components/practice-vocabulary/FeedbackResponseForm";
import { expectNoPageOverflow } from "@/stories/reflow";

import { CheckRecord } from "./CheckRecord";
import { Disagreement } from "./Disagreement";
import { FindingRecord } from "./FindingRecord";
import {
	answered,
	CATEGORY,
	commentEvidence,
	DECISION,
	descriptionEvidence,
	MEASURED,
	MEASUREMENT,
	Person,
	RUBRIC,
	subject,
	time,
} from "./fixtures";

const strength = (
	<FindingRecord
		kind="STRENGTH"
		headingLevel={5}
		claim="Your comment on the cache names the change and the reason for it."
		basis="the practice Clear review comments"
		checks={1}
		quotes={1}
		evidence={commentEvidence}
	/>
);

const problem = (
	<FindingRecord
		kind="PROBLEM"
		severity="MINOR"
		headingLevel={5}
		claim="The description names no issue."
		basis="the practice Linked work"
		checks={1}
		quotes={1}
		evidence={descriptionEvidence}
	/>
);

const meta = preview.meta({
	component: CheckRecord,
	parameters: { layout: "padded" },
	args: {
		subject,
		time,
		question: DECISION.question,
		result: answered("decision", DECISION.options[0]),
	},
});

export const DecisionMetWithoutAFinding = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: DECISION.question })).toBeVisible();
		await expect(canvas.getByText("Met")).toBeVisible();
		await expect(canvas.getByText("No Finding. This answer still counts.")).toBeVisible();
	},
});

export const DecisionNotMetWithAProblem = meta.story({
	args: {
		result: answered("decision", DECISION.options[1]),
		explanation: "The description gives the reason for the change and names no issue.",
		findings: problem,
		disagreement: <Disagreement onDisagree={fn()} />,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Not met")).toBeVisible();
		await expect(
			canvas.getByRole("heading", { name: "The description names no issue." }),
		).toBeVisible();
		await expect(canvas.getByRole("button", { name: "I disagree" })).toBeVisible();
	},
});

export const RubricLevelWithAStrength = meta.story({
	args: {
		question: RUBRIC.question,
		result: answered("rubric", RUBRIC.options[0]),
		findings: strength,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Clear")).toBeVisible();
		await expect(canvas.getByText("Strength")).toBeVisible();
	},
});

/** The closed form leads to the opened Check, which has the evidence and how the Check was answered. */
export const WithALinkToTheOpenedCheck = meta.story({
	args: {
		question: RUBRIC.question,
		result: answered("rubric", RUBRIC.options[2]),
		explanation: "The comment names neither the part that is wrong nor another way.",
		detailLink: <Link to="/" />,
		disagreement: <Disagreement onDisagree={fn()} />,
	},
	play: async ({ canvas }) => {
		// In a list each link names its own question.
		const link = canvas.getByRole("link", { name: `Open check: ${RUBRIC.question}` });
		const disagree = canvas.getByRole("button", { name: "I disagree" });
		await expect(link.getBoundingClientRect().top).toBeLessThan(
			disagree.getBoundingClientRect().bottom,
		);
	},
});

/** An open disagreement takes the whole line, and the link stands under it. */
export const WithAnOpenDisagreementAndTheLink = meta.story({
	args: {
		detailLink: <Link to="/" />,
		disagreement: (
			<Disagreement state="OPEN" note="The description does link the issue, in the last line." />
		),
	},
	play: async ({ canvas }) => {
		const card = canvas.getByText("Disagreement").closest("div")?.parentElement;
		const link = canvas.getByRole("link", { name: /^Open check/u });
		const record = canvas.getByRole("article");
		await expect(card?.getBoundingClientRect().width).toBeGreaterThan(
			record.getBoundingClientRect().width * 0.9,
		);
		await expect(link.getBoundingClientRect().top).toBeGreaterThanOrEqual(
			card?.getBoundingClientRect().bottom ?? Infinity,
		);
	},
});

/** The form takes the whole line too. */
export const WithTheDisagreementFormAndTheLink = meta.story({
	args: {
		detailLink: <Link to="/" />,
		disagreement: (
			<Disagreement>
				<FeedbackResponseForm
					name="Disagree with this Check"
					label="What is not right?"
					placeholder="Say what the Check missed or got wrong"
					submitLabel="Send"
					adminsCanRead={false}
					onSave={fn()}
					onCancel={fn()}
				/>
			</Disagreement>
		),
	},
	play: async ({ canvas }) => {
		const form = canvas.getByRole("form", { name: "Disagree with this Check" });
		const record = canvas.getByRole("article");
		await expect(form.getBoundingClientRect().width).toBeGreaterThan(
			record.getBoundingClientRect().width * 0.9,
		);
		await expect(
			canvas.getByRole("link", { name: /^Open check/u }).getBoundingClientRect().top,
		).toBeGreaterThanOrEqual(form.getBoundingClientRect().bottom);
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
		// A measurement counts in no standing, so nothing says that it counts.
		await expect(canvas.queryByText(/No Finding\./u)).not.toBeInTheDocument();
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
		await expect(canvas.queryByText(/No Finding\./u)).not.toBeInTheDocument();
	},
});

/** The question names a role, and the Check the people in it. A person needs no account here. */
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
		await expect(canvas.queryByText(/No Finding\./u)).not.toBeInTheDocument();
	},
});

export const CorrectedAfterADisagreement = meta.story({
	args: {
		disagreement: (
			<Disagreement
				state="CORRECTED"
				note="The description does link the issue, in the last line."
				decision="The link was in the last line. The answer is now Met."
			/>
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Corrected")).toBeVisible();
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
		findings: strength,
		disagreement: <Disagreement onDisagree={fn()} />,
	},
	play: async () => {
		await expectNoPageOverflow();
	},
});
