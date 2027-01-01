import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import * as d from "@/integrations/outline/foundations/fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { DocumentPage } from "./DocumentPage";

const meta = preview.meta({
	component: DocumentPage,
	args: examples.DocumentPage,
	decorators: [
		(Story) => (
			<PartStage name="DocumentPage">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Draft = meta.story({ args: { page: { ...d.ferry, draft: true } } });
export const NewDraft = meta.story({
	args: { page: { title: "", path: [], draft: true }, children: "" },
});
export const Archived = meta.story({ args: { page: { ...d.ferry, notice: d.archived } } });
export const Trash = meta.story({ args: { page: { ...d.ferry, notice: d.removed } } });
export const LongTitle = meta.story({ args: { page: { ...d.ferry, title: d.longTitle } } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
