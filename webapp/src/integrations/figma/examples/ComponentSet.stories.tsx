import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { ComponentSet } from "./DesignCanvas";
import { SaveMap } from "./trail";

const meta = preview.meta({
	component: ComponentSet,
	parameters: { layout: "padded" },
	decorators: [caption("ComponentSet")],
	args: {
		name: "Save map",
		children: (
			<>
				<SaveMap />
				<SaveMap variant="saved" />
			</>
		),
	},
});
export const Default = meta.story({});
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
