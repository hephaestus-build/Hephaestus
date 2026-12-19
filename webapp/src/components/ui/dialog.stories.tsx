import { checkPattern } from "@ui-sdk/core/testing";
import type { ComponentProps } from "react";
import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import {
	Dialog,
	DialogClose,
	DialogForm,
	DialogBody,
	DialogContent,
	DialogDescription,
	DialogFooter,
	DialogHeader,
	DialogTitle,
	DialogTrigger,
} from "@/components/ui/dialog";
import { Input } from "@/components/ui/input";

function ShareWorkspace({
	content,
	...props
}: ComponentProps<typeof Dialog> & { content?: ComponentProps<typeof DialogContent> }) {
	return (
		<Dialog {...props}>
			<DialogTrigger render={<Button variant="outline" />}>Share workspace</DialogTrigger>
			<DialogContent {...content}>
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
				{content?.showCloseButton === false && <DialogFooter showCloseButton />}
			</DialogContent>
		</Dialog>
	);
}

const meta = preview.meta({
	component: Dialog,
	subcomponents: {
		DialogBody,
		DialogClose,
		DialogContent,
		DialogDescription,
		DialogFooter,
		DialogForm,
		DialogHeader,
		DialogTitle,
		DialogTrigger,
	},
	tags: ["autodocs"],
	parameters: { layout: "centered" },
	args: { onOpenChange: fn() },
	render: (args) => <ShareWorkspace {...args} />,
});

/** The open dialog follows the WAI-ARIA dialog pattern. */
export const Default = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Share workspace" }));
		const dialog = await screen.findByRole("dialog");
		await waitFor(async () => expect(dialog.contains(document.activeElement)).toBe(true));
		await checkPattern(dialog, "dialog");
	},
});

/** Escape restores focus and reports why the dialog closed. */
export const Keyboard = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const trigger = canvas.getByRole("button", { name: "Share workspace" });
		await userEvent.tab();
		await expect(trigger).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		const dialog = await screen.findByRole("dialog", { name: "Copy workspace link" });
		await expect(dialog).toHaveAccessibleDescription("Only workspace members can open this link.");
		await expect(dialog).toHaveAttribute("data-open");

		await waitFor(async () =>
			expect(within(dialog).getByRole("textbox", { name: "Workspace link" })).toHaveFocus(),
		);
		await userEvent.tab();
		await expect(within(dialog).getByRole("button", { name: "Close" })).toHaveFocus();
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(trigger).toHaveFocus());
		await expect(args.onOpenChange).toHaveBeenLastCalledWith(
			false,
			expect.objectContaining({ reason: "escape-key" }),
		);
		await expect(screen.queryByRole("dialog")).toBeNull();
	},
});

/** The trigger opens a named dialog. */
export const Open = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Share workspace" }));
		await expect(await screen.findByRole("dialog", { name: "Copy workspace link" })).toBeVisible();
	},
});
/** Keyboard shortcuts can open the dialog without a transition. */
export const WithoutMotion = meta.story({
	...Open.input,
	render: (args) => <ShareWorkspace {...args} content={{ motion: "none" }} />,
});
/** A footer action replaces the corner close button. */
export const FooterClose = meta.story({
	...Open.input,
	render: (args) => <ShareWorkspace {...args} content={{ showCloseButton: false }} />,
});
/** The open dialog uses the dark theme. */
export const DarkMode = meta.story({ ...Open.input, globals: { theme: "dark" } });
/** The actions stay in reach at 320 px. */
export const Reflow = meta.story({
	...FooterClose.input,
	globals: { viewport: { value: "reflow" } },
});

/** Scrolling a long list leaves the title and the footer in view. */
export const LongContent = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: (args) => (
		<Dialog {...args}>
			<DialogTrigger render={<Button variant="outline" />}>View repositories</DialogTrigger>
			<DialogContent showCloseButton={false}>
				<DialogHeader>
					<DialogTitle>Connected repositories</DialogTitle>
					<DialogDescription>
						These repositories supply work for practice reviews.
					</DialogDescription>
				</DialogHeader>
				<DialogBody role="region" aria-label="Repositories">
					<ul>
						{Array.from({ length: 100 }, (_, index) => (
							<li key={index + 1}>atlas/course-project-{index + 1}</li>
						))}
					</ul>
				</DialogBody>
				<DialogFooter showCloseButton />
			</DialogContent>
		</Dialog>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "View repositories" }));
		const dialog = await screen.findByRole("dialog", { name: "Connected repositories" });
		const body = within(dialog).getByRole("region", { name: "Repositories" });
		await expect(body.scrollHeight).toBeGreaterThan(body.clientHeight);
		const close = within(dialog).getByRole("button", { name: "Close" });
		const title = within(dialog).getByRole("heading", { name: "Connected repositories" });
		const { top } = title.getBoundingClientRect();
		const { bottom } = close.getBoundingClientRect();
		body.scrollTop = body.scrollHeight;
		await expect(body.scrollTop).toBeGreaterThan(0);
		await expect(dialog.scrollTop).toBe(0);
		await expect(title.getBoundingClientRect().top).toBe(top);
		await expect(top).toBeGreaterThanOrEqual(0);
		await expect(close.getBoundingClientRect().bottom).toBe(bottom);
		await expect(bottom).toBeLessThanOrEqual(window.innerHeight);
	},
});

function DockedPanel() {
	return (
		<>
			<Button variant="outline">Page action</Button>
			<Dialog modal={false}>
				<DialogTrigger render={<Button variant="outline" />}>Send feedback</DialogTrigger>
				<DialogContent placement="docked" showCloseButton={false}>
					<DialogHeader className="border-b p-4">
						<DialogTitle>Send feedback</DialogTitle>
					</DialogHeader>
					<DialogBody>
						<Input aria-label="Your feedback" className="my-4" />
					</DialogBody>
				</DialogContent>
			</Dialog>
		</>
	);
}

/** A docked panel has no backdrop and leaves the page usable: Tab leaves it, and a press on the page keeps it open. */
export const Docked = meta.story({
	render: () => <DockedPanel />,
	play: async ({ canvas, userEvent }) => {
		const trigger = canvas.getByRole("button", { name: "Send feedback" });
		await userEvent.click(trigger);
		const dialog = await screen.findByRole("dialog", { name: "Send feedback" });
		await expect(dialog).not.toHaveAttribute("aria-modal", "true");
		await expect(document.querySelector('[data-slot="dialog-backdrop"]')).toBeNull();
		await waitFor(async () =>
			expect(within(dialog).getByRole("textbox", { name: "Your feedback" })).toHaveFocus(),
		);

		const outside = canvas.getByRole("button", { name: "Page action" });
		outside.focus();
		await expect(outside).toHaveFocus();
		await userEvent.click(outside);
		await expect(screen.getByRole("dialog", { name: "Send feedback" })).toBeVisible();

		within(dialog).getByRole("textbox", { name: "Your feedback" }).focus();
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(trigger).toHaveFocus());
		await expect(screen.queryByRole("dialog")).toBeNull();
	},
});

/** The docked panel fits at 320 px. */
export const DockedReflow = meta.story({
	render: () => <DockedPanel />,
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Send feedback" }));
		const dialog = await screen.findByRole("dialog", { name: "Send feedback" });
		const { left, right } = dialog.getBoundingClientRect();
		await expect(left).toBeGreaterThanOrEqual(0);
		await expect(right).toBeLessThanOrEqual(document.documentElement.clientWidth);
		await expect(document.documentElement.scrollWidth).toBeLessThanOrEqual(
			document.documentElement.clientWidth,
		);
	},
});
