import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { NoticeMenu } from "./EditorChrome";

const meta = preview.meta({
	component: NoticeMenu,
	args: examples.NoticeMenu,
	decorators: [
		(Story) => (
			<PartStage name="NoticeMenu">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
