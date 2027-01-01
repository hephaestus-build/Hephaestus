import preview from "#.storybook/preview";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import { Progress } from "./Progress";

const meta = preview.meta({
	component: Progress,
	args: { status: "in_progress" },
	decorators: [sampleSurface],
	parameters: { layout: "centered", docs: partDocs("Progress") },
});
export const Default = meta.story();
export const Complete = meta.story({ args: { status: "complete" } });
export const Problem = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { status: "error" },
});
