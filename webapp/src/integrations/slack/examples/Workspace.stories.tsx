import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { Workspace } from "@/integrations/slack/foundations/Lifecycle/Scenes";
import d from "@/integrations/slack/foundations/Lifecycle/guide.module.css";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";

const meta = preview.meta({
	component: Workspace,
	args: { register: "native" },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("Workspace") },
});
export const Default = meta.story();
export const Compact = meta.story({ args: { register: "compact" } });
export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: (args) => (
		<div className={d.narrow}>
			<div className={d.preview}>
				<Workspace {...args} />
			</div>
		</div>
	),
	play: async ({ canvas }) => {
		const text = canvas.getByText("(edited)").parentElement;
		await expect(text?.getBoundingClientRect().width).toBeGreaterThan(100);
	},
});
