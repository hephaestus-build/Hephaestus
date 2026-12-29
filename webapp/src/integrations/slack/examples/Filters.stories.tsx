import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import { Views } from "./Views";

const meta = preview.meta({
	component: Views,
	args: { name: "Route updates", filters: ["Mentions", "Threads"] },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("Views") },
});
export const Default = meta.story();
export const Empty = meta.story({ args: { name: undefined, filters: [] } });
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });

export const UntitledWithFilters = meta.story({
	args: { name: undefined },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Threads")).toHaveTextContent("checkbox true");
		await expect(canvas.getByText("Save")).toHaveTextContent("Disabled");
	},
});
export const NoFilters = meta.story({
	args: { filters: [] },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Threads")).toHaveTextContent("checkbox false");
		await expect(canvas.getByText("Save")).toHaveTextContent("Disabled");
	},
});
export const Dense = meta.story({ args: { filters: ["Reactions"], dense: true, unread: true } });
