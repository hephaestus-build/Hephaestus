import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { DocumentCommands } from "./EditorChrome";

const meta = preview.meta({
	component: DocumentCommands,
	args: examples.DocumentCommands,
	decorators: [
		(Story) => (
			<PartStage name="DocumentCommands">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Starred = meta.story({ args: { starred: true } });
export const Subscribed = meta.story({ args: { subscribed: true } });
export const Both = meta.story({ args: { starred: true, subscribed: true } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
