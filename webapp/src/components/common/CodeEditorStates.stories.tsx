import { expect, fn, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { CodeEditorError, CodeEditorSkeleton } from "./CodeEditorStates";

/**
 * The states the code editor shows while it is not ready.
 */
const meta = preview.meta({
	component: CodeEditorError,
	parameters: { layout: "centered" },
	tags: ["autodocs"],
	args: { error: new Error("Failed to fetch dynamically imported module"), reset: fn() },
	decorators: [
		(Story) => (
			<div className="h-[400px] w-[640px] max-w-full overflow-hidden rounded-md border">
				<Story />
			</div>
		),
	],
});

/** The editor could not load. The script stays in the form; the alert names the way back, and Retry tries once more. */
export const LoadError = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await expect(canvas.getByRole("alert")).toHaveTextContent("The editor could not load");
		await userEvent.click(canvas.getByRole("button", { name: "Retry" }));
		await expect(args.reset).toHaveBeenCalledOnce();
	},
});

/** The editor's lines while it downloads. They appear only after a second, so a fast load shows none. */
export const Loading = meta.story({
	render: () => <CodeEditorSkeleton />,
	play: async ({ canvas, canvasElement }) => {
		await expect(canvas.getByText("Loading the editor…").parentElement).toHaveAttribute(
			"aria-busy",
			"true",
		);
		await waitFor(
			async () => expect(canvasElement.querySelectorAll('[data-slot="skeleton"]')).toHaveLength(4),
			{ timeout: 3000 },
		);
	},
});
