import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { examples } from "@/integrations/outline/foundations/component-fixtures";
import * as d from "@/integrations/outline/foundations/fixtures";
import { PartStage } from "@/integrations/outline/foundations/PartStage";
import { Stateful } from "@/stories/stateful";
import { PublicAccess } from "./PublicAccess";

const meta = preview.meta({
	component: PublicAccess,
	args: examples.PublicAccess,
	decorators: [
		(Story) => (
			<PartStage name="PublicAccess">
				<Story />
			</PartStage>
		),
	],
});
export const Default = meta.story();
export const Private = meta.story({ args: { access: { state: "private" } } });
export const Inherited = meta.story({ args: { access: d.inherited } });
export const Parent = meta.story({
	args: { access: { ...d.inherited, source: "document", title: "East Quay" } },
});
export const Invalid = meta.story({
	args: {
		access: {
			...d.publicLink,
			slug: "East quay!",
			error: "Only lowercase letters, digits and dashes allowed",
		},
	},
});
export const Taken = meta.story({
	args: { access: { ...d.publicLink, error: "This link has already been used." } },
});

export const Editable = meta.story({
	args: { onSlugChange: fn() },
	render: (args) => (
		<Stateful<string> initial={args.access.state === "published" ? args.access.slug : ""}>
			{(value, set) => (
				<PublicAccess
					{...args}
					access={args.access.state === "published" ? { ...args.access, slug: value } : args.access}
					onSlugChange={(next) => {
						set(next);
						args.onSlugChange?.(next);
					}}
				/>
			)}
		</Stateful>
	),
	play: async ({ canvas, userEvent, args }) => {
		const slug = canvas.getByRole("textbox", { name: "Public link" });
		await userEvent.clear(slug);
		await userEvent.type(slug, "last-boat");
		await expect(slug).toHaveValue("last-boat");
		await expect(args.onSlugChange).toHaveBeenLastCalledWith("last-boat");
	},
});
export const Phone = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
