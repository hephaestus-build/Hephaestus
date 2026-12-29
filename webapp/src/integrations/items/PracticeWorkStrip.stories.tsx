import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { PracticeWorkStrip } from "@/integrations/items/PracticeWorkStrip";
import { exampleReference } from "@/stories/integrations/test-data";

const work = exampleReference({
	provider: "GITHUB",
	kind: "scm.pull_request",
	id: "91",
	nativeLabel: "#91",
});
const meta = preview.meta({
	component: PracticeWorkStrip,
	parameters: { layout: "padded" },
	args: {
		openHistory: <a href="#practice-history">Work reviewed for this practice</a>,
		onOpenResult: fn(),
		marks: [
			{ id: "1", work, at: new Date("2026-10-01T12:00:00Z"), outcome: "NOT_MET" },
			{
				id: "2",
				work,
				at: new Date("2026-10-02T12:00:00Z"),
				outcome: "COULD_NOT_DETERMINE",
			},
			{ id: "3", work, at: new Date("2026-10-03T12:00:00Z"), outcome: "MET" },
		],
	},
});

export const LatestReviews = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("list", { name: /latest reviews/iu })).toBeVisible();
		await expect(canvas.getByRole("link", { name: /work reviewed/iu })).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /#91 .* not met/iu }));
		await expect(args.onOpenResult).toHaveBeenCalledWith("1");
	},
});

export const Empty = meta.story({
	args: { marks: [] },
	play: async ({ canvas }) => {
		await expect(canvas.queryByRole("list")).not.toBeInTheDocument();
	},
});
