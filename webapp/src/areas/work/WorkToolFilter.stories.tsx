import { expect, fn, screen } from "storybook/test";
import preview from "#.storybook/preview";

import { worldTools } from "@/stories/overview-story-data";
import { StatefulPatch } from "@/stories/stateful";

import { WorkToolFilter } from "./WorkToolFilter";

/** Narrows Work to one tool. The tool and its mark stand in the trigger once it is chosen. */
const meta = preview.meta({
	component: WorkToolFilter,
	args: { tools: worldTools, onChange: fn() },
	render: (args) => (
		<StatefulPatch initial={{ selected: args.selected }}>
			{({ selected }, update) => (
				<WorkToolFilter
					{...args}
					selected={selected}
					onChange={(tool) => {
						update({ selected: tool === undefined ? undefined : [tool] });
						args.onChange(tool);
					}}
				/>
			)}
		</StatefulPatch>
	),
});

export const AllTools = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const filter = canvas.getByRole("combobox", { name: "Tool" });
		await expect(filter).toHaveTextContent("All tools");
		await userEvent.click(filter);
		await userEvent.click(await screen.findByRole("option", { name: "GitLab" }));
		await expect(args.onChange).toHaveBeenLastCalledWith("gitlab");
		await expect(filter).toHaveTextContent("GitLab");
	},
});

export const OneTool = meta.story({
	args: { selected: ["outline"] },
	play: async ({ args, canvas, userEvent }) => {
		const filter = canvas.getByRole("combobox", { name: "Tool" });
		await expect(filter).toHaveTextContent("Outline");
		await userEvent.click(filter);
		await userEvent.click(await screen.findByRole("option", { name: "All tools" }));
		await expect(args.onChange).toHaveBeenLastCalledWith(undefined);
	},
});

/** An address can name several tools. The filter says how many, and chooses one or all of them. */
export const SeveralTools = meta.story({
	args: { selected: ["github", "gitlab"] },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("combobox", { name: "Tool" })).toHaveTextContent("2 tools");
	},
});

/** The address names a tool whose work the reader cannot see here. The filter still leads out. */
export const UnknownTool = meta.story({
	args: { selected: ["figma"], tools: worldTools.slice(0, 1) },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("combobox", { name: "Tool" })).toHaveTextContent("Unknown tool");
	},
});

/** One tool is no choice, so there is no filter. */
export const NoChoice = meta.story({
	args: { tools: worldTools.slice(0, 1) },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("combobox")).not.toBeInTheDocument();
	},
});
