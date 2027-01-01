import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { RecordedEvent } from "./RevisionHistory";

const meta = preview.meta({
	component: RecordedEvent,
	args: examples.RecordedEvent,
	decorators: [
		(Story) => (
			<PartStage name="RecordedEvent">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Published = meta.story({ args: { event: "published" } });
export const Archived = meta.story({ args: { event: "archived" } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
