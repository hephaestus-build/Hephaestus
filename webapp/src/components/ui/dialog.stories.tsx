import { checkPattern } from "@ui-sdk/core/testing";
import { useState, type ComponentProps } from "react";
import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { CopyButton } from "@/components/ui/copy-button";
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
	useDockedDialogModal,
} from "@/components/ui/dialog";
import { Input } from "@/components/ui/input";
import { Textarea } from "@/components/ui/textarea";
import { expectFocusRing } from "@/stories/focus";
import { expectSettledVisible } from "@/stories/overlay";

const workspaceLink = "https://example.org/workspaces/atlas";

type DialogOptions = Pick<ComponentProps<typeof DialogContent>, "showCloseButton" | "motion">;

function ShareWorkspace({
	showCloseButton,
	motion,
	placement,
	...props
}: ComponentProps<typeof Dialog> &
	DialogOptions &
	Pick<ComponentProps<typeof DialogContent>, "placement">) {
	return (
		<Dialog {...props}>
			<DialogTrigger render={<Button variant="outline" />}>Share workspace</DialogTrigger>
			<DialogContent showCloseButton={showCloseButton} motion={motion} placement={placement}>
				<DialogHeader>
					<DialogTitle>Copy workspace link</DialogTitle>
					<DialogDescription>Only workspace members can open this link.</DialogDescription>
				</DialogHeader>
				<DialogBody className="flex items-center gap-2">
					<Input
						aria-label="Workspace link"
						readOnly
						value={workspaceLink}
						onFocus={(event) => event.currentTarget.select()}
					/>
					<CopyButton value={workspaceLink} aria-label="Copy link" />
				</DialogBody>
				{showCloseButton === false && <DialogFooter showCloseButton />}
			</DialogContent>
		</Dialog>
	);
}

const meta = preview.type<{ args: DialogOptions }>().meta({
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
	argTypes: {
		closeOnOutsidePress: { control: "boolean" },
		motion: { control: "inline-radio", options: ["default", "none"] },
		showCloseButton: {
			control: "boolean",
			description: "Show the corner close button. Turning it off moves Close to the footer.",
		},
	},
	parameters: { controls: { include: ["closeOnOutsidePress"] }, layout: "centered" },
	args: { closeOnOutsidePress: true, onOpenChange: fn() },
	render: (args) => <ShareWorkspace {...args} />,
});

/** The open dialog follows the WAI-ARIA dialog pattern. */
export const Default = meta.story({
	parameters: { controls: { include: ["motion", "showCloseButton", "closeOnOutsidePress"] } },
	args: { motion: "default", showCloseButton: true },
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

		const field = within(dialog).getByRole("textbox", { name: "Workspace link" });
		await expectSettledVisible(field);
		await expectFocusRing(field);
		const body = field.closest("[data-slot=dialog-body]");
		if (!body) {
			throw new Error("Missing dialog scroll region");
		}
		const bounds = body.getBoundingClientRect();
		const box = field.getBoundingClientRect();
		await expect(box.top - bounds.top).toBeGreaterThanOrEqual(2);
		await expect(bounds.bottom - box.bottom).toBeGreaterThanOrEqual(2);
		await userEvent.tab();
		await expect(within(dialog).getByRole("button", { name: "Copy link" })).toHaveFocus();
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
	...Default.input,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Share workspace" }));
		await expect(await screen.findByRole("dialog", { name: "Copy workspace link" })).toBeVisible();
	},
});
/** Keyboard shortcuts can open the dialog without a transition. */
export const WithoutMotion = meta.story({
	...Open.input,
	args: { ...Open.input.args, motion: "none" },
});
/** A footer action replaces the corner close button. */
export const FooterClose = meta.story({
	...Open.input,
	args: { ...Open.input.args, showCloseButton: false },
});
/** The open dialog uses the dark theme. */
export const DarkMode = meta.story({
	...Open.input,
	globals: { theme: "dark" },
});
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
		await waitFor(async () => expect(body.scrollHeight).toBeGreaterThan(body.clientHeight));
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

function DockedPanel(props: ComponentProps<typeof Dialog>) {
	const modal = useDockedDialogModal();
	const [note, setNote] = useState("");
	const [expanded, setExpanded] = useState(false);
	return (
		<section className="mx-auto max-w-lg space-y-3">
			<h2 className="text-base font-semibold">Explain a design decision</h2>
			<div className="flex flex-wrap gap-2">
				<Button variant="outline" aria-expanded={expanded} onClick={() => setExpanded(!expanded)}>
					{expanded ? "Hide example" : "Show example"}
				</Button>
				<Dialog {...props} modal={modal}>
					<DialogTrigger render={<Button />}>{note ? "Edit note" : "Add note"}</DialogTrigger>
					<DialogContent placement="docked">
						<DialogHeader>
							<DialogTitle>Practice note</DialogTitle>
						</DialogHeader>
						<DialogBody>
							<Textarea
								aria-label="Your note"
								placeholder="What will you try next?"
								value={note}
								onValueChange={setNote}
							/>
						</DialogBody>
					</DialogContent>
				</Dialog>
			</div>
			{expanded && (
				<p className="text-sm text-muted-foreground">
					We cache the result for a minute because the dashboard refreshes once a minute.
				</p>
			)}
		</section>
	);
}

