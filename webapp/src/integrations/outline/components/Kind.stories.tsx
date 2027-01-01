import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { presentation } from "@/integrations/items/presentation";
import { adapter } from "@/integrations/outline/artwork";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import { reference } from "@/integrations/outline/foundations/fixtures";
import { Document, Publish } from "@/integrations/outline/foundations/glyphs";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { Kind } from "./Kind";

const meta = preview.meta({
	component: Kind,
	args: examples.Kind,
	decorators: [
		(Story) => (
			<PartStage name="Kind">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Collection = meta.story({ args: { kind: "docs.collection", label: "Collection" } });
export const Revision = meta.story({ args: { kind: "docs.revision", label: "Revision" } });
export const Comment = meta.story({ args: { kind: "docs.comment", label: "Comment" } });
export const Template = meta.story({ args: { kind: "docs.template", label: "Template" } });
export const Unknown = meta.story({ args: { kind: "unknown", label: "New work kind" } });

export const PublishedDocument = meta.story({
	play: async ({ canvas }) => {
		canvas.getByText("Document");
		// Storybook wraps function arguments to matchers. Compare the glyphs first.
		await expect(Object.is(adapter.kind("outline.document"), Document)).toBe(true);
		const published = presentation(
			{
				...reference,
				state: { code: "PUBLISHED", name: "Published" },
			},
			adapter,
		);
		await expect(Object.is(published.icon, Document)).toBe(true);
		await expect(Object.is(published.mark, adapter.mark)).toBe(true);
		await expect(adapter.kind("unknown")).toBeUndefined();
		await expect(Object.is(adapter.state("outline.document", "PUBLISHED")?.icon, Publish)).toBe(
			true,
		);
		await expect(adapter.state("docs.comment", "PUBLISHED")).toBeUndefined();
	},
});
export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
