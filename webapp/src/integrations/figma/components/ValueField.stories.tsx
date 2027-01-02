import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { ValueField } from "./ValueField";

const meta = preview.meta({
	component: ValueField,
	parameters: { layout: "padded" },
	decorators: [caption("ValueField")],
	args: { prefix: "W", label: "Width", value: "Hug", menu: true },
});
export const Default = meta.story({});
export const Hover = meta.story({ args: { state: "hover" } });
export const Focus = meta.story({ args: { state: "focus" } });
export const Pressed = meta.story({ args: { state: "pressed" } });
export const Selected = meta.story({ args: { state: "selected" } });
export const Fill = meta.story({ args: { prefix: "H", label: "Height", value: "Fill" } });
export const Bound = meta.story({ args: { state: "bound", value: "Width / md", menu: false } });
export const Missing = meta.story({
	args: { state: "missing", value: "Width / xxl", menu: false },
});
export const Disabled = meta.story({ args: { value: "Mixed", state: "disabled" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
