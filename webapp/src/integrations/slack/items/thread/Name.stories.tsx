import preview from "#.storybook/preview";
import * as x from "@/integrations/slack/foundations/Lifecycle/examples";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import { Name } from "./Name";

const meta = preview.meta({
	component: Name,
	args: { person: x.iza },
	decorators: [sampleSurface],
	parameters: { layout: "centered", docs: partDocs("Name") },
});
export const Default = meta.story();
export const App = meta.story({ args: { person: x.app } });
export const Guest = meta.story({ args: { person: { ...x.nori, role: "Single-Channel Guest" } } });
export const Status = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { person: { ...x.iza, status: { emoji: "🌴", text: "On vacation" } } },
});
