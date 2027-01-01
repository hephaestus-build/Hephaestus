import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { ReadyForDev } from "./ReadyForDev";
import { CopperPass, SaveMap, Variants } from "./trail";

const frame = {
	kind: "frame",
	page: "Routes",
	name: "Copper Pass",
	actor: "Lea",
	action: "marked as ready for dev",
	when: "today",
	status: { status: "READY_FOR_DEV", note: "Keep the size visible." },
	preview: <CopperPass />,
} as const;
const meta = preview.meta({
	component: ReadyForDev,
	parameters: { layout: "padded" },
	decorators: [caption("ReadyForDev")],
	args: { designs: [frame] },
});
export const Default = meta.story({});
export const MixedPages = meta.story({
	args: {
		designs: [
			frame,
			{
				kind: "section",
				page: "Controls",
				name: "Download states",
				actor: "Sol",
				action: "marked as completed",
				when: "yesterday",
				status: { status: "COMPLETED" },
				preview: <Variants />,
			},
			{
				kind: "component",
				page: "Controls",
				name: "Save map",
				actor: "Lea",
				action: "marked as ready for dev",
				when: "yesterday",
				status: { status: "READY_FOR_DEV" },
				preview: <SaveMap />,
			},
		],
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByText("1 section, 1 frame, 1 component across 2 pages")).toBeVisible();
	},
});
export const Compact = meta.story({ args: { register: "compact" } });
export const Empty = meta.story({ args: { designs: [] } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
