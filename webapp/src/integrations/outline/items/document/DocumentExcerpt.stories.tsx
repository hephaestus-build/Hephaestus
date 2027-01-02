import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import * as d from "@/integrations/outline/foundations/fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { DocumentExcerpt } from "./Preview";

const meta = preview.meta({
	component: DocumentExcerpt,
	args: examples.DocumentExcerpt,
	decorators: [
		(Story) => (
			<PartStage name="DocumentExcerpt">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Repeated = meta.story({ args: { text: "Gate and Gate", quote: "Gate" } });
export const Unavailable = meta.story({
	args: { to: { ...d.reference, availability: "REMOVED" } },
});
export const NoHeadings = meta.story({ args: { headings: [] } });

export const Compact = meta.story({ args: { register: "compact" } });
export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
