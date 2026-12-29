import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { lea } from "@/integrations/figma/foundations/fixtures";
import { VoteWheel } from "./VoteWheel";

const meta = preview.meta({
	component: VoteWheel,
	parameters: { layout: "padded" },
	decorators: [caption("VoteWheel")],
	args: { remaining: 3, voter: lea },
});
export const Default = meta.story({});
export const OneLeft = meta.story({ args: { remaining: 1 } });
export const AllUsed = meta.story({
	args: { remaining: 0 },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("I’m done")).toBeVisible();
	},
});
export const NoVoter = meta.story({ args: { voter: undefined } });
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
