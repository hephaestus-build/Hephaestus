import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { FolderRow } from "./FolderRow";

const meta = preview.meta({
	component: FolderRow,
	parameters: { layout: "padded" },
	decorators: [caption("FolderRow")],
	args: {
		folder: {
			name: "Map symbols",
			access: "inherited",
			parent: "Navigation",
			color: "green",
			count: 4,
		},
	},
});
export const Default = meta.story({});
export const Limited = meta.story({
	args: { folder: { name: "Research", access: "limited", color: "violet" } },
});
export const NoFiles = meta.story({
	args: { folder: { name: "Archive", access: "inherited", count: 0 } },
});
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
