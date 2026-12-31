import { expect, fn, screen } from "storybook/test";

import preview from "#.storybook/preview";

import { channels } from "@/stories/slack-threads";
import { ThreadFilters } from "./ThreadFilters";

const meta = preview.meta({
	component: ThreadFilters,
	parameters: { layout: "padded" },
	args: { channels, filter: {}, onChange: fn() },
	render: (args) => (
		<div className="flex flex-wrap items-center gap-2">
			<ThreadFilters {...args} />
		</div>
	),
});

/** Nothing narrows the threads. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Replies" }));
		await userEvent.click(await screen.findByRole("option", { name: "No reply yet" }));
		await expect(args.onChange).toHaveBeenLastCalledWith({ answered: false });
	},
});

/** Both filters are set. */
export const Narrowed = meta.story({
	args: { filter: { channel: ["routes"], answered: true } },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("combobox", { name: "Replies" })).toHaveTextContent(
			"With a reply",
		);
		await expect(canvas.getByText("#route-planning")).toBeVisible();
	},
});

/** The reader can read no channel, so only the replies narrow the threads. */
export const NoChannels = meta.story({
	args: { channels: [] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("button", { name: /Channel/u })).not.toBeInTheDocument();
	},
});
