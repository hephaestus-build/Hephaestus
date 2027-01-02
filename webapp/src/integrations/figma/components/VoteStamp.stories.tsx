import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { VoteStamp } from "./VoteStamp";

const meta = preview.meta({
	component: VoteStamp,
	parameters: { layout: "padded" },
	decorators: [caption("VoteStamp")],
	args: { kind: "star" },
});
export const Default = meta.story({});
export const Heart = meta.story({ args: { kind: "heart" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
