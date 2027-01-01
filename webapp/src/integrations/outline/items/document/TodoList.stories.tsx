import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import * as d from "@/integrations/outline/foundations/fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { TodoList } from "./EditorBlocks";

const meta = preview.meta({
	component: TodoList,
	args: examples.TodoList,
	decorators: [
		(Story) => (
			<PartStage name="TodoList">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const AllDone = meta.story({
	args: { items: d.tasks.map((item) => ({ ...item, done: true })) },
});
export const Open = meta.story({
	args: { items: d.tasks.map((item) => ({ ...item, done: false })) },
});

export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
