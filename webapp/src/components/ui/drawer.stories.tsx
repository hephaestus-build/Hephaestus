import { checkPattern } from "@ui-sdk/core/testing";
import { XIcon } from "lucide-react";
import type { ComponentProps } from "react";
import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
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
import { expectSettledVisible } from "@/stories/overlay";
import { PracticeDrawerExample } from "@/stories/PracticeDrawerExample";
import { expectNoPageOverflow } from "@/stories/reflow";

function ReviewDrawer({
	size,
	...props
}: ComponentProps<typeof Drawer> & Pick<ComponentProps<typeof DrawerContent>, "size">) {
	const detail = size === "detail";
	return (
		<Drawer {...props}>
			<DrawerTrigger render={<Button variant="outline" />}>View review</DrawerTrigger>
			<DrawerContent size={size} initialFocus="content">
				<DrawerHeader>
					<div className="flex items-start justify-between gap-3">
						<div className="space-y-1">
							<DrawerTitle size={detail ? "lg" : "default"}>Review summary</DrawerTitle>
							<DrawerDescription>Changes requested before merge</DrawerDescription>
						</div>
						{!detail && (
							<DrawerClose render={<Button size="icon-sm" variant="quiet" aria-label="Close" />}>
								<XIcon aria-hidden />
							</DrawerClose>
						)}
					</div>
				</DrawerHeader>
				<DrawerBody className="space-y-6">
					{detail && (
						<DescriptionList>
							<DescriptionListRow label="Pull request">
								#142 Choose a default repository
							</DescriptionListRow>
							<DescriptionListRow label="Repository">atlas/dashboard</DescriptionListRow>
							<DescriptionListRow label="Location">
								<code>RepositoryList.tsx</code> · line 35
							</DescriptionListRow>
						</DescriptionList>
					)}
					<div className="space-y-2 border-t pt-4">
						<h3 className="font-medium">Cover the empty workspace</h3>
						<p className="max-w-prose text-muted-foreground">
							The new list uses the first repository as its default. Add a test for a workspace with
							no repositories so the first visit still works.
						</p>
					</div>
				</DrawerBody>
				{detail && (
					<DrawerFooter tone="band">
						<DrawerClose render={<Button variant="outline" />}>Back to review</DrawerClose>
					</DrawerFooter>
				)}
			</DrawerContent>
		</Drawer>
	);
}

const meta = preview.type<{ args: { startDepth?: number } }>().meta({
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
	argTypes: {
		swipeDirection: { control: "inline-radio", options: ["down", "up", "left", "right"] },
		modal: {
			control: "boolean",
			description: "Keep focus in the drawer and dim the page behind it.",
		},
	},
	parameters: {
		layout: "centered",
	},
	args: { swipeDirection: "down", modal: true, onOpenChange: fn(), showSwipeHandle: true },
	render: (args) => <ReviewDrawer {...args} />,
});

/** A read-only summary needs only a close button in the header. */
export const Default = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "View review" }));
		const drawer = await screen.findByRole("dialog", { name: "Review summary" });
		await expect(args.onOpenChange).toHaveBeenCalledWith(
			true,
			expect.objectContaining({ reason: "trigger-press" }),
		);
		await expect(drawer).toHaveAttribute("data-side", "bottom");
		await expect(within(drawer).getByRole("button", { name: "Close" })).toBeVisible();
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
	args: { swipeDirection: "right", showSwipeHandle: false },
	render: (args) => <ReviewDrawer {...args} size="detail" />,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "View review" }));
		await expect(await screen.findByRole("dialog")).toHaveAttribute("data-side", "right");
	},
});

/** A tool panel on the left keeps the page available. */
export const Panel = meta.story({
	args: { swipeDirection: "left", modal: false, showSwipeHandle: false },
	render: (args) => <ReviewDrawer {...args} size="panel" />,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "View review" }));
		const drawer = await screen.findByRole("dialog");
		await expect(drawer).toHaveAttribute("data-side", "left");
		await expect(drawer).not.toHaveAttribute("aria-modal", "true");
		await expect(canvas.getByRole("button", { name: "View review" })).toBeVisible();
	},
});

