import { checkPattern } from "@ui-sdk/core/testing";
import { type ComponentProps, useState } from "react";
import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import {
	Drawer,
	DrawerBody,
	DrawerClose,
	DrawerContent,
	DrawerDescription,
	DrawerFooter,
	DrawerHeader,
	DrawerTitle,
	DrawerTrigger,
} from "@/components/ui/drawer";
import { expectNoPageOverflow } from "@/stories/reflow";

function ReviewDrawer({
	size,
	tone,
	...props
}: ComponentProps<typeof Drawer> &
	Pick<ComponentProps<typeof DrawerContent>, "size"> &
	Pick<ComponentProps<typeof DrawerFooter>, "tone">) {
	return (
		<Drawer {...props}>
			<DrawerTrigger render={<Button variant="outline" />}>View review</DrawerTrigger>
			<DrawerContent size={size}>
				<DrawerHeader>
					<DrawerTitle>Review summary</DrawerTitle>
					<DrawerDescription>Changes requested before merge</DrawerDescription>
				</DrawerHeader>
				<DrawerBody>Add a test for a workspace with no repositories.</DrawerBody>
				<DrawerFooter tone={tone}>
					<DrawerClose render={<Button variant="outline" />}>Close</DrawerClose>
				</DrawerFooter>
			</DrawerContent>
		</Drawer>
	);
}

const meta = preview.meta({
	component: Drawer,
	subcomponents: {
		DrawerTrigger,
		DrawerContent,
		DrawerHeader,
		DrawerTitle,
		DrawerDescription,
		DrawerBody,
		DrawerFooter,
		DrawerClose,
	},
	tags: ["autodocs"],
	parameters: { layout: "centered" },
	args: { onOpenChange: fn() },
	render: (args) => <ReviewDrawer {...args} />,
});

/** The bottom drawer exposes the modal dialog pattern and a named scroll region. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "View review" }));
		const drawer = await screen.findByRole("dialog", { name: "Review summary" });
		await expect(args.onOpenChange).toHaveBeenCalledWith(
			true,
			expect.objectContaining({ reason: "trigger-press" }),
		);
		await expect(drawer).toHaveAttribute("data-side", "bottom");
		await expect(drawer).toHaveAccessibleDescription("Changes requested before merge");
		await expect(
			await within(drawer).findByRole("region", { name: "Review summary" }),
		).toHaveAttribute("tabindex", "0");
		await waitFor(async () => expect(drawer.contains(document.activeElement)).toBe(true));
		await checkPattern(drawer, "dialog");
	},
});

/** Escape returns focus to the trigger and reports the dismissal reason. */
export const Keyboard = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		const trigger = canvas.getByRole("button", { name: "View review" });
		await userEvent.tab();
		await expect(trigger).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		const drawer = await screen.findByRole("dialog", { name: "Review summary" });
		await waitFor(async () => expect(drawer.contains(document.activeElement)).toBe(true));
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(trigger).toHaveFocus());
		await expect(args.onOpenChange).toHaveBeenLastCalledWith(
			false,
			expect.objectContaining({ reason: "escape-key" }),
		);
	},
});

/** The wide detail level enters from the right and its footer has a separate band. */
export const Detail = meta.story({
	args: { swipeDirection: "right" },
	render: (args) => <ReviewDrawer {...args} size="detail" tone="band" />,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "View review" }));
		await expect(await screen.findByRole("dialog")).toHaveAttribute("data-side", "right");
	},
});

/** A tool panel on the left keeps the page available. */
export const Panel = meta.story({
	args: { swipeDirection: "left", modal: false },
	render: (args) => <ReviewDrawer {...args} size="panel" />,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "View review" }));
		const drawer = await screen.findByRole("dialog");
		await expect(drawer).toHaveAttribute("data-side", "left");
		await expect(drawer).not.toHaveAttribute("aria-modal", "true");
		await expect(canvas.getByRole("button", { name: "View review" })).toBeVisible();
	},
});

/** The top sheet shows a close action alongside the swipe handle. */
export const TopWithHandle = meta.story({
	args: { swipeDirection: "up", showSwipeHandle: true },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "View review" }));
		const drawer = await screen.findByRole("dialog");
		await expect(drawer).toHaveAttribute("data-side", "top");
		await waitFor(async () =>
			expect(within(drawer).getByRole("button", { name: "Resize" })).toBeVisible(),
		);
		await expect(within(drawer).getByRole("button", { name: "Close" })).toBeVisible();
	},
});

function ReviewStack(props: ComponentProps<typeof Drawer>) {
	const [covered, setCovered] = useState(false);
	return (
		<Drawer {...props}>
			<DrawerTrigger render={<Button />}>View review</DrawerTrigger>
			<DrawerContent covered={covered} dimWhenNested={false} size="detail">
				<DrawerHeader>
					<DrawerTitle>Review summary</DrawerTitle>
				</DrawerHeader>
				<DrawerBody>
					<Drawer open={covered} onOpenChange={setCovered} swipeDirection="right">
						<DrawerTrigger render={<Button />}>View comment</DrawerTrigger>
						<DrawerContent size="detail">
							<DrawerHeader>
								<DrawerTitle>Review comment</DrawerTitle>
							</DrawerHeader>
							<DrawerBody>Check the empty workspace case.</DrawerBody>
							<DrawerFooter>
								<DrawerClose render={<Button />}>Back to summary</DrawerClose>
							</DrawerFooter>
						</DrawerContent>
					</Drawer>
				</DrawerBody>
				<DrawerFooter>
					<DrawerClose render={<Button />}>Close</DrawerClose>
				</DrawerFooter>
			</DrawerContent>
		</Drawer>
	);
}

/** Going back one level uncovers the summary without closing it. */
export const Covered = meta.story({
	args: { swipeDirection: "right" },
	render: (args) => <ReviewStack {...args} />,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "View review" }));
		const parent = await screen.findByRole("dialog", { name: "Review summary" });
		const trigger = await screen.findByRole("button", { name: "View comment" });
		await userEvent.click(trigger);
		await waitFor(async () =>
			expect(screen.getByRole("dialog", { name: "Review comment" })).toBeVisible(),
		);
		await expect(parent).toHaveAttribute("data-covered");
		await userEvent.click(screen.getByRole("button", { name: "Back to summary" }));
		await waitFor(async () => expect(parent).not.toHaveAttribute("data-covered"));
		await expect(parent).toHaveAttribute("data-open");
		await waitFor(async () => expect(trigger).toHaveFocus());
	},
});

/** The raised surface stays distinct from the dark page. */
export const DarkMode = meta.story({ ...Detail.input, globals: { theme: "dark" } });
/** A detail panel fits the viewport at 320 px. */
export const Reflow = meta.story({
	...Detail.input,
	globals: { viewport: { value: "reflow" } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "View review" }));
		await waitFor(async () =>
			expect(screen.getByRole("dialog", { name: "Review summary" })).toBeVisible(),
		);
		await expectNoPageOverflow();
	},
});
