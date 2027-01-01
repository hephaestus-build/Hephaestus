import { expect, fn, within } from "storybook/test";
import preview from "#.storybook/preview";

import type { EvidencePiece } from "@/api/types.gen";
import { board, conversation, header, messages, passage } from "@/integrations/citations/fixtures";
import { opened, recordedLink } from "@/stories/recorded-link";
import { expectNoPageOverflow } from "@/stories/reflow";

import {
	bareComment,
	declinedRequest,
	doesNotApply,
	issueNamed,
	looksDisagree,
	noAnswer,
	notSureEnough,
	oneOpenThread,
	refused,
	unclearComment,
	untestedLinesOfFile,
} from "./check-fixtures";
import { CheckDetail } from "./CheckDetail";
import { merge, reviewComments } from "./picture-fixtures";

const ready = (piece: EvidencePiece) => ({ status: "ready", piece }) as const;

const meta = preview.meta({
	component: CheckDetail,
	parameters: { layout: "padded" },
	args: {
		check: unclearComment,
		workflow: reviewComments,
		evidence: [ready(bareComment)],
		workflowLink: recordedLink("workflow:review-comments"),
		findingLink: ({ id }) => recordedLink(`finding:${id}`),
	},
	render: (args) => (
		<div className="mx-auto max-w-2xl">
			<CheckDetail {...args} />
		</div>
	),
});

/** A rubric that a model answered. The second look tried to refute the answer and gave the same one. */
export const Rubric = meta.story({
	play: async ({ canvas, userEvent }) => {
		opened.mockClear();
		const parts = within(canvas.getByRole("list", { name: "This Check" }));
		const titles = parts.getAllByRole("heading", { level: 3 });
		await expect(titles.map((title) => title.textContent)).toEqual([
			"Answer",
			"Findings",
			"Evidence",
			"Not read",
			"How this was answered",
		]);
		// The answer stands among its alternatives, and a word marks it.
		const answers = within(canvas.getByRole("list", { name: "What each answer means" }));
		await expect(answers.getAllByRole("listitem")).toHaveLength(3);
		const given = answers.getByText("The answer").closest("li");
		await expect(given).toHaveTextContent("Unclear: It names no change and gives no reason.");
		// The evidence is the comment on its line, in the look of its tool.
		await expect(await canvas.findByText("Fix this.", {}, { timeout: 5000 })).toBeVisible();
		canvas.getByText("Everything that this Check asks for was read.");
		canvas.getByText("First look");
		canvas.getByText("Second look");
		const estimate = within(canvas.getByRole("list", { name: "The model’s own estimate" }));
		await expect(estimate.getAllByRole("listitem")[2]).toHaveTextContent("88% Unclear");
		canvas.getByText("The step read: the comment, its thread and the lines that it points to.");
		canvas.getByText("A second look tried to refute the answer and gave the same answer.");
		await userEvent.click(canvas.getByRole("button", { name: "Review comments" }));
		await expect(opened).toHaveBeenLastCalledWith("workflow:review-comments");
	},
});

/** Two looks gave different answers. Both stay visible, and the Check has no answer. */
export const LooksDisagree = meta.story({
	args: { check: looksDisagree },
	play: async ({ canvas }) => {
		canvas.getByText("Could not determine");
		canvas.getByText(
			"Two looks gave different answers, so there is no answer. This says nothing about the reviewed work.",
		);
		await expect(canvas.queryByText("The answer")).toBeNull();
		const how = canvas.getByRole("heading", { name: "How this was answered" }).closest("section");
		await expect(how).toHaveTextContent(/First look.*Answered: .*Unclear/u);
		await expect(how).toHaveTextContent(/Second look.*Answered: .*Partly clear/u);
		await expect(how).not.toHaveTextContent(/second look tried to refute/u);
	},
});

/** The model answered, and the answer was not sure enough to stand. Its estimate stays visible. */
export const NotSureEnough = meta.story({
	args: { check: notSureEnough },
	play: async ({ canvas }) => {
		canvas.getByText(/^The answer was not sure enough to stand\./u);
		await expect(canvas.queryByText("The answer")).toBeNull();
		const estimate = within(canvas.getByRole("list", { name: "The model’s own estimate" }));
		await expect(estimate.getAllByRole("listitem")[1]).toHaveTextContent("52% Partly clear");
		await expect(canvas.queryByText("No second look was asked for this answer.")).toBeNull();
	},
});

/** The model declined to answer. That says nothing about the work. */
export const Refused = meta.story({
	args: { check: refused },
	play: async ({ canvas }) => {
		canvas.getByText(/^The model declined to answer\./u);
		canvas.getByText("Declined to answer.");
		await expect(canvas.queryByText("The answer")).toBeNull();
	},
});

/** A category whose answer reads as a strength, with the review thread as its evidence. */
export const Category = meta.story({
	args: { check: declinedRequest, evidence: [ready(conversation)] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The answer").closest("li")).toHaveTextContent(
			"Declined with a reason: The author answers why the change is not made.Reads as a strength",
		);
		canvas.getByText("No second look was asked for this answer.");
		await expect(
			await canvas.findByText(/those times can match at a short stop/u, {}, { timeout: 5000 }),
		).toBeVisible();
	},
});

/** A decision that a rule takes. The stored details of the pull request are its evidence. */
export const Decision = meta.story({
	args: { check: issueNamed, workflow: merge, evidence: [ready(header)] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("The answer").closest("li")).toHaveTextContent("Met");
		canvas.getByText("What the rule stated");
		canvas.getByText("A rule answered from facts of the work.");
		await expect(canvas.queryByText(/A model can be wrong/u)).toBeNull();
	},
});

