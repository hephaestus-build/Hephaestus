import preview from "#.storybook/preview";
import * as q from "@/integrations/slack/foundations/Lifecycle/showcase";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import { Plan } from "./Plan";

const meta = preview.meta({
	component: Plan,
	args: { title: "Check the river route", tasks: q.checkRun },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("Plan") },
});
export const Default = meta.story();
export const Failed = meta.story({
	args: { tasks: [{ title: "Reload the map", status: "error", details: "The map did not load." }] },
});
export const Complete = meta.story({ args: { tasks: q.checkRun.slice(0, 2) } });
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });
