import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { ItemReference } from "@/integrations/items/ItemReference";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import * as d from "@/integrations/outline/foundations/fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { referenceExample } from "@/integrations/outline/foundations/reference-fixtures";
import { expectNoPageOverflow } from "@/stories/reflow";
import { ReferencePage } from "./Preview";

const meta = preview.meta({
	component: ReferencePage,
	args: examples.Reference,
	render: (args) => (
		<PartStage name="Reference">
			<ReferencePage {...args} />
		</PartStage>
	),
});

const renderReference = () => (
	<div className="mx-auto max-w-2xl min-w-0 text-sm">
		<p>
			Before you leave, check the route in <ItemReference {...referenceExample("short")} />.
		</p>
	</div>
);
export const Default = meta.story({
	render: renderReference,
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Crossing the river")).toBeVisible();
		canvas.getByText(/Before you leave/u);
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

export const NoAuthor = meta.story({ args: { facts: undefined } });
export const Removed = meta.story({ args: { to: { ...d.reference, availability: "REMOVED" } } });
export const UnavailableCollection = meta.story({
	args: { to: { ...d.reference, place: { availability: "UNAVAILABLE" }, path: "Stale title" } },
});
export const DocumentOnPhone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
});
