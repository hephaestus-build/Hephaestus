import type { ReactElement, ReactNode } from "react";
import { expect, screen, userEvent } from "storybook/test";
import preview from "#.storybook/preview";

import {
	Dialog,
	DialogBody,
	DialogContent,
	DialogHeader,
	DialogTitle,
} from "@/components/ui/dialog";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuItem,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { HoverCard, HoverCardContent, HoverCardTrigger } from "@/components/ui/hover-card";
import { Popover, PopoverContent, PopoverTrigger } from "@/components/ui/popover";
import { ScrollArea } from "@/components/ui/scroll-area";
import {
	Select,
	SelectContent,
	SelectItem,
	SelectTrigger,
	SelectValue,
} from "@/components/ui/select";
import { SelectInput, SelectList } from "@/components/ui/select-search";
import { Tooltip, TooltipContent, TooltipTrigger } from "@/components/ui/tooltip";
import { settledPopup } from "@/stories/overlay";
import { expectNoPageOverflow, expectOverlayFollowsTrigger } from "@/stories/reflow";

/**
 * A cross-cutting regression suite, not a component's own stories: six primitives in this kit place
 * a popup beside its trigger, and all six share one reflow hazard. It lives under `Tests/` rather than
 * beside the design-system entries because there is no `overlay-reflow` component to document — the
 * subject is the hazard, and the six primitives are its cases.
 *
 * A popup that grows past the viewport and is laid out in the document drags the whole page
 * sideways: a few pixels of `scrollWidth` over `clientWidth` is enough to fail WCAG 2.2 SC 1.4.10
 * (Reflow). UI SDK renders each popup in place on the browser's top layer, placed against the
 * viewport, so an open popup does not widen the document. Tooltips, popovers, hover cards and menus
 * reach the viewport's width in this app (a tooltip's own `max-w-xs` is the narrowest viewport
 * exactly, and the others are handed `w-80` or a label carrying somebody's name). `Select`, with or
 * without a search field, sizes its popup from the anchor. All six are covered, so a change to how a
 * popup is placed shows up here.
 *
 * Each story renders its overlay at the widest shape the app asks for and *opens* it before
 * measuring: the closed state never overflowed, which is exactly why this shipped.
 */
const meta = preview.meta({
	tags: ["autodocs"],
	parameters: {
		layout: "fullscreen",
		chromatic: { disableSnapshot: true },
	},
	globals: { viewport: { value: "reflow" } },
});

const cardBody =
	"Reviews run against the head of the pull request, and the author is notified once.";
const menuItemLabel = "Remove max.muster@tum.de from this workspace";
const optionLabel = "Deliver feedback automatically";

/** Anchored hard right, where the collision shift has to act. */
function Page({ children }: { children: ReactNode }) {
	return (
		<div className="w-full p-4">
			<div className="flex justify-end">{children}</div>
		</div>
	);
}

function reflowStory(render: () => ReactElement, open: () => Promise<unknown>) {
	return {
		render,
		play: async () => {
			await expectNoPageOverflow();
			await open();
			await settledPopup();
			await expectNoPageOverflow();
		},
	};
}

export const PopoverOverlay = meta.story(
	reflowStory(
		() => (
			<Page>
				<Popover>
					<PopoverTrigger>Open popover</PopoverTrigger>
					{/* `w-80` is 320px — the whole viewport — and is what the app passes. */}
					<PopoverContent className="w-80" aria-label="Review settings">
						{cardBody}
					</PopoverContent>
				</Popover>
			</Page>
		),
		async () => {
			await userEvent.click(screen.getByRole("button", { name: "Open popover" }));
			return screen.findByText(cardBody);
		},
	),
);

export const HoverCardOverlay = meta.story(
	reflowStory(
		() => (
			<Page>
				{/* No delay: this is about where the card lands, not how long a hover has to last. */}
				<HoverCard closeDelay={0} delay={0}>
					<HoverCardTrigger render={<button type="button">Show details</button>} />
					<HoverCardContent className="w-80">{cardBody}</HoverCardContent>
				</HoverCard>
			</Page>
		),
		async () => {
			await userEvent.hover(screen.getByRole("button", { name: "Show details" }));
			return screen.findByText(cardBody);
		},
	),
);

export const TooltipOverlay = meta.story(
	reflowStory(
		() => (
			<Page>
				<Tooltip>
					<TooltipTrigger>Why is this off?</TooltipTrigger>
					{/* Long enough to reach `max-w-xs`, which is the viewport width at 320px. */}
					<TooltipContent>{cardBody}</TooltipContent>
				</Tooltip>
			</Page>
		),
		async () => {
			await userEvent.hover(screen.getByRole("button", { name: "Why is this off?" }));
			return screen.findByText(cardBody);
		},
	),
);

export const DropdownMenuOverlay = meta.story(
	reflowStory(
		() => (
			<Page>
				<DropdownMenu>
					<DropdownMenuTrigger>Open menu</DropdownMenuTrigger>
					{/* Content-sized: one label carrying a name is enough to reach the viewport width. */}
					<DropdownMenuContent align="end">
						<DropdownMenuItem>{menuItemLabel}</DropdownMenuItem>
					</DropdownMenuContent>
				</DropdownMenu>
			</Page>
		),
		async () => {
			await userEvent.click(screen.getByRole("button", { name: "Open menu" }));
			return screen.findByRole("menuitem", { name: menuItemLabel });
		},
	),
);

