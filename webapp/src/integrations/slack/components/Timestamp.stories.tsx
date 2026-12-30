import preview from "#.storybook/preview";
import * as q from "@/integrations/slack/foundations/Lifecycle/showcase";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import { Timestamp } from "./Timestamp";

const meta = preview.meta({
	component: Timestamp,
	args: { time: q.threadDate },
	decorators: [sampleSurface],
	parameters: { layout: "centered", docs: partDocs("Timestamp") },
});
export const Default = meta.story();
export const Thread = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { time: "Jun 9th at 9:00 AM" },
});
export const Afternoon = meta.story({ args: { time: "1:04 PM" } });
