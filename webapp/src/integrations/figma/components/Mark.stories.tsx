import preview from "#.storybook/preview";
import { Mark } from "./Mark";

const meta = preview.meta({
	component: Mark,
	parameters: { layout: "padded" },
	args: { size: 32 },
});
export const Default = meta.story({});
export const Small = meta.story({ args: { size: 14 } });
export const Large = meta.story({ args: { size: 64 } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
