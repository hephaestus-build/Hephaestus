import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { ItemReference } from "@/integrations/items/ItemReference";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import * as d from "@/integrations/outline/foundations/fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { referenceExample } from "@/integrations/outline/foundations/reference-fixtures";
import { NativeEvidence } from "@/integrations/outline/items/document/Preview";
import { expectNoPageOverflow } from "@/stories/reflow";

const meta = preview.meta({
	component: NativeEvidence,
	args: examples.Evidence,
	render: (args) => (
		<PartStage name="Evidence">
			<NativeEvidence {...args} />
		</PartStage>
	),
});

const renderReference = () => (
	<div className="mx-auto max-w-2xl min-w-0 text-sm">
		<ItemReference {...referenceExample("evidence")} />
	</div>
);
export const Default = meta.story({
	render: renderReference,
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Crossing the river")).toBeVisible();
		canvas.getByText("At high tide, take the steps beside the bridge.", { selector: "mark" });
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

export const Comment = meta.story({
	args: { facts: { evidence: { kind: "comment", text: d.question.root.text } } },
});
export const NoExcerpt = meta.story({ args: { facts: undefined } });
export const Quoted = meta.story({
	args: { facts: { ...d.evidence, evidence: { ...d.evidence.evidence, quote: d.excerpt.quote } } },
});
export const Compact = meta.story({ args: { register: "compact" } });
/** The document is gone from Outline. One sentence stands in place of the passage. */
export const Removed = meta.story({
	render: () => (
		<div className="mx-auto max-w-2xl min-w-0 text-sm">
			<ItemReference
				to={{ ...d.reference, availability: "REMOVED" }}
				level="evidence"
				facts={d.evidence}
			/>
		</div>
	),
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Excerpt unavailable")).toBeVisible();
	},
});

export const DocumentOnPhone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
});
