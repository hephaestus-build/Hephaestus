import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { trailFile, jamFile } from "@/integrations/figma/foundations/fixtures";
import { FileCard } from "./Design";
import { CopperPass } from "./trail";

const meta = preview.meta({
	component: FileCard,
	parameters: { layout: "padded" },
	decorators: [caption("FileCard")],
	args: { file: trailFile, children: <CopperPass /> },
});
export const Default = meta.story({});
export const NoCover = meta.story({ args: { file: jamFile, children: undefined } });
export const Compact = meta.story({ args: { register: "compact" } });
export const Unstarred = meta.story({
	args: { file: { ...trailFile, starred: false, branches: 0 } },
});
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
