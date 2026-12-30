import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { grammar, notes } from "@/stories/integrations/examples";
import { WorkEmpty } from "./WorkEmpty";

const meta = preview.meta({
	component: WorkEmpty,
	parameters: { layout: "padded" },
	args: { result: { type: "first" } },
});
export const FirstVisit = meta.story();
export const Documents = meta.story({
	args: {
		result: {
			type: "first",
			kind: grammar.kind({ provider: notes.origin.provider, kind: notes.kind }),
		},
	},
});
export const Filtered = meta.story({
	args: { result: { type: "filtered", clear: fn() } },
	play: async ({ canvas, userEvent, args }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Clear filters" }));
		if (args.result.type === "filtered") {
			await expect(args.result.clear).toHaveBeenCalledOnce();
		}
	},
});
