import {
	CarouselIndicatorGroup as CarouselIndicatorGroupPrimitive,
	CarouselIndicator as CarouselIndicatorPrimitive,
	CarouselItem as CarouselItemPrimitive,
	CarouselNext as CarouselNextPrimitive,
	CarouselPrevious as CarouselPreviousPrimitive,
	Carousel as CarouselPrimitive,
	CarouselViewport as CarouselViewportPrimitive,
} from "@ui-sdk/react/carousel";
import { ChevronLeftIcon, ChevronRightIcon } from "lucide-react";
import type { ComponentProps } from "react";

import { cn } from "cn";
import type { AccessibleNameProps } from "@/components/ui/accessible-name";
import { buttonVariants } from "@/components/ui/button";

type Named<P> = Omit<P, "className" | "aria-label" | "aria-labelledby"> &
	AccessibleNameProps & { className?: string };
type Step<P> = Omit<P, "className" | "children"> & { className?: string };

const stepClassName = cn(
	buttonVariants({ variant: "outline", size: "icon" }),
	"aria-disabled:pointer-events-none aria-disabled:opacity-50",
);

/**
 * A short set of slides that a person moves through. It never moves on its own.
 *
 * **Use it** for up to about five items that people compare or browse in any order, such as examples of one practice.
 * **Not for** content that everyone must read, because most people see only the first slide. Use a list. For steps or views, use `Tabs`.
 *
 * Put `CarouselPrevious` and `CarouselNext` above the slides. They then stay in place when a slide is taller.
 * Say how many slides there are in words: `children` can be a function of `page` and `pageCount`. Dots alone are easy to miss.
 *
 * Slides fill the viewport. For more in one view, give each `CarouselItem` a width such as `basis-1/2`, and set `slidesPerPage="auto"`.
 * A swipe, a trackpad, the arrow keys and the buttons all work. Slides out of view leave the tab order.
 *
 * Do: let the next slide show at the edge when people must notice that there is more. Don't: put a form in a slide.
 *
 * [APG carousel](https://www.w3.org/WAI/ARIA/apg/patterns/carousel/) · [UI SDK](https://ui-sdk.dev/docs/react/components/carousel)
 */
function Carousel({
	className,
	...props
}: Omit<
	Named<ComponentProps<typeof CarouselPrimitive>>,
	"playing" | "defaultPlaying" | "onPlayingChange" | "interval" | "orientation"
>) {
	return (
		<CarouselPrimitive
			className={cn("flex w-full min-w-0 flex-col gap-3 px-2", className)}
			{...props}
		/>
	);
}

/**
 * The viewport uses the padding inside Carousel to leave room for focus rings on slide content.
 */
function CarouselViewport({
	className,
	...props
}: Omit<ComponentProps<typeof CarouselViewportPrimitive>, "className"> & { className?: string }) {
	return (
		<CarouselViewportPrimitive
			className={cn(
				"-mx-2 -my-1 [scrollbar-width:none] rounded-xl focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-ring data-dragging:cursor-grabbing data-dragging:select-none",
				className,
			)}
			{...props}
		/>
	);
}

/**
 * One slide. Its padding is the gap, so fractions such as `basis-1/2` need no correction.
 * It takes focus when an arrow key leaves a slide that had focus.
 */
function CarouselItem({
	className,
	...props
}: Omit<ComponentProps<typeof CarouselItemPrimitive>, "className"> & { className?: string }) {
	return (
		<CarouselItemPrimitive
			className={cn(
				"min-w-0 basis-full rounded-xl px-2 py-1 focus-visible:outline-2 focus-visible:-outline-offset-2 focus-visible:outline-ring",
				className,
			)}
			{...props}
		/>
	);
}

/** Goes back one page. On the first page it does nothing and keeps focus. */
function CarouselPrevious({
	className,
	"aria-label": ariaLabel = "Previous slide",
	...props
}: Step<ComponentProps<typeof CarouselPreviousPrimitive>>) {
	return (
		<CarouselPreviousPrimitive
			aria-label={ariaLabel}
			className={cn(stepClassName, className)}
			{...props}
		>
			<ChevronLeftIcon aria-hidden className="rtl:rotate-180" />
		</CarouselPreviousPrimitive>
	);
}

/** Goes forward one page. On the last page it does nothing and keeps focus. */
function CarouselNext({
	className,
	"aria-label": ariaLabel = "Next slide",
	...props
}: Step<ComponentProps<typeof CarouselNextPrimitive>>) {
	return (
		<CarouselNextPrimitive
			aria-label={ariaLabel}
			className={cn(stepClassName, className)}
			{...props}
		>
			<ChevronRightIcon aria-hidden className="rtl:rotate-180" />
		</CarouselNextPrimitive>
	);
}

/** Holds one indicator per page. It is one tab stop, and arrow keys move between pages. */
function CarouselIndicatorGroup({
	className,
	...props
}: Named<ComponentProps<typeof CarouselIndicatorGroupPrimitive>>) {
	return (
		<CarouselIndicatorGroupPrimitive
			className={cn("flex flex-wrap items-center", className)}
			{...props}
		/>
	);
}

/** Goes to one page. Name it for the slide, such as "Explain why". */
function CarouselIndicator({
	className,
	...props
}: Omit<Named<ComponentProps<typeof CarouselIndicatorPrimitive>>, "children">) {
	return (
		<CarouselIndicatorPrimitive
			className={cn(
				"flex size-6 shrink-0 cursor-pointer items-center justify-center rounded-full before:size-2 before:rounded-full before:border before:border-transparent before:bg-control-edge before:transition-[width,background-color] before:duration-200 before:ease-enter not-data-selected:hover:before:bg-foreground focus-visible:ring-3 focus-visible:ring-focus-halo focus-visible:outline-1 focus-visible:outline-ring data-selected:before:w-4 data-selected:before:bg-highlight motion-reduce:before:transition-none",
				className,
			)}
			{...props}
		/>
	);
}

export { CarouselContent } from "@ui-sdk/react/carousel";
export {
	Carousel,
	CarouselIndicator,
	CarouselIndicatorGroup,
	CarouselItem,
	CarouselNext,
	CarouselPrevious,
	CarouselViewport,
};