export const SelectOverlay = meta.story(
	reflowStory(
		() => (
			<Page>
				<Select
					items={[
						{ value: "propose", label: "Propose feedback for a reviewer" },
						{ value: "deliver", label: optionLabel },
					]}
					defaultValue="propose"
				>
					<SelectTrigger aria-label="Feedback mode" className="w-full">
						<SelectValue />
					</SelectTrigger>
					<SelectContent aria-label="Feedback mode">
						<SelectItem value="propose">Propose feedback for a reviewer</SelectItem>
						<SelectItem value="deliver">{optionLabel}</SelectItem>
					</SelectContent>
				</Select>
			</Page>
		),
		async () => {
			await userEvent.click(screen.getByRole("combobox", { name: "Feedback mode" }));
			return screen.findByRole("option", { name: optionLabel });
		},
	),
);

export const SearchableSelectOverlay = meta.story(
	reflowStory(
		() => (
			<Page>
				<Select
					items={["Propose feedback for a reviewer", optionLabel].map((item) => ({
						value: item,
						label: item,
					}))}
				>
					<SelectTrigger aria-label="Feedback mode">Feedback mode</SelectTrigger>
					{/* `min-w-72` is the widest the app asks for. */}
					<SelectContent
						align="start"
						alignItemWithTrigger={false}
						className="min-w-72"
						aria-label="Feedback modes"
					>
						<SelectInput aria-label="Search feedback modes" />
						<SelectList aria-label="Feedback modes">
							{["Propose feedback for a reviewer", optionLabel].map((item) => (
								<SelectItem key={item} value={item}>
									{item}
								</SelectItem>
							))}
						</SelectList>
					</SelectContent>
				</Select>
			</Page>
		),
		async () => {
			await userEvent.click(screen.getByRole("combobox", { name: "Feedback mode" }));
			return screen.findByRole("option", { name: optionLabel });
		},
	),
);

/** The trade the fix makes: a viewport-positioned popup is not carried along by a scroll for free. */
export const FollowsTriggerOnPageScroll = meta.story({
	globals: { viewport: { value: "mobile" } },
	render: () => (
		<div className="p-4">
			<div className="h-[150vh]" />
			<Popover>
				<PopoverTrigger>Open popover</PopoverTrigger>
				<PopoverContent className="w-80" aria-label="Review settings">
					{cardBody}
				</PopoverContent>
			</Popover>
			<div className="h-[150vh]" />
		</div>
	),
	play: async () => {
		const trigger = screen.getByRole("button", { name: "Open popover" });
		trigger.scrollIntoView({ block: "center" });
		await userEvent.click(trigger);
		const popup = await settledPopup();

		await expectOverlayFollowsTrigger(trigger, popup, () => window.scrollBy(0, 60));
	},
});

/** And inside a dialog, whose body is its own scroller and whose popup is itself `fixed`. */
export const FollowsTriggerInDialogBody = meta.story({
	globals: { viewport: { value: "mobile" } },
	render: () => (
		<Dialog defaultOpen>
			<DialogContent>
				<DialogHeader>
					<DialogTitle>Review settings</DialogTitle>
				</DialogHeader>
				<DialogBody>
					<div className="h-96" />
					<Popover>
						<PopoverTrigger>Open popover</PopoverTrigger>
						<PopoverContent className="w-80" aria-label="Review settings">
							{cardBody}
						</PopoverContent>
					</Popover>
					<div className="h-96" />
				</DialogBody>
			</DialogContent>
		</Dialog>
	),
	play: async () => {
		const body = document.querySelector<HTMLElement>("[data-slot='dialog-body']");
		if (body == null) {
			throw new Error("The dialog rendered no body, so nothing here can scroll.");
		}
		const trigger = screen.getByRole("button", { name: "Open popover" });
		await userEvent.click(trigger);
		const popup = await settledPopup();

		await expectOverlayFollowsTrigger(trigger, popup, () => {
			body.scrollTop += 40;
		});
	},
});

/** The same trade inside a scroll container, which is how the sidebar and every long list behave. */
export const FollowsTriggerInScrollArea = meta.story({
	globals: { viewport: { value: "mobile" } },
	render: () => (
		<ScrollArea className="h-64 w-full border">
			<div className="p-4">
				<div className="h-40" />
				<DropdownMenu>
					<DropdownMenuTrigger>Open menu</DropdownMenuTrigger>
					<DropdownMenuContent align="end">
						<DropdownMenuItem>{menuItemLabel}</DropdownMenuItem>
					</DropdownMenuContent>
				</DropdownMenu>
				<div className="h-96" />
			</div>
		</ScrollArea>
	),
	play: async ({ canvasElement }) => {
		const viewport = canvasElement.querySelector<HTMLElement>("[data-slot='scroll-area-viewport']");
		if (viewport == null) {
			throw new Error("The scroll area rendered no viewport, so nothing here can scroll.");
		}
		const trigger = screen.getByRole("button", { name: "Open menu" });
		await userEvent.click(trigger);
		const popup = await settledPopup();

		await expectOverlayFollowsTrigger(trigger, popup, () => {
			viewport.scrollTop += 40;
		});
	},
});

export const OversizedDropdownMenu = meta.story({
	render: () => (
		<Page>
			<DropdownMenu>
				<DropdownMenuTrigger>Open wide menu</DropdownMenuTrigger>
				<DropdownMenuContent className="w-[200vw]" align="end">
					<DropdownMenuItem>View workspace settings</DropdownMenuItem>
				</DropdownMenuContent>
			</DropdownMenu>
		</Page>
	),
	play: async () => {
		await userEvent.click(screen.getByRole("button", { name: "Open wide menu" }));
		const popup = await settledPopup();
		const bounds = popup.getBoundingClientRect();
		await expect(bounds.left).toBeGreaterThanOrEqual(0);
		await expect(bounds.right).toBeLessThanOrEqual(window.innerWidth);
		await expectNoPageOverflow();
	},
});