/** A measurement: a number with its unit and how it was counted, and no list of answers. */
export const Measurement = meta.story({
	args: { check: oneOpenThread, workflow: merge, evidence: [ready(conversation)] },
	play: async ({ canvas }) => {
		// The accepted answer, and the same number as the rule returned it.
		await expect(canvas.getAllByText("1 of 12 threads")).toHaveLength(2);
		canvas.getByText(/Counted from the review threads/u);
		await expect(canvas.queryByRole("list", { name: "What each answer means" })).toBeNull();
	},
});

/** A tool returned the number. The question names nobody whom the work expects it of. */
export const ToolMeasurement = meta.story({
	args: { check: untestedLinesOfFile, workflow: merge, evidence: [] },
	play: async ({ canvas }) => {
		await expect(canvas.getAllByText("6 of 48 lines")).toHaveLength(2);
		canvas.getByText("The tool coverage answered.");
		await expect(canvas.queryByText("Expected of")).toBeNull();
	},
});

/** Something required was not read. The Check has no answer, and that says nothing about the work. */
export const NoAnswer = meta.story({
	args: { check: noAnswer, evidence: [] },
	play: async ({ canvas }) => {
		canvas.getByText("Could not determine");
		canvas.getByText(/This says nothing about the reviewed work\./u);
		await expect(canvas.queryByText("The answer")).toBeNull();
		// No rule, tool or model ran, so the reason stands under no name.
		canvas.getByText("Not read to the end: the commits.");
		await expect(canvas.queryByText("What the model stated")).toBeNull();
		canvas.getByText("No passage is cited.");
		await expect(canvas.getByText("Commits").closest("li")).toHaveTextContent(
			"Commits: GitHub did not answer in time.",
		);
		canvas.getByText(/^There was not enough evidence to answer\./u);
		canvas.getByText("No rule, tool or model gave an answer.");
	},
});

/** The question does not apply to this comment. No option is the answer. */
export const DoesNotApply = meta.story({
	args: { check: doesNotApply, evidence: [] },
	play: async ({ canvas }) => {
		canvas.getByText("Does not apply");
		await expect(canvas.queryByText("The answer")).toBeNull();
		canvas.getByText("Said that the question does not apply.");
	},
});

/** The reader may not open one cited place. One sentence stands in its place. */
export const EvidenceNotOpen = meta.story({
	args: {
		evidence: [ready(bareComment), ready({ kind: "UNAVAILABLE" })],
	},
	play: async ({ canvas }) => {
		const places = within(canvas.getByRole("list", { name: "Cited places" }));
		await expect(
			await places.findByText("This evidence isn’t available.", {}, { timeout: 5000 }),
		).toBeVisible();
		await expect(await places.findByText("Fix this.", {}, { timeout: 5000 })).toBeVisible();
	},
});

/** The evidence of a message, a document and a board, each in the look of its tool. */
export const EvidenceOfOtherTools = meta.story({
	args: {
		check: { ...declinedRequest, subject: "the request in #station-displays" },
		evidence: [ready(messages), ready(passage), ready(board)],
	},
	play: async ({ canvas }) => {
		const places = within(canvas.getByRole("list", { name: "Cited places" }));
		await expect(
			await places.findByText(/I can reproduce it on the eastbound route/u, {}, { timeout: 5000 }),
		).toBeVisible();
		await expect(
			await places.findByText("Show the date when the train crosses midnight."),
		).toBeVisible();
		await expect(await places.findAllByText("Arrive 00:04 on Saturday")).not.toHaveLength(0);
	},
});

export const EvidenceLoading = meta.story({
	args: { evidence: [{ status: "loading" }] },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Loading evidence…")).toHaveAttribute("role", "status");
	},
});

export const EvidenceFailed = meta.story({
	args: {
		evidence: [{ status: "error", error: { status: 503 }, pending: false, onRetry: fn() }],
	},
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(await canvas.findByRole("button", { name: /^Retry/u }));
		const [state] = args.evidence;
		await expect(state?.status === "error" && state.onRetry).toHaveBeenCalledTimes(1);
	},
});

const disagreement = { onDisagree: fn(), onTakeBack: fn() };

/** The reader disagrees and says why. Cancel keeps the answer as it was. */
export const Disagree = meta.story({
	args: { disagreement },
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "I disagree" }));
		await userEvent.click(canvas.getByRole("button", { name: "Cancel" }));
		await userEvent.click(canvas.getByRole("button", { name: "I disagree" }));
		canvas.getByText("Everyone who can read this work can read what you write here.");
		await expect(canvas.queryByText("Your workspace admins can read this.")).toBeNull();
		await userEvent.type(
			canvas.getByRole("textbox", { name: "Why do you disagree?" }),
			"The thread above says what is wrong.",
		);
		await userEvent.click(canvas.getByRole("button", { name: "Save disagreement" }));
		await expect(args.disagreement?.onDisagree).toHaveBeenCalledTimes(1);
		await expect(args.disagreement?.onDisagree).toHaveBeenLastCalledWith(
			"The thread above says what is wrong.",
		);
	},
});

/** A disagreement that stands, with its note. The reader can take it back. */
export const Disagreed = meta.story({
	args: {
		disagreement: {
			...disagreement,
			standing: { note: "The thread above says what is wrong." },
		},
	},
	play: async ({ canvas, userEvent, args }) => {
		canvas.getByText("You disagree with this answer.");
		await expect(canvas.queryByRole("button", { name: "I disagree" })).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Take back" }));
		await expect(args.disagreement?.onTakeBack).toHaveBeenCalledTimes(1);
	},
});

export const Phone = meta.story({
	args: { disagreement },
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Fix this.", {}, { timeout: 5000 })).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({
	args: { disagreement },
	globals: { theme: "dark" },
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Fix this.", {}, { timeout: 5000 })).toBeVisible();
	},
});
