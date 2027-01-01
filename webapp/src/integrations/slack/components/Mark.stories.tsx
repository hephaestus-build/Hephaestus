import preview from "#.storybook/preview";
import { Mark } from "./Mark";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";

const meta = preview.meta({
	component: Mark,
	args: { size: 32, "aria-hidden": false },
	decorators: [sampleSurface],
	parameters: { layout: "centered", docs: partDocs("Mark") },
});
export const Default = meta.story();
export const Small = meta.story({ globals: { viewport: { value: "reflow" } }, args: { size: 12 } });
export const Large = meta.story({ args: { size: 40 } });
