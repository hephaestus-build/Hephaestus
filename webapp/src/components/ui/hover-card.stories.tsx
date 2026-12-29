import { expect, fn, screen, waitFor } from "storybook/test";
import preview from "#.storybook/preview";

import { HoverCard, HoverCardTrigger, HoverCardContent } from "@/components/ui/hover-card";
import { settledPopup } from "@/stories/overlay";
import { expectNoPageOverflow, expectWithinViewport } from "@/stories/reflow";

const meta = preview.meta({
	component: HoverCard,
	subcomponents: { HoverCardTrigger, HoverCardContent },
	argTypes: {
		delay: { control: { type: "range", min: 0, max: 1000, step: 50 } },
		closeDelay: { control: { type: "range", min: 0, max: 500, step: 50 } },
	},
	parameters: { layout: "centered" },
	args: { disabled: false, delay: 600, closeDelay: 300, onOpenChange: fn() },
	render: (args) => (
		<HoverCard {...args}>
			<HoverCardTrigger className="underline" href="#review-summary">
				Review summary
			</HoverCardTrigger>
			<HoverCardContent>Two reviewers asked for changes to the invitation flow.</HoverCardContent>
		</HoverCard>
	),
});

/** Keyboard focus opens the preview. Escape leaves focus on the original link. */
export const Default = meta.story({
	play: async ({ canvas, userEvent, args }) => {
		const link = canvas.getByRole("link", { name: "Review summary" });
		await expect(link).toHaveAttribute("href", "#review-summary");
		await userEvent.tab();
		await expect(await settledPopup()).toHaveTextContent("Two reviewers asked for changes");
		await expect(args.onOpenChange).toHaveBeenCalledWith(
			true,
			expect.objectContaining({ reason: "trigger-focus" }),
		);
		await userEvent.keyboard("{Escape}");
		await waitFor(async () => expect(link).not.toHaveAttribute("data-open"));
		await expect(link).toHaveFocus();
		await expect(args.onOpenChange).toHaveBeenLastCalledWith(
			false,
			expect.objectContaining({ reason: "escape-key" }),
		);
	},
});

/** The preview stays open while the pointer moves from the link into the card. */
export const Hover = meta.story({
	args: { delay: 0, closeDelay: 0 },
	play: async ({ canvas, userEvent, args }) => {
		const link = canvas.getByRole("link", { name: "Review summary" });
		await userEvent.hover(link);
		const card = await settledPopup();
		await expect(args.onOpenChange).toHaveBeenCalledWith(
			true,
			expect.objectContaining({ reason: "trigger-hover" }),
		);
		await userEvent.hover(card);
		await expect(card).toHaveAttribute("data-open");
		await expect(link).not.toHaveFocus();
	},
});

/** Turning previews off keeps the destination reachable by keyboard. */
export const Disabled = meta.story({
	args: { disabled: true },
	play: async ({ canvas, userEvent, args }) => {
		const link = canvas.getByRole("link", { name: "Review summary" });
		await userEvent.tab();
		await expect(link).toHaveFocus();
		await expect(link).toHaveAttribute("href", "#review-summary");
		await expect(screen.queryByText(/Two reviewers/u)).toBeNull();
		await expect(args.onOpenChange).not.toHaveBeenCalled();
	},
});

/** A long repository identifier wraps inside the preview at 320 px. */
export const LongContent = meta.story({
	args: { delay: 0, closeDelay: 0 },
	globals: { viewport: { value: "reflow" } },
	render: (args) => (
		<HoverCard {...args}>
			<HoverCardTrigger href="#repository" className="underline">
				Repository
			</HoverCardTrigger>
			<HoverCardContent>
				workspace-invitation-and-membership-notification-delivery-service
			</HoverCardContent>
		</HoverCard>
	),
	play: async ({ canvas, userEvent }) => {
		await userEvent.hover(canvas.getByRole("link", { name: "Repository" }));
		const card = await settledPopup();
		await expectWithinViewport(card);
		await expect(card.scrollWidth).toBeLessThanOrEqual(card.clientWidth + 1);
		await expectNoPageOverflow();
	},
});

/** The preview remains readable over the dark page. */
export const DarkMode = meta.story({
	...Hover.input,
	globals: { theme: "dark" },
});
