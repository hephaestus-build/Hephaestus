import { useState } from "react";
import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";
import { exampleReview } from "@/app/live-review-example";
import { minutesBefore } from "@/stories/story-clock";
import { CommentsOnWork, type CommentsOnWorkProps } from "./CommentsOnWork";
import type { WorkComment } from "./work-comments";

const PROBLEM = "A trip with no arrival time counts as an overnight trip.";
const comment = (state: WorkComment["state"]): WorkComment => ({
	id: "w-3f",
	state,
	problems: [PROBLEM],
});

/** Replaces the question after the answer, as the page does with the server's reply. */
function AnswerOnce(props: CommentsOnWorkProps) {
	const [comments, setComments] = useState(props.comments);
	return (
		<CommentsOnWork
			{...props}
			comments={comments}
			settle={{ run: () => setComments([comment("sent")]) }}
		/>
	);
}

const meta = preview.meta({
	component: CommentsOnWork,
	parameters: { layout: "padded" },
	args: {
		work: exampleReview().work,
		comments: [comment("sent")],
		settle: { run: fn() },
	},
});

export const Sent = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("listitem")).toHaveTextContent(`${PROBLEM}Sent`);
		await expect(canvas.queryByRole("button", { name: "Yes" })).toBeNull();
	},
});

/** Hephaestus has not sent the first comment yet, and sends the second one now. */
export const Waiting = meta.story({
	args: {
		comments: [
			comment("waiting"),
			{
				id: "w-40",
				state: "sending",
				problems: ["No test covers a departure after the arrival on the same day."],
			},
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Waiting")).toBeVisible();
		await expect(canvas.getByText("Being sent")).toBeVisible();
	},
});

/** Nobody could confirm the comment, so a person looks at the work and answers. */
export const NotConfirmed = meta.story({
	args: { comments: [comment("unconfirmed")] },
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByText("Is this comment on the work?")).toBeVisible();
		await expect(canvas.getByRole("link", { name: /Open in GitHub/u })).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: "Yes" }));
		await expect(args.settle.run).toHaveBeenLastCalledWith("w-3f", true);
		await userEvent.click(canvas.getByRole("button", { name: "No" }));
		await expect(args.settle.run).toHaveBeenLastCalledWith("w-3f", false);
	},
});

/** One answer is on its way, so the other question waits for it. */
export const Answering = meta.story({
	args: {
		comments: [
			comment("unconfirmed"),
			{
				id: "w-40",
				state: "unconfirmed",
				problems: ["No test covers a departure after the arrival on the same day."],
			},
		],
		settle: { pending: "w-3f", run: fn() },
	},
	play: async ({ args, canvas, userEvent }) => {
		const other = within(
			canvas.getByRole("group", { name: /Is this comment on the work\?.*No test covers/u }),
		);
		await userEvent.click(other.getByRole("button", { name: "No" }));
		await expect(args.settle.run).not.toHaveBeenCalled();
	},
});

/** The answer was not saved, so the question stays. */
export const AnswerRefused = meta.story({
	args: {
		comments: [comment("unconfirmed")],
		settle: {
			failed: { comment: "w-3f", message: "We could not save your answer. Try again." },
			run: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("We could not save your answer.");
		await expect(canvas.getByRole("button", { name: "Yes" })).toBeEnabled();
	},
});

/** A reader who may not answer sees the state and no question. */
export const NotConfirmedReadOnly = meta.story({
	args: { comments: [comment("unconfirmed")], settle: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Comment not confirmed yet")).toBeVisible();
		await expect(canvas.queryByRole("button", { name: "Yes" })).toBeNull();
	},
});

/** The question leaves with the button that the reader pressed, so the heading takes the focus. */
export const AnswerKeepsFocus = meta.story({
	args: { comments: [comment("unconfirmed")] },
	render: (args) => <AnswerOnce {...args} />,
	play: async ({ canvas, userEvent }) => {
		canvas.getByRole("button", { name: "Yes" }).focus();
		await userEvent.keyboard("{Enter}");
		await expect(await canvas.findByText("Sent")).toBeVisible();
		await waitFor(async () =>
			expect(canvas.getByRole("heading", { name: "Comments on the work" })).toHaveFocus(),
		);
	},
});

/** No comment is planned or sent, so the page has no section for it. */
export const NoComments = meta.story({
	args: { comments: [] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("heading")).toBeNull();
	},
});

