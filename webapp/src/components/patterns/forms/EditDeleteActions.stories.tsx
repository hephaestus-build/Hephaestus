import { expect, fn, screen } from "storybook/test";
import preview from "#.storybook/preview";

import { EditDeleteActions } from "./EditDeleteActions";

const meta = preview.meta({
	component: EditDeleteActions,
	parameters: { layout: "centered" },
	args: { name: "Local Llama", onEdit: fn(), onDelete: fn() },
});

/** Tab identifies each action and its subject. Escape dismisses the hint without moving focus. */
export const Default = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		const edit = canvas.getByRole("button", { name: "Edit Local Llama" });
		const { right, top, height } = edit.getBoundingClientRect();
		const edge = document.elementFromPoint(right - 1, top + height / 2);
		await expect(edge?.closest("button")).toBe(edit);
		await userEvent.tab();
		await expect(edit).toHaveFocus();
		await expect(await screen.findByRole("tooltip")).toHaveTextContent("Edit Local Llama");
		await userEvent.keyboard("{Escape}");
		await expect(edit).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await expect(args.onEdit).toHaveBeenCalledOnce();
		await expect(args.onDelete).not.toHaveBeenCalled();
		await userEvent.tab();
		await expect(canvas.getByRole("button", { name: "Delete Local Llama" })).toHaveFocus();
		await userEvent.keyboard(" ");
		await expect(args.onDelete).toHaveBeenCalledOnce();
	},
});

/** A request for this row locks both actions. */
export const Disabled = meta.story({
	args: { disabled: true },
	play: async ({ canvas, args, userEvent }) => {
		for (const action of ["Edit", "Delete"]) {
			const button = canvas.getByRole("button", { name: `${action} Local Llama` });
			await userEvent.tab();
			await expect(button).toHaveFocus();
			await expect(button).toHaveAttribute("aria-disabled", "true");
			await userEvent.keyboard("{Enter} ");
		}
		await expect(args.onEdit).not.toHaveBeenCalled();
		await expect(args.onDelete).not.toHaveBeenCalled();
	},
});

/** A dependency blocks deletion. The explanation stays available and Edit still works. */
export const DeleteBlocked = meta.story({
	args: { deleteBlockedBy: "model-dependency" },
	render: (args) => (
		<>
			<p id={args.deleteBlockedBy}>Remove the models on this connection first.</p>
			<EditDeleteActions {...args} />
		</>
	),
	play: async ({ canvas, args, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Edit Local Llama" }));
		await expect(args.onEdit).toHaveBeenCalledOnce();
		const remove = canvas.getByRole("button", { name: "Delete Local Llama" });
		await userEvent.tab();
		await expect(remove).toHaveFocus();
		await expect(remove).toHaveAccessibleDescription("Remove the models on this connection first.");
		await expect(remove).toHaveAttribute("aria-disabled", "true");
		await userEvent.keyboard("{Enter}");
		await expect(args.onDelete).not.toHaveBeenCalled();
	},
});