/** Keep the example available while writing a note. Escape closes the panel and keeps the draft. */
export const Docked = meta.story({
	parameters: { layout: "padded" },
	args: { closeOnOutsidePress: false },
	render: (args) => <DockedPanel {...args} />,
	play: async ({ canvas, userEvent }) => {
		const trigger = canvas.getByRole("button", { name: "Add note" });
		await userEvent.click(trigger);
		const dialog = await screen.findByRole("dialog", { name: "Practice note" });
		await expect(dialog).not.toHaveAttribute("aria-modal", "true");
		await expect(document.querySelector('[data-slot="dialog-backdrop"]')).toBeNull();
		const note = within(dialog).getByRole("textbox", { name: "Your note" });
		await waitFor(async () => expect(note).toHaveFocus());
		await userEvent.type(note, "Describe the cache lifetime.");

		const outside = canvas.getByRole("button", { name: "Show example" });
		await userEvent.click(outside);
		await expect(outside).toHaveFocus();
		await expect(canvas.getByText(/We cache the result/u)).toBeVisible();
		await expect(dialog).toBeVisible();

		await userEvent.click(note);
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(trigger).toHaveFocus());
		await expect(screen.queryByRole("dialog")).toBeNull();
		await userEvent.click(trigger);
		await expect(await screen.findByRole("textbox", { name: "Your note" })).toHaveValue(
			"Describe the cache lifetime.",
		);
		await userEvent.click(screen.getByRole("button", { name: "Close" }));
		await waitFor(async () => expect(trigger).toHaveFocus());
	},
});

/** The docked panel keeps both sides of the focused field visible at 320 px. */
export const DockedReflow = meta.story({
	...Docked.input,
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Add note" }));
		const dialog = await screen.findByRole("dialog", { name: "Practice note" });
		await expectSettledVisible(dialog);
		await expect(dialog).toHaveAttribute("aria-modal", "true");
		const { left, right } = dialog.getBoundingClientRect();
		const field = within(dialog)
			.getByRole("textbox", { name: "Your note" })
			.getBoundingClientRect();
		await expect(field.left - left).toBeGreaterThanOrEqual(12);
		await expect(right - field.right).toBeGreaterThanOrEqual(12);
		await expect(left).toBeGreaterThanOrEqual(0);
		await expect(right).toBeLessThanOrEqual(document.documentElement.clientWidth);
		await expect(document.documentElement.scrollWidth).toBeLessThanOrEqual(
			document.documentElement.clientWidth,
		);
	},
});

const contentRef = fn<(element: HTMLElement | null) => void>();

/** A hidden form field and a caller's ref leave initial focus on the first editable field. */
export const InitialField = meta.story({
	render: (args) => (
		<Dialog {...args}>
			<DialogTrigger render={<Button />}>Rename workspace</DialogTrigger>
			<DialogContent ref={contentRef}>
				<DialogHeader>
					<DialogTitle>Rename workspace</DialogTitle>
				</DialogHeader>
				<DialogBody>
					<input type="hidden" name="workspace" value="atlas" />
					<Input aria-label="Workspace name" defaultValue="Atlas" />
				</DialogBody>
			</DialogContent>
		</Dialog>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.tab();
		await expect(canvas.getByRole("button", { name: "Rename workspace" })).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		const dialog = await screen.findByRole("dialog", { name: "Rename workspace" });
		await expect(contentRef).toHaveBeenCalledWith(dialog);
		await waitFor(async () =>
			expect(within(dialog).getByRole("textbox", { name: "Workspace name" })).toHaveFocus(),
		);
	},
});

/** The panel shares a row with the page. A press outside the panel keeps it open. */
export const Inline = meta.story({
	args: { closeOnOutsidePress: false },
	render: (args) => (
		<div className="flex gap-6">
			<Button variant="outline">Previous result</Button>
			<ShareWorkspace {...args} modal={false} placement="inline" />
		</div>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Share workspace" }));
		const dialog = await canvas.findByRole("dialog");
		await expect(dialog).not.toHaveAttribute("aria-modal");
		await expect(getComputedStyle(dialog).position).toBe("relative");
		const page = canvas.getByRole("button", { name: "Previous result" });
		await userEvent.click(page);
		await expect(page).toHaveFocus();
		await userEvent.keyboard("{Escape}");
		await expect(dialog).toBeVisible();
		await userEvent.click(within(dialog).getByRole("button", { name: "Close" }));
		await waitFor(async () => expect(canvas.queryByRole("dialog")).toBeNull());
	},
});
