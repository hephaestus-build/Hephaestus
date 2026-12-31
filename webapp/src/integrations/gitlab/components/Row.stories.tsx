import preview from "#.storybook/preview";
import { referenceExample } from "@/integrations/gitlab/foundations/reference-fixtures";
import { ItemReference } from "@/integrations/items/ItemReference";

/** Use a work row to compare the title, project, people and pipeline results in a list. */
const meta = preview.meta({
	component: ItemReference,
	args: referenceExample("rich"),
	parameters: { layout: "padded" },
	render: (args) => <ItemReference {...args} />,
});
export const Default = meta.story();
export const Light = meta.story({ globals: { theme: "light" } });
export const Dark = meta.story({ globals: { theme: "dark" } });
export const Phone = meta.story({ globals: { viewport: { value: "reflow" } } });
