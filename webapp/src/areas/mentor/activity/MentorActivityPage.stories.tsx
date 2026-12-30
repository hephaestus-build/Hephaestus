import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { withStandardPage } from "@/stories/decorators";
import { minutesBefore } from "@/stories/story-clock";
import { MentorActivityPage } from "./MentorActivityPage";

const task = { id: "check", generation: 1, conversation: "main" };
const meta = preview.meta({
	component: MentorActivityPage,
	tags: ["page"],
	decorators: [withStandardPage],
	args: {
		entries: [
			{
				position: 3,
				title: "Task in progress",
				at: minutesBefore(1),
				task,
				detail: "Check the remaining tests.",
			},
			{
				position: 2,
				title: "No message sent",
				at: minutesBefore(5),
				detail: "The author already corrected the issue.",
			},
		],
		pending: false,
		onSteer: fn(),
		tools: "GitHub",
		automations: "No automations.",
		notes: "No notes.",
		conversations: "Main conversation",
	},
});
export const Active = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Change instruction" }));
		await userEvent.type(canvas.getByLabelText("New instruction"), "Check only the retry.");
		await userEvent.click(canvas.getByRole("button", { name: "Send instruction" }));
		await expect(args.onSteer).toHaveBeenCalledWith(task, "Check only the retry.", false);
	},
});
export const Empty = meta.story({ args: { entries: [] } });
export const Loading = meta.story({ args: { entries: [], pending: true } });
export const Unavailable = meta.story({
	args: { entries: [], error: "We could not load your activity." },
});
