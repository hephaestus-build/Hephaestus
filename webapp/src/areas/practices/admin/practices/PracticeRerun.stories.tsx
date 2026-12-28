import { expect, fn, screen } from "storybook/test";
import preview from "#.storybook/preview";
import { orbitCourse, story } from "#screenshot-story";
import { daysAfter, daysBefore } from "@/stories/story-clock";
import { PracticeRerun, type PracticeRerunProps } from "./PracticeRerun";

function sourceFor(item: (typeof orbitCourse.work)[number]["item"]) {
	return {
		state: "available",
		work: item.title ?? item.label,
		capturedAt: daysBefore(2),
		expiresAt: daysAfter(28),
		pending: false,
		onStart: fn(),
		practices: orbitCourse.practices
			.filter((p) => p.itemKind === item.kind && p.active)
			.map(({ workspacePracticeSlug, name }) => ({
				practiceId: workspacePracticeSlug,
				name,
				options: [
					{ label: "Version 7 · Standard", versionId: "7", workflowId: "standard" },
					{ label: "Version 8 · Standard", versionId: "8", workflowId: "standard" },
					{ label: "Version 8 · Check each section", versionId: "8", workflowId: "sections" },
				],
			})),
	} satisfies PracticeRerunProps["source"];
}
const board = sourceFor(story.otherWork.journey);
const meta = preview.meta({
	component: PracticeRerun,
	parameters: { layout: "padded" },
	args: { source: board },
});
export const ChooseChecks = meta.story({
	play: async ({ canvas, userEvent }) => {
		const start = canvas.getByRole("button", { name: "Run again" });
		await expect(start).toBeDisabled();
		for (const checkbox of canvas.getAllByRole("checkbox")) {
			await userEvent.click(checkbox);
		}
		await userEvent.click(canvas.getByRole("combobox", { name: /Name what each area/u }));
		await userEvent.click(await screen.findByRole("option", { name: /Check each section/u }));
		await userEvent.click(start);
		await expect(board.onStart).toHaveBeenCalledWith(
			board.practices.map(({ practiceId }, i) => ({
				practiceId,
				versionId: i === 0 ? "8" : "7",
				workflowId: i === 0 ? "sections" : "standard",
			})),
		);
	},
});
export const SameCopy = meta.story({
	args: {
		source: {
			...board,
			results: [
				{
					id: "headings",
					practice: "Name what each area of the board shows",
					person: null,
					original: {
						reviewId: "original",
						name: board.work,
						title: "Version 7 · Original",
						state: "finished",
						outcome: {
							outcome: "NOT_MET",
							summary: "Two groups of notes have no heading.",
							explanation: "They are next to the journey map.",
							citations: [],
							problems: [],
						},
					},
					test: {
						reviewId: "new",
						name: board.work,
						title: "Version 8 · Test",
						state: "finished",
						outcome: {
							outcome: "MET",
							summary: "Both groups belong to the journey map.",
							explanation: "The frame title covers the two groups inside it.",
							citations: [],
							problems: [],
						},
					},
				},
				{
					id: "steps",
					practice: "Connect each step to the next",
					person: null,
					test: { reviewId: "new", name: board.work, title: "Version 7 · Test", state: "running" },
				},
			],
		},
	},
});
export const Document = meta.story({ args: { source: sourceFor(story.otherWork.decision) } });
export const Thread = meta.story({ args: { source: sourceFor(story.otherWork.question) } });
export const PullRequest = meta.story({ args: { source: sourceFor(story.work.retries) } });
export const Issue = meta.story({ args: { source: sourceFor(story.otherWork.timeouts) } });
export const NoneCompatible = meta.story({ args: { source: { ...board, practices: [] } } });
export const Expired = meta.story({ args: { source: { state: "expired", onReadCurrent: fn() } } });
export const Refused = meta.story({
	args: { source: { state: "unavailable", reason: "The workspace can no longer read this work." } },
});
export const Budget = meta.story({
	args: { source: { ...board, refusal: "The workspace has used its AI budget." } },
});
