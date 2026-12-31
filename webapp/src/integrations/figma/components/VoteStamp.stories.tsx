import preview from "#.storybook/preview";
import { VoteStamp } from "./VoteStamp";

const meta = preview.meta({
	component: VoteStamp,
	parameters: { layout: "padded" },
	args: { kind: "star" },
});
export const Default = meta.story({});
export const Heart = meta.story({ args: { kind: "heart" } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
