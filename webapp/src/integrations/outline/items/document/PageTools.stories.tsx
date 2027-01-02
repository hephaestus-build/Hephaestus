import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { PageTools } from "./EditorChrome";

const meta = preview.meta({
	component: PageTools,
	args: examples.PageTools,
	decorators: [
		(Story) => (
			<PartStage name="PageTools">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Reading = meta.story({ args: { mode: "read", publicLink: true } });
export const Draft = meta.story({ args: { mode: "draft", editors: undefined } });
export const NewDraft = meta.story({ args: { mode: "new", editors: undefined } });
export const Mobile = meta.story({ args: { mode: "mobile", editors: undefined } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
