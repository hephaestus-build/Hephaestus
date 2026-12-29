import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { variables } from "@/integrations/figma/foundations/fixtures";
import { VariableCollection } from "./VariableCollection";

const meta = preview.meta({
	component: VariableCollection,
	parameters: { layout: "padded" },
	decorators: [caption("VariableCollection")],
	args: { title: "Trail maps", variables },
});
export const Default = meta.story({});
export const Empty = meta.story({ args: { variables: [] } });
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
