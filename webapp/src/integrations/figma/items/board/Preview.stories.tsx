import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import type { NativeProps } from "@/domain/integrations/contract/native";
import { ItemReference } from "@/domain/items/ItemReference";
import { caption } from "@/integrations/figma/foundations/caption";
import { snapshot, framePreview, commentExample } from "@/integrations/figma/foundations/fixtures";
import { boardLink, boardReference } from "@/integrations/figma/foundations/reference-fixtures";
import { NativePreview } from "./Preview";

const meta = preview.meta({
	component: NativePreview,
	parameters: { layout: "padded" },
	decorators: [caption("NativePreview")],
	args: { ...framePreview },
});
const linked = {
	args: boardLink,
	render: (args: NativeProps) => <ItemReference {...boardReference("preview", args)} />,
};
export const Default = meta.story(linked);
export const Light = meta.story({ ...linked, globals: { theme: "light" } });
export const Dark = meta.story({ ...linked, globals: { theme: "dark" } });
export const Phone = meta.story({ ...linked, globals: { viewport: { value: "reflow" } } });
export const Frame = meta.story({
	play: async ({ canvas }) => {
		await expect(canvas.getByText("Sol")).toBeVisible();
		await expect(canvas.queryByRole("button")).toBeNull();
	},
});
export const Board = meta.story({ args: { ...snapshot } });
export const Comment = meta.story({ args: { ...commentExample } });
export const UnavailableFile = meta.story({
	args: { to: { ...framePreview.to, place: { availability: "UNAVAILABLE" } } },
});
export const Removed = meta.story({ args: { to: { ...snapshot.to, availability: "REMOVED" } } });
export const Unknown = meta.story({
	args: { to: { ...snapshot.to, state: { code: "OTHER", name: "Status unknown" } } },
});
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