/** A single-height drawer has a grip at its exposed edge and no redundant resize button. */
export const TopWithHandle = meta.story({
	args: { swipeDirection: "up", showSwipeHandle: true },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "View review" }));
		const drawer = await screen.findByRole("dialog");
		await expectSettledVisible(drawer);
		await expect(drawer).toHaveAttribute("data-side", "top");
		await expect(within(drawer).queryByRole("button", { name: "Resize" })).toBeNull();
		await expect(within(drawer).getByRole("button", { name: "Close" })).toBeVisible();
	},
});

/** Drag the grip or use the arrow keys to switch between a summary and the full list. */
export const SnapPoints = meta.story({
	parameters: { controls: { include: ["modal"] } },
	args: { showSwipeHandle: true, snapPoints: [0.4, 0.8] },
	render: (args) => (
		<Drawer {...args}>
			<DrawerTrigger render={<Button variant="outline" />}>View changes</DrawerTrigger>
			<DrawerContent className="h-[80dvh]">
				<DrawerHeader>
					<div className="flex items-center justify-between gap-2">
						<DrawerTitle>Changed files</DrawerTitle>
						<DrawerClose render={<Button size="sm" variant="outline" />}>Close</DrawerClose>
					</div>
					<DrawerDescription>Expand to see more files.</DrawerDescription>
				</DrawerHeader>
				<DrawerBody>
					<ul className="divide-y">
						{[
							"Session",
							"Draft",
							"Review",
							"Comment",
							"Workspace",
							"Invitation",
							"Member",
							"Settings",
						]
							.flatMap((name) => [`${name}.tsx`, `${name}.test.tsx`])
							.map((file) => (
								<li className="py-3 font-mono text-sm" key={file}>
									{file}
								</li>
							))}
					</ul>
				</DrawerBody>
			</DrawerContent>
		</Drawer>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "View changes" }));
		const panel = await screen.findByRole("dialog", { name: "Changed files" });
		await expectSettledVisible(panel);
		const handle = within(panel).getByRole("button", { name: "Resize" });
		await expect(panel).toHaveAttribute("data-snap-point", "0.4");
		await userEvent.click(handle);
		await waitFor(async () => expect(panel).toHaveAttribute("data-snap-point", "0.8"));
		await userEvent.keyboard("{ArrowDown}");
		await waitFor(async () => expect(panel).toHaveAttribute("data-snap-point", "0.4"));
	},
});

/** Follow the Practice profile from a group to a practice and a pull request. Go back with a breadcrumb, an exposed panel, the Back button or Escape. */
export const Stacked = meta.story({
	args: { startDepth: 1 },
	argTypes: {
		startDepth: {
			description: "Level to open when you select Practices page.",
			options: [1, 2, 3],
			control: { type: "inline-radio", labels: { 1: "Group", 2: "Practice", 3: "Pull request" } },
		},
	},
	parameters: { controls: { include: ["startDepth"] } },
	render: ({ startDepth }) => <PracticeDrawerExample startDepth={startDepth} />,
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Practices" }));
		const practice = await screen.findByRole("button", {
			name: "Explain why the change is needed",
		});
		await expectSettledVisible(practice);
		await userEvent.click(practice);
		const example = await screen.findByRole("button", { name: "Keep the draft after sign-in" });
		await expectSettledVisible(example);
		await userEvent.click(example);
		const panel = await screen.findByRole("dialog", { name: "Keep the draft after sign-in" });
		await expectSettledVisible(panel);
		await expect(within(panel).getByText("What worked")).toBeVisible();
	},
});

