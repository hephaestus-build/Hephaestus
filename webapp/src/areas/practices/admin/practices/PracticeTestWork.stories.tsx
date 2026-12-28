import { expect, fn, screen } from "storybook/test";
import preview from "#.storybook/preview";
import { orbitCourse, seminarCourse, studioCourse } from "#screenshot-story";
import { PracticeTestWork } from "./PracticeTestWork";

const items = orbitCourse.work.map((row) => row.item);
const meta = preview.meta({
	component: PracticeTestWork,
	parameters: { layout: "padded" },
	args: {
		allowUrl: true,
		onSelect: fn(),
		state: { status: "ready", items, pending: false, onMore: fn() },
	},
});
export const ChooseWork = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Work in this workspace" }));
		const [, first] = await screen.findAllByRole("option");
		if (!first) {
			throw new Error("Missing work");
		}
		await userEvent.click(first);
		await expect(args.onSelect).toHaveBeenCalledWith(items[0]?.id);
	},
});
export const Documents = meta.story({
	args: {
		allowUrl: false,
		state: { status: "ready", items: seminarCourse.work.map((row) => row.item), pending: false },
	},
});
export const Boards = meta.story({
	args: {
		allowUrl: false,
		state: { status: "ready", items: studioCourse.work.map((row) => row.item), pending: false },
	},
});
export const Loading = meta.story({ args: { state: { status: "loading" } } });
export const Empty = meta.story({
	args: { state: { status: "ready", items: [], pending: false } },
});
export const ReadError = meta.story({
	args: { state: { status: "error", error: { status: 503 }, onRetry: fn(), pending: false } },
});
