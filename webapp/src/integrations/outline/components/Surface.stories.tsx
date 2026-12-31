import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { Surface } from "./Surface";

const meta = preview.meta({
	component: Surface,
	args: examples.Surface,
});
export const Default = meta.story();
export const Compact = meta.story({ args: { register: "compact" } });
export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
