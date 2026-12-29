import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import * as x from "@/integrations/slack/foundations/Lifecycle/examples";
import { SlackCanvas } from "./Canvas";
import d from "@/integrations/slack/foundations/Lifecycle/guide.module.css";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";

const meta = preview.meta({
	component: SlackCanvas,
	args: { canvas: { ...x.note, tasks: x.tasks } },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("Canvas") },
});
export const Default = meta.story();
export const ReadOnly = meta.story({ args: { canvas: { ...x.canvas, access: "View only" } } });
export const Resolved = meta.story({
	args: { canvas: { ...x.note, comment: { ...x.note.comment, resolved: true } } },
});
export const Revision = meta.story({
	args: { canvas: { ...x.canvas, revision: { editor: x.nori, time: "Today at 9:19 AM" } } },
});
export const Compact = meta.story({ args: { register: "compact" } });
export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: (args) => (
		<div className={d.narrow}>
			<div className={d.preview}>
				<SlackCanvas {...args} />
			</div>
		</div>
	),
	play: async ({ canvas }) => {
		const text = canvas.getByText("Repeat on a slow connection");
		await expect(text.parentElement).toHaveTextContent("Not completed");
		await expect(text.getBoundingClientRect().width).toBeGreaterThan(100);
	},
});
