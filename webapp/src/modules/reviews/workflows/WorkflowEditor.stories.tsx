import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";
import { APPLE } from "@/app/shell/keyboard-shortcuts";
import { WorkflowEditor } from "./WorkflowEditor";

const meta = preview.meta({
	component: WorkflowEditor,
	args: { source: "const count = 1;\nconst total = count;", onLine: fn() },
});
export const ReadOnly = meta.story({
	args: { selection: { line: 2 } },
	play: async ({ args }) => {
		await expect(args.onLine).toHaveBeenCalledWith(2);
	},
});
export const Changes = meta.story({ args: { original: "const count = 2;" } });
export const Edit = meta.story({
	args: { onEdit: fn() },
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByLabelText("Workflow source"));
		await userEvent.keyboard("x");
		await expect(args.onEdit).toHaveBeenCalledWith(expect.stringContaining("x"));
		await userEvent.keyboard(APPLE ? "{Meta>}z{/Meta}" : "{Control>}z{/Control}");
		await expect(args.onEdit).toHaveBeenLastCalledWith(args.source);
		await userEvent.keyboard(APPLE ? "{Meta>}{Shift>}z{/Shift}{/Meta}" : "{Control>}y{/Control}");
		await expect(args.onEdit).toHaveBeenLastCalledWith(expect.stringContaining("x"));
	},
});

export const CompileError = meta.story({
	args: {
		source: 'const count = 1;\nopen("titel");',
		diagnostic: { line: 2, message: 'Unknown name "titel". Choose from title, body.' },
		onEdit: fn(),
	},
	play: async ({ canvas, userEvent }) => {
		await expect(await canvas.findByRole("alert")).toHaveTextContent(
			'Line 2 · Unknown name "titel". Choose from title, body.',
		);
		await userEvent.click(canvas.getByLabelText("Workflow source"));
		await userEvent.keyboard("x");
		await expect(canvas.queryByRole("alert")).toBeNull();
	},
});
