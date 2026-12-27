import { checkPattern } from "@ui-sdk/core/testing";
import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";
import { Button } from "@/components/ui/button";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import {
	Sheet,
	SheetBody,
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

type SheetOptions = Pick<React.ComponentProps<typeof SheetContent>, "side" | "showCloseButton">;

const meta = preview.type<{ args: SheetOptions }>().meta({
	component: Sheet,
	subcomponents: {
		SheetBody,
		SheetTrigger,
		SheetClose,
		SheetContent,
		SheetHeader,
		SheetFooter,
		SheetTitle,
		SheetDescription,
	},
	argTypes: {
		side: { control: "inline-radio", options: ["left", "right", "top", "bottom"] },
		showCloseButton: {
			control: "boolean",
			description: "Show Close in the corner or Done in the footer.",
		},
	},

	args: { side: "right", showCloseButton: true, closeOnOutsidePress: true, onOpenChange: fn() },
	render: (args) => <Access {...args} />,
});

function Done() {
	return (
		<SheetFooter>
			<SheetClose render={<Button />}>Done</SheetClose>
		</SheetFooter>
	);
}

function Access({
	side,
	showCloseButton,
	...props
}: React.ComponentProps<typeof Sheet> & SheetOptions) {
	return (
		<Sheet {...props}>
			<SheetTrigger render={<Button />}>Check access</SheetTrigger>
			<SheetContent side={side} showCloseButton={showCloseButton}>
				<SheetHeader>
					<SheetTitle>Workspace access</SheetTitle>
					<SheetDescription>Only members can open links to this workspace.</SheetDescription>
				</SheetHeader>
				<SheetBody aria-label="Workspace permissions">
					<DescriptionList>
						<DescriptionListRow label="Workspace">Hephaestus</DescriptionListRow>
						<DescriptionListRow label="Your role">Member</DescriptionListRow>
					</DescriptionList>
				</SheetBody>
				{showCloseButton === false && <Done />}
			</SheetContent>
		</Sheet>
	);
}
async function panel() {
	const dialog = await screen.findByRole("dialog", { name: "Workspace access" });
	await expectSettledVisible(dialog);
	return dialog;
}
/** The right panel takes focus and keeps it inside as Tab moves between the body and actions. */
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
	args: { side: "left" },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Check access" }));
		await expect(await panel()).toHaveAttribute("data-side", "left");
	},
});
/** The panel opens from the top edge. */
export const Top = meta.story({
	args: { side: "top" },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Check access" }));
		await expect(await panel()).toHaveAttribute("data-side", "top");
	},
});
/** The panel opens from the bottom edge. */
export const Bottom = meta.story({
	args: { side: "bottom" },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Check access" }));
		await expect(await panel()).toHaveAttribute("data-side", "bottom");
	},
});
/** Done dismisses the panel when the corner button is hidden. */
export const FooterClose = meta.story({
	args: { showCloseButton: false },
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
export const DarkMode = meta.story({
	...Default.input,
	globals: { theme: "dark" },
});

/** A long title leaves the close button clear, even on a narrow panel. */
export const LongTitle = meta.story({
	globals: { viewport: { value: "reflow" } },
	render: ({ side, showCloseButton, ...args }) => (
		<Sheet {...args}>
			<SheetTrigger render={<Button />}>View access</SheetTrigger>
			<SheetContent side={side} showCloseButton={showCloseButton}>
				<SheetHeader>
					<SheetTitle>workspace-invitation-and-membership-notification-delivery-service</SheetTitle>
					<SheetDescription>Only workspace members can read this project.</SheetDescription>
				</SheetHeader>
				{!showCloseButton && <Done />}
			</SheetContent>
		</Sheet>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "View access" }));
		const dialog = await screen.findByRole("dialog");
		await expectSettledVisible(dialog);
		const title = within(dialog).getByRole("heading");
		const close = within(dialog).getByRole("button", { name: "Close" });
		await expect(title.getBoundingClientRect().right).toBeLessThan(
			close.getBoundingClientRect().left,
		);
		await expect(dialog.scrollWidth).toBeLessThanOrEqual(dialog.clientWidth + 1);
	},
});

/** Scroll a long history by keyboard while the title and actions stay in place. */
export const LongContent = meta.story({
	render: ({ side, showCloseButton, ...args }) => (
		<Sheet {...args}>
			<SheetTrigger render={<Button />}>View history</SheetTrigger>
			<SheetContent side={side} showCloseButton={showCloseButton}>
				<SheetHeader>
					<SheetTitle>Access history</SheetTitle>
					<SheetDescription>Changes to workspace access, newest first.</SheetDescription>
				</SheetHeader>
				<SheetBody aria-label="Access changes">
					<ol className="divide-y">
						{Array.from({ length: 48 }, (_, index) => (
							<li className="flex flex-wrap justify-between gap-2 py-3" key={index}>
								<span>Invitation #{48 - index}</span>
								<span className="text-muted-foreground">
									{index % 3 === 0 ? "Expired" : "Accepted"}
								</span>
							</li>
						))}
					</ol>
				</SheetBody>
				<Done />
			</SheetContent>
		</Sheet>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "View history" }));
		const historyPanel = await screen.findByRole("dialog", { name: "Access history" });
		await expectSettledVisible(historyPanel);
		const body = within(historyPanel).getByRole("region", { name: "Access changes" });
		const done = within(historyPanel).getByRole("button", { name: "Done" });
		const close = within(historyPanel).getByRole("button", { name: "Close" });
		const before = [done, close].map((el) => el.getBoundingClientRect().top);
		await expect(body.scrollHeight).toBeGreaterThan(body.clientHeight);
		await userEvent.tab();
		await expect(body).toHaveFocus();
		body.scrollTop = body.scrollHeight;
		await expect(body.scrollTop).toBeGreaterThan(0);
		await expect([done, close].map((el) => el.getBoundingClientRect().top)).toEqual(before);
		await expect(historyPanel.scrollTop).toBe(0);
		await userEvent.click(close);
		await waitFor(async () =>
			expect(canvas.getByRole("button", { name: "View history" })).toHaveFocus(),
		);
	},
});
