import preview from "#.storybook/preview";
import * as x from "@/integrations/slack/foundations/fixtures";

import { slackSurface } from "@/stories/integrations/slack-surface";
import { Name } from "./Name";

const meta = preview.meta({
	component: Name,
	args: { person: x.iza },
	decorators: [slackSurface],
	parameters: { layout: "centered" },
});
export const Default = meta.story();
export const App = meta.story({ args: { person: x.app } });
export const Guest = meta.story({ args: { person: { ...x.nori, role: "Single-Channel Guest" } } });
export const Status = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { person: { ...x.iza, status: { emoji: "🌴", text: "On vacation" } } },
});
