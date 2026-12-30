import { expect } from "storybook/test";
import preview from "#.storybook/preview";

import { expectNoPageOverflow } from "@/stories/reflow";
import { BoardResultEvidence } from "./ResultEvidence";

import { board } from "./fixtures";
import { BoardEvidenceReaderContext, type BoardReaderProps } from "./readers";

function Editor({ children }: BoardReaderProps) {
	return children({ status: "ready", piece: board });
}

const meta = preview.meta({
	component: BoardResultEvidence,
	parameters: { layout: "padded" },
	args: {
		boardKey: "6b1c56cc-3759-472c-9bb0-171a123829c9",
		reviewId: "18585b46-bdf2-474f-8afb-c720765dc8a1",
		resultId: "e62ccf79-d064-4ad0-9c2a-a3683f8fc904",
		index: 0,
	},
	decorators: [
		(Story) => (
			<BoardEvidenceReaderContext
				value={{ workspaceSlug: "harbor", reader: "editor", auth: () => "", Reader: Editor }}
			>
				<div className="mx-auto max-w-2xl">
					<Story />
				</div>
			</BoardEvidenceReaderContext>
		),
	],
});

/** Use the observation ID as the result ID, with the index in its list of citations. */
export const EditorOnly = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.queryByText("Night service")).toBeNull();
		await userEvent.click(canvas.getByRole("button", { name: "Show board selection 1" }));
		await expect(await canvas.findByText("Night service")).toBeVisible();
		await expectNoPageOverflow();
	},
});

export const Phone = meta.story({
	...EditorOnly.input,
	globals: { theme: "dark", viewport: { value: "reflow" } },
});
