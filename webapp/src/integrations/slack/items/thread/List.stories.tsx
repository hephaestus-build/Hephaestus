import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { SlackList } from "@/integrations/slack/examples/Canvas";
import * as x from "@/integrations/slack/foundations/Lifecycle/examples";
import * as q from "@/integrations/slack/foundations/Lifecycle/showcase";
import { RichList } from "./RichList";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";

const meta = preview.meta({
	component: SlackList,
	subcomponents: { RichList },
	args: { title: "Route checks", tasks: x.tasks },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("List") },
});
export const Default = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("table", { name: "Route checks" })).toHaveTextContent(
			"Not completed Repeat on a slow connection",
		);
		await expect(canvas.queryByText("In progress")).toBeNull();
	},
});
export const NoItems = meta.story({ args: { tasks: [] } });
export const Compact = meta.story({ args: { register: "compact" } });
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });
export const Unassigned = meta.story({
	args: { tasks: [{ name: "Check the northbound stop", done: false }] },
});

export const Ordered = meta.story({ render: () => <RichList items={q.steps} variant="ordered" /> });
export const Bullets = meta.story({ render: () => <RichList items={q.steps} variant="bullet" /> });
export const Continued = meta.story({
	render: () => <RichList items={q.steps} variant="ordered" start={3} />,
});
export const Empty = meta.story({ render: () => <RichList items={[]} variant="ordered" /> });
export const ListReflow = meta.story({
	...Ordered.input,
	globals: { viewport: { value: "reflow" } },
});
