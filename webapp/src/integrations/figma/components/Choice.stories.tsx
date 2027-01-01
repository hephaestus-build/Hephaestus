import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { Choice } from "./Choice";

const meta = preview.meta({
	component: Choice,
	parameters: { layout: "padded" },
	decorators: [caption("Choice")],
	args: { choice: "Branch" },
});
export const Default = meta.story({});
export const Main = meta.story({ args: { choice: "Main" } });
export const Unresolved = meta.story({ args: { choice: undefined } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
