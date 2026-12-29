import preview from "#.storybook/preview";
import * as q from "@/integrations/slack/foundations/Lifecycle/showcase";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import { RouteReport } from "./RouteReport";

const meta = preview.meta({
	component: RouteReport,
	args: { report: q.form },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("RouteReport") },
});
export const Default = meta.story();
export const Compact = meta.story({ args: { register: "compact" } });
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });
