import preview from "#.storybook/preview";
import * as x from "@/integrations/slack/foundations/Lifecycle/examples";
import * as q from "@/integrations/slack/foundations/Lifecycle/showcase";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import { AppHome } from "./AppHome";

const meta = preview.meta({
	component: AppHome,
	args: { app: x.app, tasks: q.checkRun, rows: q.rows },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("AppHome") },
});
export const Default = meta.story();
export const Running = meta.story({ args: { rows: [] } });
export const Compact = meta.story({ args: { register: "compact" } });
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });
