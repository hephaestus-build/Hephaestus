import preview from "#.storybook/preview";
import * as q from "@/integrations/slack/foundations/Lifecycle/showcase";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import { StopTable } from "./Table";

const meta = preview.meta({
	component: StopTable,
	args: { rows: q.rows },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("Table") },
});
export const Default = meta.story();
export const HeaderOnly = meta.story({ args: { rows: [] } });
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });
