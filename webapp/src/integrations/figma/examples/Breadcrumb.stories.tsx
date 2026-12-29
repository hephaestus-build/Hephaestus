import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { FigmaPath } from "./Design";

const meta = preview.meta({
	component: FigmaPath,
	parameters: { layout: "padded" },
	decorators: [caption("FigmaPath")],
	args: {
		parts: [
			{ icon: "page", name: "Routes" },
			{ icon: "section", name: "Offline" },
			{ icon: "frame", name: "Copper Pass" },
		],
	},
});
export const Default = meta.story({});
export const Arabic = meta.story({
	args: {
		parts: [
			{ icon: "page", name: "الخرائط" },
			{ icon: "frame", name: "المسار · 8 MB" },
		],
	},
});
export const Long = meta.story({
	args: { parts: [{ icon: "folder", name: "Maps and field reports from the western foothills" }] },
});
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
