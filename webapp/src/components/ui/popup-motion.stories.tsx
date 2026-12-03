import { checkPattern } from "@ui-sdk/core/testing";
import {
	Dialog,
	DialogClose,
	DialogContent,
	DialogTitle,
	DialogTrigger,
} from "@ui-sdk/react/dialog";
import { expect, fn, screen, waitFor, within } from "storybook/test";
import preview from "#.storybook/preview";

import { Button } from "@/components/ui/button";
import {
	InstantProvider,
	POPUP_MOTION,
	useInstant,
	useInstantOpenChange,
} from "@/components/ui/popup-motion";
import { withAnimationTime } from "@/stories/animation-time";
import { expectNoPageOverflow } from "@/stories/reflow";

const meta = preview.meta({
	component: MotionExample,
	tags: ["!dev"],
	globals: { viewport: { value: "reflow" } },
	parameters: { layout: "centered", chromatic: { disableSnapshot: true } },
	args: { onOpenChangeComplete: fn<(open: boolean) => void>() },
	render: (args) => <MotionExample {...args} />,
});

function MotionExample({
	onOpenChangeComplete,
}: {
	onOpenChangeComplete: (open: boolean) => void;
}) {
	const motion = useInstantOpenChange(undefined, onOpenChangeComplete);
	return (
		<section aria-label="Review controls">
			<InstantProvider instant={motion.instant}>
				<Dialog
					onOpenChange={motion.onOpenChange}
					onOpenChangeComplete={motion.onOpenChangeComplete}
				>
					<DialogTrigger render={<Button />}>Open review</DialogTrigger>
					<ReviewPopup />
				</Dialog>
			</InstantProvider>
		</section>
	);
}

function ReviewPopup() {
	return (
		<DialogContent
			data-instant={useInstant() ? "" : undefined}
			className={`m-auto rounded-lg bg-background p-4 text-foreground duration-10000! ${POPUP_MOTION}`}
		>
			<DialogTitle>Review details</DialogTitle>
			<DialogClose render={<Button />}>Close review</DialogClose>
		</DialogContent>
	);
}

function transitions(popup: HTMLElement) {
	return popup.getAnimations().filter((animation) => animation instanceof CSSTransition);
}

export const KeyboardOpenIsInstant = meta.story({
	play: async ({ args, canvas, userEvent }) => {
		const trigger = canvas.getByRole("button", { name: "Open review" });
		await userEvent.tab();
		await expect(trigger).toHaveFocus();
		await userEvent.keyboard("{Enter}");
		const popup = await screen.findByRole("dialog", { name: "Review details" });
		const close = within(popup).getByRole("button", { name: "Close review" });
		await expect(popup).toHaveAttribute("data-open");
		await expect(popup).toHaveAttribute("data-instant");
		await expect(getComputedStyle(popup).transitionProperty).toBe("none");
		await waitFor(async () => expect(close).toHaveFocus());
		await waitFor(async () => expect(args.onOpenChangeComplete).toHaveBeenCalledWith(true));
		await expectNoPageOverflow();
		await checkPattern(popup, "dialog");
	},
});

export const PointerOpenAndExitAnimate = meta.story({
	decorators: [withAnimationTime()],
	play: async ({ args, canvas, userEvent }) => {
		const region = canvas.getByRole("region", { name: "Review controls" });
		const trigger = within(region).getByRole("button", { name: "Open review" });
		await userEvent.click(trigger);
		const popup = await screen.findByRole("dialog", { name: "Review details" });
		await expect(region).toContainElement(popup);
		await expect(popup).toHaveAttribute("data-open");
		await expect(popup).not.toHaveAttribute("data-instant");
		const reducedMotion = window.matchMedia("(prefers-reduced-motion: reduce)").matches;
		const properties = reducedMotion ? ["opacity"] : ["opacity", "scale"];
		await waitFor(async () => {
			await expect(
				transitions(popup)
					.map((transition) => transition.transitionProperty)
					.sort(),
			).toEqual(properties);
		});
		// Finish the browser's transitions directly so the test controls when each phase ends.
		for (const transition of transitions(popup)) {
			transition.finish();
		}
		await waitFor(async () => expect(args.onOpenChangeComplete).toHaveBeenCalledWith(true));
		await expectNoPageOverflow();

		await userEvent.click(within(popup).getByRole("button", { name: "Close review" }));
		await waitFor(async () => expect(popup).toHaveAttribute("data-ending-style"));
		await expect(popup).toHaveAttribute("data-closed");
		await expect(region).toContainElement(popup);
		await expect(args.onOpenChangeComplete).not.toHaveBeenCalledWith(false);
		const exit = transitions(popup);
		await expect(exit.map((transition) => transition.transitionProperty).sort()).toEqual(
			properties,
		);
		for (const transition of exit) {
			transition.finish();
		}
		await waitFor(async () => expect(popup).not.toBeInTheDocument());
		await expect(args.onOpenChangeComplete).toHaveBeenLastCalledWith(false);
		await expect(trigger).toHaveFocus();
	},
});
