import { checkPattern } from "@ui-sdk/core/testing";
import { expect, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import {
	Dialog,
	DialogBody,
	DialogContent,
	DialogDescription,
	DialogFooter,
	DialogHeader,
	DialogTitle,
	DialogTrigger,
} from "@/components/ui/dialog";
import { Input } from "@/components/ui/input";

const meta = preview.meta({
	component: DialogContent,
	tags: ["autodocs"],
	parameters: {
		layout: "centered",
		docs: {
			description: {
				component: `Use a dialog for one short task that keeps the current page in reach. Use AlertDialog for an irreversible decision. Give a multi-step workflow its own route.

### Anatomy
Dialog connects Trigger and Content. Header holds the Title and Description that name and describe the dialog. Body scrolls between Header and Footer and gives the first field keyboard focus. For a submit action, wrap those three parts in DialogForm.

**Do** give the task a specific title such as “Copy workspace link”. **Don't** make someone guess what “Details” contains. If you hide the corner close button, keep a visible way to close the dialog.

[UI SDK Dialog](https://ui-sdk.dev/docs/react/components/dialog) · [WAI-ARIA modal dialog pattern](https://www.w3.org/WAI/ARIA/apg/patterns/dialog-modal/)`,
			},
		},
	},
	args: { motion: "default", showCloseButton: true },
	render: (args) => (
		<Dialog>
			<DialogTrigger render={<Button variant="outline" />}>Share workspace</DialogTrigger>
			<DialogContent {...args}>
				<DialogHeader>
					<DialogTitle>Copy workspace link</DialogTitle>
					<DialogDescription>Only workspace members can open this link.</DialogDescription>
				</DialogHeader>
				<DialogBody>
					<Input
						aria-label="Workspace link"
						readOnly
						value="https://example.org/workspaces/atlas"
						onFocus={(event) => event.currentTarget.select()}
					/>
				</DialogBody>
				{args.showCloseButton === false && <DialogFooter showCloseButton />}
			</DialogContent>
		</Dialog>
	),
});

export const Default = meta.story();

export const Keyboard = meta.story({
	play: async ({ canvas, userEvent }) => {
		const trigger = canvas.getByRole("button", { name: "Share workspace" });
		await userEvent.tab();
		await expect(trigger).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		const dialog = await screen.findByRole("dialog", { name: "Copy workspace link" });
		await expect(dialog).toHaveAccessibleDescription("Only workspace members can open this link.");
		await expect(dialog).toHaveAttribute("data-open");
		await checkPattern(dialog, "dialog");
		await waitFor(async () =>
			expect(within(dialog).getByRole("textbox", { name: "Workspace link" })).toHaveFocus(),
		);
		await userEvent.tab();
		await expect(within(dialog).getByRole("button", { name: "Close" })).toHaveFocus();
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(trigger).toHaveFocus());
		await expect(screen.queryByRole("dialog")).toBeNull();
	},
});

export const Open = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Share workspace" }));
		await expect(await screen.findByRole("dialog", { name: "Copy workspace link" })).toBeVisible();
	},
});
export const WithoutMotion = meta.story({ ...Open.input, args: { motion: "none" } });
export const FooterClose = meta.story({ ...Open.input, args: { showCloseButton: false } });
export const Dark = meta.story({ ...Open.input, globals: { theme: "dark" } });
export const Reflow = meta.story({
	...FooterClose.input,
	globals: { viewport: { value: "reflow" } },
});
