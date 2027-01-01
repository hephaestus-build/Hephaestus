import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { ItemReference } from "@/integrations/items/ItemReference";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import * as d from "@/integrations/outline/foundations/fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { referenceExample } from "@/integrations/outline/foundations/reference-fixtures";
import { expectNoPageOverflow } from "@/stories/reflow";
import { DocumentRow } from "./DocumentRow";

const meta = preview.meta({
	component: DocumentRow,
	args: examples.Row,
	render: (args) => (
		<PartStage name="Row">
			<DocumentRow {...args} />
		</PartStage>
	),
});

const renderReference = () => (
	<div className="mx-auto max-w-2xl min-w-0 text-sm">
		<ItemReference {...referenceExample("rich")} />
	</div>
);
export const Default = meta.story({
	render: renderReference,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Crossing the river")).toBeVisible();
		canvas.getByText("Published");
		await expectNoPageOverflow();
	},
});
export const Light = meta.story({ render: renderReference, globals: { theme: "light" } });
export const Dark = meta.story({ render: renderReference, globals: { theme: "dark" } });
export const Phone = meta.story({
	render: renderReference,
	globals: { theme: "dark", viewport: { value: "reflow" } },
	play: async () => {
		await expectNoPageOverflow();
	},
});
export const InOutline = meta.story();

export const Draft = meta.story({
	args: { item: { title: "Low tide", draft: true, empty: true } },
});
export const LongTitle = meta.story({ args: { item: { ...d.row, title: d.longTitle } } });
export const RightToLeft = meta.story({
	args: { item: { title: "آخر عبّارة", collection: "دليل الميناء" } },
});

export const DocumentOnPhone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	play: async ({ canvas }) => {
		await expectNoPageOverflow();
		const details = canvas.getByRole("group", { name: "Document details" });
		await expect(details.scrollWidth).toBeLessThanOrEqual(details.clientWidth + 1);
		await expect(details).toHaveTextContent("2 of 3 tasks");
	},
});
