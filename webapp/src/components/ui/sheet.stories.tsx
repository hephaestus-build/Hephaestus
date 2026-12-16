import { checkPattern } from "@ui-sdk/core/testing";
import { expect, fn, screen, waitFor } from "storybook/test";
import preview from "#.storybook/preview";
import { Button } from "@/components/ui/button";
import {
	Sheet,
	SheetTrigger,
	SheetClose,
	SheetContent,
	SheetHeader,
	SheetFooter,
	SheetTitle,
	SheetDescription,
} from "@/components/ui/sheet";
import { expectSettledVisible, expectDismissed } from "@/stories/overlay";
import { expectNoPageOverflow } from "@/stories/reflow";

const meta = preview.meta({
	component: Sheet,
	subcomponents: {
		SheetTrigger,
		SheetClose,
		SheetContent,
		SheetHeader,
		SheetFooter,
		SheetTitle,
		SheetDescription,
	},
	tags: ["autodocs"],
	args: { onOpenChange: fn() },
	render: (args) => <Access {...args} />,
});
function Access({
	side,
	showCloseButton,
	...props
}: React.ComponentProps<typeof Sheet> &
	Pick<React.ComponentProps<typeof SheetContent>, "side" | "showCloseButton">) {
	return (
		<Sheet {...props}>
			<SheetTrigger render={<Button />}>Check access</SheetTrigger>
			<SheetContent side={side} showCloseButton={showCloseButton}>
				<SheetHeader>
					<SheetTitle>Workspace access</SheetTitle>
					<SheetDescription>Only members can open links to this workspace.</SheetDescription>
				</SheetHeader>
				<SheetFooter>
					<SheetClose render={<Button />}>Done</SheetClose>
				</SheetFooter>
			</SheetContent>
		</Sheet>
	);
}
async function panel() {
	const dialog = await screen.findByRole("dialog", { name: "Workspace access" });
	await expectSettledVisible(dialog);
	return dialog;
}
/** The right panel takes focus and keeps it inside as Tab cycles through both buttons. */
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Check access" }));
		const dialog = await panel();
		await waitFor(async () => expect(dialog.contains(document.activeElement)).toBe(true));
		for (const key of ["{Tab}", "{Tab}", "{Shift>}{Tab}{/Shift}"]) {
			await userEvent.keyboard(key);
			await expect(dialog.contains(document.activeElement)).toBe(true);
		}
		await expect(dialog).toHaveAttribute("data-side", "right");
		await expect(dialog).toHaveAccessibleDescription(
			"Only members can open links to this workspace.",
		);
		await checkPattern(dialog, "dialog");
	},
});
/** Escape closes the panel and returns focus to the button. */
export const Keyboard = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		const trigger = canvas.getByRole("button", { name: "Check access" });
		await userEvent.tab();
		await expect(trigger).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		await panel();
		await userEvent.keyboard("{Escape}");
		await expectDismissed();
		await expect(args.onOpenChange).toHaveBeenLastCalledWith(
			false,
			expect.objectContaining({ reason: "escape-key" }),
		);
		await waitFor(async () => expect(trigger).toHaveFocus());
	},
});
/** The panel opens from the left edge. */
export const Left = meta.story({
	render: (args) => <Access {...args} side="left" />,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Check access" }));
		await expect(await panel()).toHaveAttribute("data-side", "left");
	},
});
/** The panel opens from the top edge. */
export const Top = meta.story({
	render: (args) => <Access {...args} side="top" />,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Check access" }));
		await expect(await panel()).toHaveAttribute("data-side", "top");
	},
});
/** The panel opens from the bottom edge. */
export const Bottom = meta.story({
	render: (args) => <Access {...args} side="bottom" />,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Check access" }));
		await expect(await panel()).toHaveAttribute("data-side", "bottom");
	},
});
/** Done dismisses the panel when the corner button is hidden. */
export const FooterClose = meta.story({
	render: (args) => <Access {...args} showCloseButton={false} />,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Check access" }));
		await panel();
		await expect(screen.queryByRole("button", { name: "Close" })).toBeNull();
		await userEvent.click(screen.getByRole("button", { name: "Done" }));
		await expectDismissed();
	},
});
/** The title and actions fit on a narrow screen. */
export const Reflow = meta.story({
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Check access" }));
		await panel();
		await expectNoPageOverflow();
	},
});
/** The backdrop leaves the dark panel distinct. */
export const DarkMode = meta.story({ ...Default.input, globals: { theme: "dark" } });
