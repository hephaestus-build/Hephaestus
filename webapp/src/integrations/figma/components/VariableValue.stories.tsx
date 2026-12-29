import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { VariableValue } from "./VariableValue";

const meta = preview.meta({
	component: VariableValue,
	parameters: { layout: "padded" },
	decorators: [caption("VariableValue")],
	args: { value: { type: "alias", name: "Forest / 900" } },
});
export const Default = meta.story({});
export const Color = meta.story({ args: { value: { type: "color", color: "mint" } } });
export const BooleanValue = meta.story({ args: { value: { type: "boolean", enabled: true } } });
export const NumberValue = meta.story({ args: { value: { type: "number", value: 16 } } });
export const StringValue = meta.story({ args: { value: { type: "string", text: "Contours" } } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
