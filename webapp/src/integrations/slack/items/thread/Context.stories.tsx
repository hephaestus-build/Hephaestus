import preview from "#.storybook/preview";
import * as x from "@/integrations/slack/foundations/Lifecycle/examples";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import { Context } from "./Context";

const meta = preview.meta({
	component: Context,
	args: { person: x.iza, text: "reported a map issue", time: "9:04 AM" },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("Context") },
});
export const Default = meta.story();
export const TextOnly = meta.story({ args: { time: undefined, person: undefined } });
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });
