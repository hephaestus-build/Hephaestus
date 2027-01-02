import preview from "#.storybook/preview";
import { State } from "@/integrations/figma/examples/Design";
import { caption } from "@/integrations/figma/foundations/caption";
import { fileStates, commentStates } from "./states";

const meta = preview.meta({
	component: State,
	parameters: { layout: "padded" },
	decorators: [caption("State")],
	args: { value: fileStates.TRASH },
});
export const Default = meta.story({});
export const Drafts = meta.story({ args: { value: fileStates.DRAFTS } });
export const Folder = meta.story({ args: { value: fileStates.FOLDER } });
export const Deleted = meta.story({ args: { value: fileStates.DELETED } });
export const Comment = meta.story({ args: { value: commentStates.RESOLVED } });
export const Compact = meta.story({ args: { register: "compact" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
