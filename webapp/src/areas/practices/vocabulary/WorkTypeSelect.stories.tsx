import { expect, fn, screen } from "storybook/test";
import preview from "#.storybook/preview";
import { WorkOptionsContext } from "@/lib/work-options";
import { kinds } from "@/stories/integrations/examples";
import { WorkTypeSelect } from "./WorkTypeSelect";

const meta = preview.meta({
	component: WorkTypeSelect,
	args: {
		"aria-label": "Kind of work",
		value: "scm.pull_request",
		items: [
			{ value: "ALL", label: "All work" },
			{ value: "scm.pull_request", label: "Pull requests and merge requests" },
			{ value: "chat.thread", label: "Threads" },
		],
		onChange: fn(),
	},
	decorators: [
		(Story) => (
			<WorkOptionsContext value={kinds.filter((option) => option.provider !== "QUILLROOM")}>
				<Story />
			</WorkOptionsContext>
		),
	],
});

export const MixedTools = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		const trigger = canvas.getByRole("combobox", { name: "Kind of work" });
		await expect(trigger.querySelectorAll("svg")).toHaveLength(3);
		await userEvent.click(trigger);
		const thread = await screen.findByRole("option", { name: "Threads" });
		await userEvent.click(thread);
		await expect(args.onChange).toHaveBeenCalledWith("chat.thread", expect.anything());
	},
});