/** After the answer Yes, the comment counts as sent. After No, it waits, and can be sent again. */
export const Answered = meta.story({
	args: {
		comments: [
			{ ...comment("sent"), answered: { by: "Lena Okafor", at: minutesBefore(4) } },
			{
				id: "w-40",
				state: "waiting",
				problems: ["No test covers a departure after the arrival on the same day."],
				answered: { at: minutesBefore(9) },
			},
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/Lena Okafor checked the work/u)).toBeVisible();
		await expect(canvas.getByText(/Somebody checked the work/u)).toBeVisible();
	},
});

/** Hephaestus decided not to post it. */
export const LeftOut = meta.story({ args: { comments: [comment("leftOut")] } });

/** A comment about a problem that this review does not have. */
export const FromAnotherReview = meta.story({
	args: { comments: [{ ...comment("sent"), problems: [] }] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Feedback on this work")).toBeVisible();
	},
});

/** The author of the work can have the comment removed. The page asks first. */
export const CanBeRemoved = meta.story({
	args: {
		comments: [{ ...comment("sent"), removal: "available", removalKey: "c-3f" }],
		remove: { run: fn() },
	},
	play: async ({ args, canvas, userEvent, step }) => {
		const button = canvas.getByRole("button", { name: `Remove comment · ${PROBLEM}` });
		await step("Cancel changes nothing and returns to the button", async () => {
			await userEvent.click(button);
			const dialog = within(
				await screen.findByRole("alertdialog", { name: "Remove this comment?" }),
			);
			await expect(dialog.getByText(/the whole comment from GitHub/u)).toBeVisible();
			await userEvent.click(dialog.getByRole("button", { name: "Cancel" }));
			await waitFor(async () => expect(button).toHaveFocus());
			await expect(args.remove?.run).not.toHaveBeenCalled();
		});
		await step("The second button asks Hephaestus to remove it", async () => {
			await userEvent.click(button);
			const dialog = within(
				await screen.findByRole("alertdialog", { name: "Remove this comment?" }),
			);
			await userEvent.click(dialog.getByRole("button", { name: "Remove comment" }));
			await expect(args.remove?.run).toHaveBeenLastCalledWith("c-3f");
		});
	},
});

/** The request did not arrive, so the reader can press again. */
export const RemovalNotSaved = meta.story({
	args: {
		comments: [{ ...comment("sent"), removal: "available", removalKey: "c-3f" }],
		remove: {
			failed: {
				comment: "c-3f",
				message: "Hephaestus is changing this comment. Try again in a minute.",
			},
			run: fn(),
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("Try again in a minute.");
		await expect(canvas.getByRole("button", { name: /Remove comment/u })).toBeEnabled();
	},
});

/** After the request: one removal runs, one waits, one did not work, and one comment is gone. */
export const RemovalStates = meta.story({
	args: {
		comments: [
			{ ...comment("sent"), id: "c-1", removal: "asked", removalKey: "c-1" },
			{ ...comment("sent"), id: "c-2", removal: "held", removalKey: "c-2" },
			{ ...comment("sent"), id: "c-3", removal: "failed", removalKey: "c-3" },
			{ ...comment("removed"), id: "c-4" },
		],
		remove: { run: fn() },
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Hephaestus is removing this comment.")).toBeVisible();
		await expect(
			canvas.getByText("Hephaestus will resume the removal when recovery ends."),
		).toBeVisible();
		await expect(canvas.getByText("Hephaestus could not remove this comment.")).toBeVisible();
		await expect(canvas.getByText("Removed")).toBeVisible();
		// Only the removal that did not work can be asked for again.
		await expect(canvas.getAllByRole("button")).toHaveLength(1);
	},
});

/** An admin sees that the removal did not work. Only the author of the work can ask again. */
export const RemovalFailedReadOnly = meta.story({
	args: { comments: [{ ...comment("sent"), removal: "failed" }], remove: { run: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Hephaestus could not remove this comment.")).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

const retry = fn();
export const LoadFailed = meta.story({
	args: {
		comments: [],
		failure: { error: { status: 503 }, pending: false, onRetry: retry },
	},
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByText("Couldn’t load the comments on the work")).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /Retry/u }));
		await expect(retry).toHaveBeenCalledOnce();
	},
});

/** The page keeps the last known comments when a refresh fails. */
export const RefreshFailed = meta.story({
	args: { failure: { error: { status: 503 }, pending: false, onRetry: fn() } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText(/They show the last known state/u)).toBeVisible();
		await expect(canvas.getByText(PROBLEM)).toBeVisible();
	},
});
