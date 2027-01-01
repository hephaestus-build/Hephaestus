import { expect } from "storybook/test";
import preview from "#.storybook/preview";
import { caption } from "@/integrations/figma/foundations/caption";
import { notes, results, prompt, voting } from "@/integrations/figma/foundations/fixtures";
import { VotingSession } from "@/integrations/figma/items/board/FigJam";

const meta = preview.meta({
	component: VotingSession,
	parameters: { layout: "padded" },
	decorators: [caption("VotingSession")],
	args: { session: results },
});
export const Default = meta.story({});
export const NewVote = meta.story({ args: { session: { ...prompt, phase: "setup" } } });
export const Voting = meta.story({ args: { session: voting } });
export const Compact = meta.story({ args: { register: "compact" } });
export const TotalsOnly = meta.story({
	args: { session: { ...prompt, phase: "results", options: [{ note: notes[0], votes: 7 }] } },
	play: async ({ canvas }) => {
		await expect(canvas.getByText("7 votes")).toBeVisible();
		await expect(canvas.queryByText("Vote")).toBeNull();
	},
});
export const NoVotes = meta.story({
	args: { session: { ...prompt, phase: "results", options: [{ note: notes[0], votes: 0 }] } },
});
export const Narrow = meta.story({ globals: { viewport: { value: "reflow" }, theme: "dark" } });
