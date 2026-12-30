import preview from "#.storybook/preview";
import * as q from "@/integrations/slack/foundations/Lifecycle/showcase";

import { partDocs, sampleSurface } from "@/integrations/slack/foundations/Lifecycle/notes";
import { Section } from "./Section";

const meta = preview.meta({
	component: Section,
	args: { text: q.form.summary, fields: q.form.fields, accessory: q.form.picture },
	decorators: [sampleSurface],
	parameters: { layout: "padded", docs: partDocs("Section") },
});
export const Default = meta.story();
export const TextOnly = meta.story({ args: { fields: undefined, accessory: undefined } });
export const FieldsOnly = meta.story({ args: { accessory: undefined } });
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });
