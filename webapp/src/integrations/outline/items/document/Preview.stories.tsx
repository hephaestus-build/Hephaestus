import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { ItemReference } from "@/integrations/items/ItemReference";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import * as d from "@/integrations/outline/foundations/fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { referenceExample } from "@/integrations/outline/foundations/reference-fixtures";
import { expectNoPageOverflow } from "@/stories/reflow";
import { NativePreview } from "./Preview";

const meta = preview.meta({
	component: NativePreview,
	args: examples.Preview,
	render: (args) => (
		<PartStage name="Preview">
			<NativePreview {...args} />
		</PartStage>
	),
});

const renderReference = () => (
	<div className="mx-auto max-w-2xl min-w-0 text-sm">
		<ItemReference {...referenceExample("preview")} />
	</div>
);
export const Default = meta.story({
	render: renderReference,
	play: async ({ canvas }) => {
		await expect(await canvas.findByRole("heading", { name: "Crossing the river" })).toBeVisible();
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
export const InOutline = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Mira Vale")).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});

export const Draft = meta.story({
	args: { to: { ...d.reference, state: { code: "DRAFT", name: "Draft" } } },
});
export const Published = meta.story({
	args: { to: { ...d.reference, state: { code: "PUBLISHED", name: "Published" } } },
});
export const LongTitle = meta.story({ args: { to: { ...d.reference, title: d.longTitle } } });
export const Compact = meta.story({ args: { register: "compact" } });
export const Removed = meta.story({ args: { to: { ...d.reference, availability: "REMOVED" } } });
export const Collection = meta.story({ args: { to: d.reference.place, facts: undefined } });
export const WithoutAccess = meta.story({
	args: { to: { ...d.reference, path: "Hidden", place: { availability: "UNAVAILABLE" } } },
});

export const DocumentOnPhone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
});
