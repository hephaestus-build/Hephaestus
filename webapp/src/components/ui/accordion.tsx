import {
	AccordionHeader,
	AccordionPanel,
	Accordion as AccordionPrimitive,
	AccordionItem as AccordionItemPrimitive,
	AccordionTrigger as AccordionTriggerPrimitive,
} from "@ui-sdk/react/accordion";
import { ChevronDownIcon } from "lucide-react";
import type { ComponentProps, ReactNode } from "react";

import { cn } from "cn";
import { partClass } from "./part-class";

/**
 * **Use it** for related sections that each have a heading. Use `multiple` to compare panels.
 * **Not for** a single section. Use Collapsible.
 *
 * Set the heading level to match the page. Tab moves between headings. Enter or Space toggles a panel.
 *
 * [APG accordion](https://www.w3.org/WAI/ARIA/apg/patterns/accordion/) · [UI SDK](https://ui-sdk.dev/docs/react/components/accordion)
 */
function Accordion<Value extends string>({
	className,
	...props
}: ComponentProps<typeof AccordionPrimitive<Value>>) {
	return (
		<AccordionPrimitive<Value>
			className={partClass(
				"flex w-full min-w-0 flex-col has-[>[data-variant=card]]:gap-2",
				className,
			)}
			{...props}
		/>
	);
}

/** A section with a stable value. The card variant gives each section its own edge. */
function AccordionItem({
	className,
	variant = "default",
	...props
}: ComponentProps<typeof AccordionItemPrimitive> & { variant?: "default" | "card" }) {
	return (
		<AccordionItemPrimitive
			data-variant={variant}
			className={partClass(
				variant === "card"
					? "accordion-card min-w-0 rounded-xl border bg-card text-card-foreground"
					: "min-w-0 not-last:border-b",
				className,
			)}
			{...props}
		/>
	);
}

/** Choose the level below the section heading. A disabled trigger stays in the tab order. */
function AccordionTrigger({
	className,
	children,
	headingLevel = 3,
	...props
}: Omit<ComponentProps<typeof AccordionTriggerPrimitive>, "children"> & {
	headingLevel?: 2 | 3 | 4 | 5;
	children?: ReactNode;
}) {
	const Heading = `h${headingLevel}` as const;
	return (
		<AccordionHeader render={<Heading />} className="flex w-full min-w-0 flex-1">
			<AccordionTriggerPrimitive
				tabIndex={0}
				className={partClass(
					"group/accordion-trigger relative flex min-w-0 flex-1 items-center justify-between gap-3 rounded-lg py-3 text-start text-sm font-medium wrap-anywhere underline-offset-4 transition-colors hover:underline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-ring aria-disabled:pointer-events-none aria-disabled:opacity-50",
					className,
				)}
				{...props}
			>
				{children}
				<ChevronDownIcon
					aria-hidden
					data-slot="accordion-trigger-icon"
					className="pointer-events-none ms-auto size-4 shrink-0 text-muted-foreground transition-transform duration-150 ease-enter group-data-open/accordion-trigger:rotate-180 motion-reduce:transition-none"
				/>
			</AccordionTriggerPrimitive>
		</AccordionHeader>
	);
}

/** The SDK measures the panel, including its padding, before it moves. */
function AccordionContent({
	className,
	children,
	...props
}: Omit<ComponentProps<typeof AccordionPanel>, "children" | "className"> & {
	className?: string;
	children?: ReactNode;
}) {
	return (
		<AccordionPanel
			className="h-(--accordion-panel-height) overflow-clip text-sm transition-[height,opacity] duration-200 ease-enter focus-within:overflow-visible data-ending-style:h-0 data-ending-style:opacity-0 data-ending-style:duration-150 data-ending-style:ease-exit data-starting-style:h-0 data-starting-style:opacity-0 motion-reduce:transition-none"
			{...props}
		>
			<div
				className={cn(
					"pb-3 leading-relaxed wrap-anywhere [&_a]:underline [&_a]:underline-offset-3 [&_a]:hover:text-foreground [&_p:not(:last-child)]:mb-4",
					className,
				)}
			>
				{children}
			</div>
		</AccordionPanel>
	);
}

export { Accordion, AccordionContent, AccordionItem, AccordionTrigger };
