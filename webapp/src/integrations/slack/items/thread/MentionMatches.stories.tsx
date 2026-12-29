import preview from "#.storybook/preview";
import * as q from "@/integrations/slack/foundations/Lifecycle/showcase";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import { MentionMatches } from "./MentionMatches";

const meta = preview.meta({
	component: MentionMatches,
	args: { query: "@iza", candidates: q.matches },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("MentionMatches") },
});
export const Default = meta.story();
export const Compact = meta.story({ args: { register: "compact" } });
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });
