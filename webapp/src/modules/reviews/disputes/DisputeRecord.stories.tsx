import { Link } from "@tanstack/react-router";
import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import { FeedbackResponseForm } from "@/domain/feedback/FeedbackResponseForm";
import { WORK_READERS_SEE_REASON } from "@/domain/reviews/dispute-readers";
import { ReviewDayTime } from "@/domain/reviews/ReviewDayTime";
import { daysBefore } from "@/stories/story-clock";

import { CheckRecord } from "@/modules/reviews/checks/CheckRecord";
import {
	answered,
	commentEvidence,
	DECISION,
	RUBRIC,
	subject,
} from "@/modules/reviews/checks/fixtures";
import { SubjectChecks } from "@/modules/reviews/checks/SubjectChecks";
import { FindingRecord } from "@/modules/reviews/findings/FindingRecord";
import { DisputeRecord } from "./DisputeRecord";

const NOTE = "The description does link the issue, in the last line: “Closes #1402”.";

const disputeForm = (
	<FeedbackResponseForm
		name="Dispute this Check"
		label="What is not right?"
		placeholder="Say what the Check missed or got wrong"
		submitLabel="Send"
		readers={WORK_READERS_SEE_REASON}
		onSave={fn()}
		onCancel={fn()}
	/>
);

const meta = preview.meta({
	component: DisputeRecord,
	parameters: { layout: "padded" },
	args: { onDispute: fn() },
});

export const NotYet = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Dispute" }));
		await expect(args.onDispute).toHaveBeenCalledOnce();
	},
});

export const Writing = meta.story({
	args: {
		children: disputeForm,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("form", { name: "Dispute this Check" })).toBeVisible();
		await expect(canvas.getByText(WORK_READERS_SEE_REASON)).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Dispute" })).not.toBeInTheDocument();
	},
});

export const Open = meta.story({
	args: {
		state: "OPEN",
		note: NOTE,
		time: <ReviewDayTime at={daysBefore(1)} />,
		onWithdraw: fn(),
	},
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText("Open")).toBeVisible();
		await expect(canvas.getByText(/Until then, the record counts as before/u)).toBeVisible();
		await expect(canvas.getByText("You wrote:")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Dispute" })).not.toBeInTheDocument();
		await userEvent.click(canvas.getByRole("button", { name: "Take back" }));
		await expect(args.onWithdraw).toHaveBeenCalledOnce();
	},
});

/** "That was not my task": the person says that the Check names the wrong person. */
export const AboutThePerson = meta.story({
	args: {
		state: "OPEN",
		about: "PERSON",
		note: "I only rebased this pull request. The change is Ada’s.",
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("You disputed who is named:")).toBeVisible();
	},
});

export const ByAnotherPerson = meta.story({
	args: { state: "OPEN", author: "Ada Lovelace", note: NOTE, onDispute: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Ada Lovelace wrote:")).toBeVisible();
	},
});

/** A person can dispute without a reason. */
export const WithoutReason = meta.story({
	args: { state: "OPEN", author: "Ada Lovelace", about: "ANSWER", onDispute: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Ada Lovelace disputed the answer.")).toBeVisible();
		await expect(canvas.queryByRole("button")).not.toBeInTheDocument();
	},
});

export const Corrected = meta.story({
	args: {
		state: "CORRECTED",
		note: NOTE,
		decision: "The link was in the last line. The answer is now Met.",
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Corrected")).toBeVisible();
		await expect(canvas.getByText(/The answer is now Met/u)).toBeVisible();
	},
});

export const Withdrawn = meta.story({
	args: { state: "WITHDRAWN", note: NOTE },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Withdrawn")).toBeVisible();
	},
});

export const Stands = meta.story({
	args: {
		state: "STANDS",
		note: NOTE,
		decision:
			"“Closes #1402” is in a comment, not in the description. The practice asks for it there.",
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Stands")).toBeVisible();
	},
});

export const QuestionWasUnclear = meta.story({
	args: {
		state: "CRITERION_UNCLEAR",
		note: NOTE,
		decision: "The practice does not say whether a comment counts as the description.",
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Question was unclear")).toBeVisible();
	},
});

