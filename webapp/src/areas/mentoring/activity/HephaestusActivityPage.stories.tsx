import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { withStandardPage } from "@/stories/decorators";
import { minutesBefore } from "@/stories/story-clock";
import { HephaestusActivityPage } from "./HephaestusActivityPage";

const meta = preview.meta({
	component: HephaestusActivityPage,
	tags: ["page"],
	decorators: [withStandardPage],
	args: {
		entries: [
			{
				position: 3,
				title: "Message",
				at: minutesBefore(1),
			},
			{
				position: 2,
				title: "No message sent",
				at: minutesBefore(5),
			},
		],
		pending: false,
		tools: "GitHub",
		notes: "No notes.",
		conversations: "Main conversation",
	},
});
export const Active = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("tab", { name: "Notes" }));
		await expect(canvas.getByText("No notes.")).toBeVisible();
	},
});
export const Empty = meta.story({ args: { entries: [] } });
export const Loading = meta.story({ args: { entries: [], pending: true } });
export const Unavailable = meta.story({
	args: { entries: [], error: "We could not load your activity." },
});
