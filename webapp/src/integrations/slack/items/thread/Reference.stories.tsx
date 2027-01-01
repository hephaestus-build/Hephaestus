import preview from "#.storybook/preview";
import { ItemReference } from "@/integrations/items/ItemReference";
import { partDocs } from "@/integrations/slack/foundations/Lifecycle/notes";
import { messageReference } from "./reference-fixtures";

const meta = preview.meta({
	component: ItemReference,
	args: messageReference("short"),
	parameters: { layout: "padded", docs: partDocs("Reference") },
	render: (args) => (
		<p className="text-sm">
			Nell explained the change in <ItemReference {...args} />.
		</p>
	),
});
export const Default = meta.story();
export const Light = meta.story({ globals: { theme: "light" } });
export const Dark = meta.story({ globals: { theme: "dark" } });
export const Reflow = meta.story({ globals: { viewport: { value: "reflow" } } });