export const LongNoteOnPhone = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: {
		state: "OPEN",
		note: `${NOTE} I added it after the first review and before the second one, so the second review should have seen it. The first review was right at its time.`,
		time: <ReviewDayTime at={daysBefore(1)} />,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/The first review was right at its time/u)).toBeVisible();
	},
});

/** The action stands beside the answer. The question tells this "Dispute" from the next one. */
export const InACheck = meta.story({
	args: { describedBy: "check-question" },
	render: (args) => (
		<SubjectChecks subject={subject}>
			<CheckRecord
				question={RUBRIC.question}
				headingId="check-question"
				result={answered("rubric", RUBRIC.options[2])}
				explanation="The comment names neither the part that is wrong nor another way."
				detailLink={<Link to="/" />}
				action={<DisputeRecord {...args} />}
			/>
		</SubjectChecks>
	),
	play: async ({ canvas }) => {
		const button = canvas.getByRole("button", {
			name: "Dispute",
			description: RUBRIC.question,
		});
		await expect(button.getBoundingClientRect().top).toBeLessThan(
			canvas
				.getByText("The comment names neither the part that is wrong nor another way.")
				.getBoundingClientRect().top,
		);
		await expect(
			canvas.getByRole("link", { name: /^Open check/u }).getBoundingClientRect().top,
		).toBeGreaterThanOrEqual(button.getBoundingClientRect().bottom);
	},
});

/** An open dispute takes the whole line of its Check, and the link stands under it. */
export const OpenInACheck = meta.story({
	args: { state: "OPEN", note: NOTE },
	render: (args) => (
		<SubjectChecks subject={subject}>
			<CheckRecord
				question={DECISION.question}
				result={answered("decision", DECISION.options[0])}
				detailLink={<Link to="/" />}
				dispute={<DisputeRecord {...args} />}
			/>
		</SubjectChecks>
	),
	play: async ({ canvas }) => {
		const card = canvas.getByText("Dispute").closest("div")?.parentElement;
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
export const WritingInACheck = meta.story({
	args: { children: disputeForm },
	render: (args) => (
		<SubjectChecks subject={subject}>
			<CheckRecord
				question={DECISION.question}
				result={answered("decision", DECISION.options[0])}
				detailLink={<Link to="/" />}
				dispute={<DisputeRecord {...args} />}
			/>
		</SubjectChecks>
	),
	play: async ({ canvas }) => {
		const form = canvas.getByRole("form", { name: "Dispute this Check" });
		const record = canvas.getByRole("article");
		await expect(form.getBoundingClientRect().width).toBeGreaterThan(
			record.getBoundingClientRect().width * 0.9,
		);
		await expect(
			canvas.getByRole("link", { name: /^Open check/u }).getBoundingClientRect().top,
		).toBeGreaterThanOrEqual(form.getBoundingClientRect().bottom);
	},
});

/** The claim tells this "Dispute" from the one of the next Finding. */
export const InAFinding = meta.story({
	args: { describedBy: "finding-claim" },
	render: (args) => (
		<FindingRecord
			kind="POSITIVE"
			claim="Your comment on the cache names the change and the reason for it."
			basis="the practice Clear review comments"
			answers={[{ question: RUBRIC.question, answer: "Clear" }]}
			evidence={commentEvidence}
			headingId="finding-claim"
			action={<DisputeRecord {...args} />}
		/>
	),
	play: async ({ canvas }) => {
		await expect(
			canvas.getByRole("button", {
				name: "Dispute",
				description: "Your comment on the cache names the change and the reason for it.",
			}),
		).toBeVisible();
	},
});

export const OpenInAFinding = meta.story({
	args: { state: "OPEN", note: NOTE },
	render: (args) => (
		<FindingRecord
			kind="POSITIVE"
			claim="Your comment on the cache names the change and the reason for it."
			basis="the practice Clear review comments"
			answers={[{ question: RUBRIC.question, answer: "Clear" }]}
			evidence={commentEvidence}
			dispute={<DisputeRecord {...args} />}
		/>
	),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Open")).toBeVisible();
	},
});
