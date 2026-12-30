import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import * as x from "@/integrations/slack/foundations/Lifecycle/examples";
import { ActivityFeed } from "./Activity";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";

const meta = preview.meta({
	component: ActivityFeed,
	args: { items: x.inbox },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("ActivityFeed") },
});
export const Default = meta.story();
export const Compact = meta.story({
	args: { register: "compact" },
	play: ({ canvas }) => {
		canvas.getByText("Detailed");
	},
});
export const Dense = meta.story({ args: { dense: true } });
export const Selection = meta.story({
	args: { dense: true, items: x.selectedInbox },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("3 Items Selected")).toBeVisible();
		await expect(canvas.getByText("Mark as Read")).toBeVisible();
		await expect(canvas.getByText("Clear")).toBeVisible();
	},
});
export const NarrowDense = meta.story({
	args: { dense: true, register: "compact", items: x.selectedInbox },
	globals: { viewport: { value: "reflow" } },
});
export const DenseCaughtUp = meta.story({ args: { dense: true, items: [] } });
export const CaughtUp = meta.story({ args: { items: [] } });
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });
