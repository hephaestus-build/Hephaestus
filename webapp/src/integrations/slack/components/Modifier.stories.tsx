import preview from "#.storybook/preview";
import * as q from "@/integrations/slack/foundations/Lifecycle/showcase";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import { Modifier } from "./Modifier";

const meta = preview.meta({
	component: Modifier,
	args: { filter: q.filters[0] },
	decorators: [sampleSurface],
	parameters: { layout: "centered", docs: partDocs("Modifier") },
});
export const Default = meta.story();
export const Author = meta.story({
	globals: { viewport: { value: "reflow" } },
	args: { filter: q.filters[1] },
});
export const Date = meta.story({ args: { filter: { field: "before", value: "2026-06-10" } } });
export const Reaction = meta.story({ args: { filter: { field: "has", value: "reaction" } } });
