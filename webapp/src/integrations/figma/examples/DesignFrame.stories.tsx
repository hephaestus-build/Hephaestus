import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { DesignFrame } from "./DesignCanvas";
import { CopperPass } from "./trail";

const meta = preview.meta({
	component: DesignFrame,
	parameters: { layout: "padded" },
	decorators: [caption("DesignFrame")],
	args: {
		frame: { name: "Copper Pass", handoff: { status: "READY_FOR_DEV" } },
		children: <CopperPass />,
	},
});
export const Default = meta.story({});
export const NoStatus = meta.story({ args: { frame: { name: "Copper Pass" } } });
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
