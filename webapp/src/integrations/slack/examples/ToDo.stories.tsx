import preview from "#.storybook/preview";
import { SlackTodo } from "./Activity";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";

const meta = preview.meta({
	component: SlackTodo,
	args: {
		item: {
			kind: "In progress",
			channel: "maps",
			text: "Retest the river route",
			reminder: "Today at 11:00 AM",
		},
	},
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("ToDo") },
});
export const Default = meta.story();
export const Saved = meta.story({
	args: { item: { kind: "Saved", channel: "maps", text: "Retest the river route" } },
});
export const Completed = meta.story({
	args: { item: { kind: "Completed", channel: "maps", text: "Retest the river route" } },
});
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });
