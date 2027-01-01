import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { CapturedElement } from "@/integrations/figma/items/board/Preview";

const meta = preview.meta({
	component: CapturedElement,
	parameters: { layout: "padded" },
	decorators: [caption("CapturedElement")],
	args: {
		element: { kind: "figma.connector", id: "8:4", label: "Connector", text: ["Try offline maps"] },
	},
});
export const Default = meta.story({});
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
