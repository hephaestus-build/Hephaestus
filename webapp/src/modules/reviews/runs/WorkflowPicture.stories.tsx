import { expect, within } from "storybook/test";
import preview from "#.storybook/preview";

import { opened, recordedLink } from "@/stories/recorded-link";
import { expectNoPageOverflow } from "@/stories/reflow";

import {
	finished,
	merge,
	partial,
	reviewComments,
	running,
} from "@/modules/reviews/workflows/picture-fixtures";
import { WorkflowPicture } from "./WorkflowPicture";

const meta = preview.meta({
	component: WorkflowPicture,
	parameters: { layout: "padded" },
	args: { workflows: [reviewComments] },
});

/** The four steps of the picture, by the names that a screen reader says. */
async function expectStages(titles: HTMLElement[]) {
	await expect(titles).toHaveLength(4);
	for (const [index, name] of ["When", "Reads", "Checks", "Findings"].entries()) {
		await expect(titles[index]).toHaveAccessibleName(name);
	}
}

/** Before a run: each question with its possible answers, when it applies, its basis and who answers it. */
export const Workflow = meta.story({
	play: async ({ canvas }) => {
		await expectStages(canvas.getAllByRole("heading", { level: 2 }));
		const question = canvas.getByRole("heading", {
			name: "Does the comment say what to change and why?",
		});
		const check = question.closest("li");
		await expect(check).toHaveTextContent("Applies whenThe comment asks for a change.");
		await expect(check).toHaveTextContent("Expected ofThe author of the comment");
		await expect(check).toHaveTextContent("Leave useful, specific review comments");
		await expect(check).toHaveTextContent("Rubric");
		await expect(check).toHaveTextContent(
			"Unclear: It names no change and gives no reason.Reads as needs work",
		);
		// The steps that only read stay out of the picture: the Reads say what they read.
		await expect(canvas.queryByText("Find the review comments")).toBeNull();
		// One step asks both questions, and a model answers them with a second look.
		canvas.getByText("Read each comment and what followed");
		canvas.getByText("Model");
		canvas.getByText(
			"Second look: one more call tries to refute each answer that reads as needs work.",
		);
		canvas.getByText(
			"Each answer that reads as needs work comes with a Finding that names its evidence.",
		);
	},
});

/** A rule decides, a rule counts, and a tool measures. The count runs only on one path, the tool for each file. */
export const RuleAndTool = meta.story({
	args: { workflows: [merge] },
	play: async ({ canvas }) => {
		canvas.getByText("Choose while running");
		canvas.getByText("Repeat while needed");
		await expect(canvas.getAllByText("Rule")).toHaveLength(2);
		canvas.getByText("Tool");
		const measurement = canvas
			.getByRole("heading", { name: "How many review threads were open at the merge?" })
			.closest("li");
		await expect(measurement).toHaveTextContent("Measurement");
		await expect(measurement).toHaveTextContent("In threads.");
		await expect(measurement).toHaveTextContent("A requirement of the work itself");
	},
});

const review = { workflows: [reviewComments, merge], review: finished };

/** One Review with two Workflows and each form of answer: rubric, category, decision and measurement. */
export const Review = meta.story({
	args: {
		...review,
		criterionLink: ({ key }) => recordedLink(`checks:${key}`),
		findingLink: ({ id }) => recordedLink(`finding:${id}`),
	},
	play: async ({ canvas, userEvent }) => {
		opened.mockClear();
		// The two Workflows read the comments once.
		const reads = within(canvas.getByRole("region", { name: "Reads" }));
		await expect(reads.getAllByText("Review comments")).toHaveLength(1);
		canvas.getByText("16 of 20 read");
		canvas.getByText("4 not read: The limit of 16 comments was reached.");
		const clarity = within(
			canvas.getByRole("list", {
				name: "Answers to “Does the comment say what to change and why?”",
			}),
		);
		await expect(clarity.getAllByRole("listitem").map((item) => item.textContent)).toEqual([
			"9 Clear",
			"3 Partly clear",
			"2 Unclear",
		]);
		await expect(
			canvas.getAllByText("20 comments found · 2 do not apply · 14 of 18 checked"),
		).toHaveLength(2);
		canvas.getByText("1 without an answer: There was not enough evidence to answer.");
		// The answer about the pull request itself stands in words, without a bar.
		await expect(
			canvas.getByRole("heading", { name: "Does the pull request name its issue?" }).closest("li"),
		).toHaveTextContent("Met1 pull request found · 1 of 1 checked");
		canvas.getByText("1 of 12 threads");
		canvas.getByText("0 to 31 lines");
		await userEvent.click(
			canvas.getByRole("button", { name: "Two comments do not say what should change." }),
		);
		await expect(opened).toHaveBeenCalledWith("finding:f-1");
	},
});

/** While it runs: what is read and answered so far, what waits, and that no run has reported a Finding. */
export const ReviewRunning = meta.story({
	args: { ...review, review: running },
	play: async ({ canvas }) => {
		canvas.getByText("9 of 20 read so far");
		canvas.getByText("20 comments found · 2 do not apply · 6 of 18 checked so far");
		await expect(canvas.getAllByText("Running")).toHaveLength(2);
		await expect(canvas.getAllByText("Queued").length).toBeGreaterThan(2);
		canvas.getByText("No run has reported yet.");
	},
});

/**
 * What a Review could not do, each with its reason: a read that failed, a list without an end, a
 * step that failed, a path not taken, and files that nobody measured. None of it is an answer.
 */
export const ReviewWithGaps = meta.story({
	args: { ...review, review: partial },
	play: async ({ canvas }) => {
		canvas.getByText("Some not read: GitHub stopped the list after 40 comments.");
		// Without an end of the list, no count of comments that do not apply is honest.
		canvas.getByText("The list of comments could not be read to its end. 31 checked");
		canvas.getByText(
			"The model returned an answer that is not one of the four. This says nothing about the reviewed work.",
		);
		canvas.getByText("The pull request is not merged.");
		canvas.getByText("Not read: The pipeline kept no coverage report.");
		canvas.getByText("6 not checked: The coverage report could not be read.");
		canvas.getByText("This review recorded no Finding.");
	},
});

/** A phone reads the four steps as one list, top to bottom. */
export const Phone = meta.story({
	args: review,
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas }) => {
		await expectStages(canvas.getAllByRole("heading", { level: 2 }));
		await expectNoPageOverflow();
	},
});

export const Dark = meta.story({ args: review, globals: { theme: "dark" } });
