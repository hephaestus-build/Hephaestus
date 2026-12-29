import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { ren, sol, lea } from "@/integrations/figma/foundations/fixtures";
import { VersionHistory } from "@/integrations/figma/items/board/Collaboration";

const meta = preview.meta({
	component: VersionHistory,
	parameters: { layout: "padded" },
	decorators: [caption("VersionHistory")],
	args: {
		versions: [
			{ kind: "named", name: "Offline maps", author: lea, time: "Yesterday" },
			{ kind: "autosave", author: ren, time: "Tuesday" },
		],
	},
});
export const Default = meta.story({});
export const Handoff = meta.story({
	args: { versions: [{ kind: "handoff", status: "COMPLETED", author: sol, time: "Today" }] },
});
export const Empty = meta.story({ args: { versions: [] } });
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
