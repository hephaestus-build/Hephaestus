import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import * as x from "@/integrations/slack/foundations/Lifecycle/examples";
import { SlackActivity } from "./Activity";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";

const meta = preview.meta({
	component: SlackActivity,
	args: { event: x.events[0] },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("Activity") },
});
export const Default = meta.story();
export const Thread = meta.story({ args: { event: x.events[1] } });
export const Meeting = meta.story({ args: { event: x.events[2] } });
export const Canvas = meta.story({ args: { event: x.events[3] } });
export const Pin = meta.story({ args: { event: x.events[4] } });
export const Reaction = meta.story({
	args: { event: x.events[5] },
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("img", { name: "last_tram" })).toHaveStyle({
			display: "inline-block",
		});
		await expect(canvas.getByText("Unread").parentElement).toHaveTextContent("Nori West");
	},
});
export const Compact = meta.story({ args: { register: "compact" } });
export const Dense = meta.story({ args: { dense: true } });
export const Selected = meta.story({
	args: { dense: true, event: { ...x.events[0], selected: true } },
});
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });
