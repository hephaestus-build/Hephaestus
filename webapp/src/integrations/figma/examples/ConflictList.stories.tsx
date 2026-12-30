import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { ConflictList } from "./ConflictList";

const meta = preview.meta({
	component: ConflictList,
	parameters: { layout: "padded" },
	decorators: [caption("ConflictList")],
	args: {
		conflicts: [
			{ layer: { kind: "vector", name: "Ridge line" }, choice: "Main" },
			{ layer: { kind: "text", name: "Route name" } },
		],
	},
});
export const Default = meta.story({});
export const Resolved = meta.story({
	args: { conflicts: [{ layer: { kind: "instance", name: "Save map" }, choice: "Branch" }] },
});
export const Empty = meta.story({ args: { conflicts: [] } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