/** The raised surface stays distinct from the dark page. */
export const DarkMode = meta.story({
	...Detail.input,
	globals: { theme: "dark" },
});
/** A path jump dismisses two levels in one action and restores the original level. */
export const JumpBack = meta.story({
	...Stacked.input,
	play: async (context) => {
		await Stacked.input.play(context);
		const panel = screen.getByRole("dialog", { name: "Keep the draft after sign-in" });
		await context.userEvent.click(
			within(panel).getByRole("button", { name: "Review-ready changes" }),
		);
		await waitFor(async () =>
			expect(document.querySelectorAll("[data-detail-depth]")).toHaveLength(1),
		);
		const parent = screen.getByRole("dialog", { name: "Review-ready changes" });
		await expectSettledVisible(parent);
		await expect(parent.getBoundingClientRect().right).toBeCloseTo(window.innerWidth - 8);
		await waitFor(async () =>
			expect(
				within(parent).getByRole("button", { name: "Explain why the change is needed" }),
			).toHaveFocus(),
		);
	},
});
/** Each level uses the full narrow screen. Back and Escape return to the exact control that opened it. */
export const Reflow = meta.story({
	...Stacked.input,
	globals: { viewport: { value: "reflow" } },
	play: async (context) => {
		await Stacked.input.play(context);
		const { canvas, userEvent } = context;
		await expectNoPageOverflow();
		const panel = screen.getByRole("dialog", { name: "Keep the draft after sign-in" });
		await userEvent.click(within(panel).getByRole("button", { name: "Back" }));
		await waitFor(async () =>
			expect(screen.getByRole("button", { name: "Keep the draft after sign-in" })).toHaveFocus(),
		);
		await userEvent.keyboard("{Escape}");
		await waitFor(async () =>
			expect(
				screen.getByRole("button", { name: "Explain why the change is needed" }),
			).toHaveFocus(),
		);
		await userEvent.keyboard("{Escape}");
		await waitFor(async () =>
			expect(canvas.getByRole("button", { name: "Practices" })).toHaveFocus(),
		);
	},
});

const measureTitle = fn<(title: HTMLElement | null) => void>();

/** A caller can measure a title without breaking the name of the scrollable body. */
export const NamedBody = meta.story({
	render: (args) => (
		<Drawer {...args}>
			<DrawerTrigger render={<Button />}>Open changes</DrawerTrigger>
			<DrawerContent>
				<DrawerHeader>
					<DrawerTitle ref={measureTitle}>Changes</DrawerTitle>
				</DrawerHeader>
				<DrawerBody>Three files changed.</DrawerBody>
				<DrawerFooter>
					<DrawerClose render={<Button />}>Done</DrawerClose>
				</DrawerFooter>
			</DrawerContent>
		</Drawer>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Open changes" }));
		const panel = await screen.findByRole("dialog", { name: "Changes" });
		await expect(measureTitle).toHaveBeenCalledWith(
			within(panel).getByRole("heading", { name: "Changes" }),
		);
		await expect(await within(panel).findByRole("region", { name: "Changes" })).toHaveTextContent(
			"Three files changed.",
		);
	},
});

/** A region that brings its own padding gets exactly that padding, also on a wide screen. */
export const RegionsWithTheirOwnPadding = meta.story({
	render: (args) => (
		<Drawer {...args}>
			<DrawerTrigger render={<Button />}>Open conversation</DrawerTrigger>
			<DrawerContent>
				<DrawerHeader className="px-4 py-2">
					<DrawerTitle>Conversation</DrawerTitle>
				</DrawerHeader>
				<DrawerBody className="p-0">The messages reach both edges.</DrawerBody>
				<DrawerFooter>
					<DrawerClose render={<Button />}>Done</DrawerClose>
				</DrawerFooter>
			</DrawerContent>
		</Drawer>
	),
	globals: { viewport: { value: "desktop" } },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Open conversation" }));
		const panel = await screen.findByRole("dialog", { name: "Conversation" });
		const padding = (slot: string) => {
			const region = panel.querySelector(`[data-slot="${slot}"]`);
			if (region === null) {
				throw new Error(`The drawer has no ${slot}.`);
			}
			return getComputedStyle(region).padding;
		};
		await expect(padding("drawer-header")).toBe("8px 16px");
		await expect(padding("drawer-body")).toBe("0px");
		await expect(padding("drawer-footer")).toBe("16px 24px");
	},
});

