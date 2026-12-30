import preview from "#.storybook/preview";
import * as x from "@/integrations/slack/foundations/Lifecycle/examples";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import { Code } from "./Code";

const meta = preview.meta({
	component: Code,
	args: { text: "route.stops" },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("Code") },
});
export const Default = meta.story();
export const Block = meta.story({ args: { text: x.snippet.text, block: true } });
export const Long = meta.story({
	args: {
		block: true,
		text: "map.addLayer(transitNetwork.savedRoute.activeView.stopsInTravelOrder)",
	},
});
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });
