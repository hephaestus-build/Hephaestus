import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import * as d from "@/integrations/outline/foundations/fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { DocumentPreview } from "./DocumentPreview";
import { DocumentCard } from "./DocumentRow";

const meta = preview.meta({
	component: DocumentCard,
	args: examples.DocumentCard,
	decorators: [
		(Story) => (
			<PartStage name="DocumentCard">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const LongTitle = meta.story({ args: { page: { ...d.ferry, title: d.longTitle } } });
export const Older = meta.story({ render: () => <DocumentCard page={d.ramp} minutes={3} /> });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });

export const HoverPreview = meta.story({
	render: ({ page }) => (
		<DocumentPreview {...examples.DocumentPreview} page={{ ...page, summary: d.after }} />
	),
});
export const PreviewOnPhone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: ({ page }) => (
		<DocumentPreview {...examples.DocumentPreview} page={{ ...page, summary: d.after }} />
	),
});
