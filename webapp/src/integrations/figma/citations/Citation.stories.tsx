import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import type { NativeProps } from "@/domain/integrations/contract/native";
import { ItemReference } from "@/domain/items/ItemReference";
import { caption } from "@/integrations/figma/foundations/caption";
import { boardExample, snapshot, commentExample } from "@/integrations/figma/foundations/fixtures";
import { boardLink, boardReference } from "@/integrations/figma/foundations/reference-fixtures";
import { NativeEvidence } from "@/integrations/figma/items/board/Preview";

const meta = preview.meta({
	component: NativeEvidence,
	parameters: { layout: "padded" },
	decorators: [caption("NativeEvidence")],
	args: { ...boardExample },
});
const linked = {
	args: boardLink,
	render: (args: NativeProps) => <ItemReference {...boardReference("evidence", args)} />,
};
export const Default = meta.story(linked);
export const Light = meta.story({ ...linked, globals: { theme: "light" } });
export const Dark = meta.story({ ...linked, globals: { theme: "dark" } });
export const Phone = meta.story({ ...linked, globals: { viewport: { value: "reflow" } } });
export const Board = meta.story({});
export const TextOnly = meta.story({ args: { ...snapshot } });
export const Comment = meta.story({
	args: { ...commentExample },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Ren")).toBeVisible();
		await expect(canvas.getByText("1 reply")).toBeVisible();
		await expect(canvas.getByText(commentExample.facts.evidence.text)).toBeVisible();
	},
});
export const UnavailableAuthor = meta.story({
	args: {
		...commentExample,
		facts: {
			evidence: commentExample.facts.evidence,
			people: [
				{
					role: { code: "COMMENT_AUTHOR", name: "Comment author" },
					person: { availability: "UNAVAILABLE" },
				},
			],
		},
	},
	play: async ({ canvas }) => {
		await expect(canvas.queryByText("Ren")).toBeNull();
		await expect(canvas.getByText(commentExample.facts.evidence.text)).toBeVisible();
	},
});
/** The board is gone from Figma. One sentence stands in place of the excerpt. */
export const Removed = meta.story({
	render: () => (
		<ItemReference
			to={{ ...snapshot.to, availability: "REMOVED" }}
			level="evidence"
			facts={snapshot.facts}
		/>
	),
	play: async ({ canvas }) => {
		await expect(await canvas.findByText("Excerpt unavailable")).toBeVisible();
	},
});
export const NoEvidence = meta.story({ args: { facts: {} } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
