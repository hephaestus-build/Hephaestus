import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { DocumentStatus } from "./DocumentRow";

const meta = preview.meta({
	component: DocumentStatus,
	args: examples.DocumentStatus,
	decorators: [
		(Story) => (
			<PartStage name="DocumentStatus">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Draft = meta.story({ args: { state: "DRAFT" } });
export const Published = meta.story({ args: { state: "PUBLISHED" } });
export const Archived = meta.story({ args: { state: "ARCHIVED" } });
export const Deleted = meta.story({ args: { state: "DELETED" } });
export const Unknown = meta.story({ args: { state: "UNKNOWN" } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
