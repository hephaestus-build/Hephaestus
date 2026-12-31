import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import type { Register } from "@/integrations/define-integration";
import { GitLabEvidence } from "@/integrations/gitlab/components/Preview";
import * as x from "@/integrations/gitlab/foundations/fixtures";
import { referenceExample } from "@/integrations/gitlab/foundations/reference-fixtures";
import { ItemReference } from "@/integrations/items/ItemReference";

const lineCommentExample = (r: Register) => <GitLabEvidence {...x.evidence} register={r} />;

/** Check a review comment against the lines it refers to in the diff. */
const meta = preview.meta({
	component: ItemReference,
	args: referenceExample("evidence"),
	parameters: { layout: "padded" },
	render: (args) => <ItemReference {...args} />,
});
export const Default = meta.story();
export const Light = meta.story({ globals: { theme: "light" } });
export const Dark = meta.story({ globals: { theme: "dark" } });
export const Phone = meta.story({ globals: { viewport: { value: "reflow" } } });

export const LineComment = meta.story({
	render: () => lineCommentExample("native"),
	play: async ({ canvas }) => {
		await expect(canvas.getByText("@remy")).toBeVisible();
		await expect(canvas.getByText("Remy Ives")).toBeVisible();
		await expect(canvas.getByText("+41")).toBeVisible();
		const comment = canvas.getByText(/A space before/u);
		await expect(comment).toBeVisible();
		await expect(canvas.getByRole("img", { name: "New line 41" })).toBeVisible();
		await expect(canvas.getByText(/tokenize\(query\)/u)).toAppearBefore(comment);
		await expect(comment).toAppearBefore(canvas.getByText("}"));
	},
});
export const LineCommentPhone = meta.story({
	globals: { viewport: { value: "reflow" }, theme: "dark" },
	render: () => lineCommentExample("compact"),
});
