import preview from "#.storybook/preview";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import { Button } from "./Button";

const meta = preview.meta({
	component: Button,
	args: { label: "Open report" },
	decorators: [sampleSurface],
	parameters: { layout: "centered", docs: partDocs("Button") },
});
export const Default = meta.story();
export const Primary = meta.story({ args: { variant: "primary", label: "Submit" } });
export const Destructive = meta.story({ args: { variant: "danger", label: "Discard" } });
export const Hover = meta.story({ args: { state: "hover" } });
export const Focused = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { state: "focus" },
});
export const Pressed = meta.story({ args: { state: "pressed" } });
export const Disabled = meta.story({ args: { state: "disabled" } });
export const Loading = meta.story({ args: { state: "loading" } });
