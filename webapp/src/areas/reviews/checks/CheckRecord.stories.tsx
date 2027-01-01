import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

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
		detail="Link the issue that this change closes, so a reader finds why it was made."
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
		options: DECISION.options,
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
		options: RUBRIC.options,
		ordered: true,
		result: answered("rubric", RUBRIC.options[0]),
		findings: strength,
	},
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "What each answer means" }));
		const levels = await canvas.findAllByRole("listitem");
		await expect(levels[0]).toHaveTextContent("The answer for this work: Clear");
		await expect(canvas.getByText("Strength")).toBeVisible();
	},
});

export const HowItWasAnswered = meta.story({
	args: {
		question: RUBRIC.question,
		options: RUBRIC.options,
		ordered: true,
		result: answered("rubric", RUBRIC.options[2]),
		explanation: "The comment names neither the part that is wrong nor another way.",
		notRead: "2 files of the change, because they are too large.",
		howAnswered: (
			<p>
				Answered by a model. The model’s own estimate: unclear 84%, partly clear 15%, clear 1%.
				Accepted because the estimate is above the limit that was set from judged cases of this
				question.
			</p>
		),
	},
	play: async ({ canvas, userEvent }) => {
		await expect(
			canvas.getByText("Not read: 2 files of the change, because they are too large."),
		).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "How this was answered" }));
		await expect(await canvas.findByText(/The model’s own estimate/u)).toBeVisible();
	},
});

export const Category = meta.story({
	args: {
		question: CATEGORY.question,
		options: CATEGORY.options,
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
		options: undefined,
		result: MEASURED,
		method: MEASUREMENT.method,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("1 of 12 review threads")).toBeVisible();
		await expect(
			canvas.queryByRole("button", { name: "What each answer means" }),
		).not.toBeInTheDocument();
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

export const CouldNotDetermine = meta.story({
	args: {
		question: RUBRIC.question,
		options: RUBRIC.options,
		ordered: true,
		result: {
			status: "INCONCLUSIVE",
			missing: "The review threads of this pull request could not be read.",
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
		options: RUBRIC.options,
		ordered: true,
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
