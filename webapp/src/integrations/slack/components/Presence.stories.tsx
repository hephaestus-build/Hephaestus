import preview from "#.storybook/preview";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import { Presence } from "./Presence";

const meta = preview.meta({
	component: Presence,
	args: { value: "Active" },
	decorators: [sampleSurface],
	parameters: { layout: "centered", docs: partDocs("Presence") },
});
export const Default = meta.story();
export const Away = meta.story({ args: { value: "Away" } });
export const Quiet = meta.story({ args: { value: "Notifications paused" } });
export const InHuddle = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { value: "In a huddle" },
});