const checkedPractices = Array.from({ length: 40 }, (_, index) => `Practice ${index + 1}`);

/**
 * A caller may make the body a column to space its blocks. A block that hides its overflow, such as
 * a card or the frame of a table, keeps its whole height when the content is taller than the window.
 */
export const ColumnBody = meta.story({
	args: { swipeDirection: "right", showSwipeHandle: false },
	render: (args) => (
		<Drawer {...args}>
			<DrawerTrigger render={<Button />}>Open results</DrawerTrigger>
			<DrawerContent size="detail">
				<DrawerHeader>
					<DrawerTitle>Results</DrawerTitle>
				</DrawerHeader>
				<DrawerBody className="flex flex-col gap-6">
					<p>Hephaestus checked 40 practices in this review.</p>
					<ul aria-label="Checked practices" className="overflow-hidden rounded-lg border">
						{checkedPractices.map((practice) => (
							<li key={practice} className="border-b px-4 py-3 last:border-b-0">
								{practice}
							</li>
						))}
					</ul>
				</DrawerBody>
			</DrawerContent>
		</Drawer>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Open results" }));
		const panel = await screen.findByRole("dialog", { name: "Results" });
		const list = within(panel).getByRole("list", { name: "Checked practices" });
		await expectSettledVisible(list);
		const body = within(panel).getByRole("region", { name: "Results" });
		// The content is taller than the window: the list is not cut, and the body scrolls.
		await expect(list.clientHeight).toBe(list.scrollHeight);
		await expect(body.scrollHeight).toBeGreaterThan(body.clientHeight);
	},
});

/** The same body on a phone, where the window is the shortest. */
export const ColumnBodyOnPhone = meta.story({
	...ColumnBody.input,
	globals: { viewport: { value: "phone390" } },
});

/**
 * A conversation fills the body and scrolls itself, and its composer stays in view. The body is a
 * column without padding and is not a Tab stop, because the conversation is one.
 */
export const BodyWithItsOwnScrollArea = meta.story({
	args: { swipeDirection: "right", showSwipeHandle: false },
	render: (args) => (
		<Drawer {...args}>
			<DrawerTrigger render={<Button />}>Open conversation</DrawerTrigger>
			<DrawerContent size="panel">
				<DrawerHeader className="px-4 py-2">
					<DrawerTitle>Conversation</DrawerTitle>
				</DrawerHeader>
				<DrawerBody className="flex flex-col p-0" tabIndex={-1}>
					<ul
						aria-label="Messages"
						// oxlint-disable-next-line jsx-a11y/no-noninteractive-tabindex -- A scroll area that the keyboard must reach (SC 2.1.1).
						tabIndex={0}
						className="min-h-0 flex-1 overflow-y-auto"
					>
						{checkedPractices.map((practice) => (
							<li key={practice} className="px-4 py-3">
								What does {practice} ask for?
							</li>
						))}
					</ul>
					<p className="border-t px-4 py-3">Ask about your work</p>
				</DrawerBody>
			</DrawerContent>
		</Drawer>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Open conversation" }));
		const panel = await screen.findByRole("dialog", { name: "Conversation" });
		const messages = within(panel).getByRole("list", { name: "Messages" });
		await expectSettledVisible(messages);
		const body = panel.querySelector('[data-slot="drawer-body"]');
		if (body === null) {
			throw new Error("The drawer has no body.");
		}
		await expect(messages.scrollHeight).toBeGreaterThan(messages.clientHeight);
		await expect(body.scrollHeight).toBe(body.clientHeight);
		await expect(within(panel).getByText("Ask about your work")).toBeVisible();
	},
});
