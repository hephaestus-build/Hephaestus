import { expect, userEvent, within } from "storybook/test";
import preview from "#.storybook/preview";

import {
	competencies,
	competenciesOfEveryone,
	ExampleChecks,
	exampleFindings,
	forEveryone,
	noFindings,
	oneConcern,
	packagingQuestions,
	storyReader,
} from "./competency-examples";
import { EntryEvidence, entryEvidenceParts } from "./EntryEvidence";
import { storyLink } from "./learning-examples";

const ownCard = { feedback: { open: 1, link: storyLink("from-hephaestus") } };
// A type without the field hides the link to the cards that the object still carries.
const hidesTheLink: object = ownCard;

const meta = preview.meta({
	component: EntryEvidence,
	parameters: { layout: "padded" },
	args: {
		reader: storyReader,
		scope: "me",
		questions: packagingQuestions,
		outcomes: competencies[0]?.outcomes,
		renderChecks: (key) => <ExampleChecks questionKey={key} />,
		findings: exampleFindings,
	},
	argTypes: { renderChecks: { control: false } },
	// The level of an entry places the parts. Here they stand one under the other.
	render: (args) => {
		const { outcomes, evidence } = entryEvidenceParts(args, storyLink);
		return (
			<div className="flex flex-col gap-6">
				{evidence.counts}
				{outcomes}
				{evidence.body()}
			</div>
		);
	},
});

/** The reader's own work: the counts, the learning outcomes, the questions and the Findings. */
export const Default = meta.story({
	play: async ({ canvas }) => {
		// The ring counts the questions. The competency itself has no status.
		await expect(canvas.getByText("5 questions")).toBeVisible();
		const [all] = canvas.getAllByRole("list", { name: "Questions by status" });
		await expect(
			within(all ?? document.body)
				.getAllByRole("listitem")
				.map((item) => item.textContent),
		).toStrictEqual(["1Needs attention", "1Mixed", "2Going well", "1Not enough yet"]);
		await expect(
			within(canvas.getByRole("list", { name: "Learning outcomes" })).getByRole("link", {
				name: /^I can explain what changed/u,
			}),
		).toHaveAttribute("href", "#explain-the-change");
		await expect(canvas.getByRole("heading", { name: "Findings (2)" })).toBeVisible();
	},
});

/** A question unfolds to its Checks in place. */
export const QuestionUnfolded = meta.story({
	play: async ({ canvas }) => {
		await userEvent.click(canvas.getByRole("button", { name: /keep to one concern/u }));
		await expect(await canvas.findByRole("list", { name: "Checks: one-concern" })).toBeVisible();
	},
});

/** On the Profile, one line leads to the reader's open feedback cards about it. */
export const WithAnOpenFeedbackCard = meta.story({
	args: { questions: [oneConcern], outcomes: undefined, ...ownCard },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("link", { name: "1 open feedback card" })).toHaveAttribute(
			"href",
			"#from-hephaestus",
		);
		// One question is its own summary: no ring repeats its row.
		await expect(canvas.queryByRole("list", { name: "Questions by status" })).toBeNull();
	},
});

/** Everyone in the workspace: counts of Checks, no ring and never a status. */
export const Everyone = meta.story({
	args: {
		scope: "everyone",
		questions: forEveryone(packagingQuestions),
		outcomes: competenciesOfEveryone[0]?.outcomes,
	},
	play: async ({ canvas }) => {
		await expect(
			within(canvas.getByRole("button", { name: /keep to one concern/u })).getByText("72 Checks"),
		).toBeVisible();
		await expect(canvas.queryByRole("list", { name: "Questions by status" })).toBeNull();
		await expect(canvas.queryByText("Going well")).toBeNull();
	},
});

/**
 * Data of everyone that carries a link to feedback cards against its type. The scope decides, so
 * the view of everyone shows no such link.
 */
export const EveryoneIgnoresFeedbackInTheData = meta.story({
	args: {
		...hidesTheLink,
		scope: "everyone",
		questions: forEveryone([oneConcern]),
		outcomes: undefined,
	},
	play: async ({ args, canvas }) => {
		await expect(args).toHaveProperty("feedback.open", 1);
		await expect(canvas.getByText("72 Checks")).toBeVisible();
		await expect(canvas.queryByRole("link", { name: /feedback card/u })).toBeNull();
	},
});

/** A question that comes twice counts once, in the heading of the counts and in the list. */
export const AQuestionGivenTwice = meta.story({
	args: { questions: [...packagingQuestions, oneConcern] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("5 questions")).toBeVisible();
		await expect(canvas.getAllByRole("button", { name: /keep to one concern/u })).toHaveLength(1);
	},
});

/** No review has asked about it yet, as with a competency that people assess themselves. */
export const NothingYet = meta.story({
	args: { questions: [], outcomes: undefined, findings: noFindings },
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("A question shows here after a review asks it about your work."),
		).toBeVisible();
		await expect(canvas.getByText("No Findings yet.")).toBeVisible();
		// Nothing to count, so no ring.
		await expect(canvas.queryByText("0 questions")).toBeNull();
	},
});
