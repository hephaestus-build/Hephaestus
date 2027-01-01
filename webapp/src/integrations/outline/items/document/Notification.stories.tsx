import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { Notification } from "./CommentThread";

const meta = preview.meta({
	component: Notification,
	args: examples.Notification,
	decorators: [
		(Story) => (
			<PartStage name="Notification">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Resolved = meta.story({ args: { action: "resolved", text: undefined } });
export const Mention = meta.story({ args: { action: "mention" } });
export const Group = meta.story({ args: { action: "group" } });
export const Share = meta.story({ args: { action: "share", text: undefined } });
export const Request = meta.story({ args: { action: "access", text: undefined } });

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
