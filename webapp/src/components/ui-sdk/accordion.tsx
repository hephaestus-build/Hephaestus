/**
 * ⚠️ Not a registry install. Hephaestus owns this file, and `shadcn add` never writes here.
 * UI SDK supplies the behavior: keyboard, focus, ARIA and open state. This file supplies the markup,
 * the classes and the props, which match `@/components/ui/accordion` export for export, so a caller
 * moves between the two by its import path. DESIGN.md § Behavior layer says when to use which.
 *
 * It carries the divergences of `ui/accordion.tsx`: `variant="card"`, `headingLevel` and the header
 * sizing. One class differs: `focus-visible:outline-hidden`, not `outline-none`, so keyboard focus
 * stays visible in forced-colors mode (`hephaestus/focus-outline-in-forced-colors`).
 *
 * The trigger takes `tabIndex={0}`, as Base UI's does. Safari's default Tab order skips a plain
 * `<button>` (only Option-Tab reaches it), and without it the triggers drop out of the Tab order
 * that the Base UI controls around them keep.
 */
import {
	AccordionHeader,
	AccordionPanel,
	Accordion as AccordionPrimitive,
	AccordionItem as AccordionItemPrimitive,
	AccordionTrigger as AccordionTriggerPrimitive,
} from "@ui-sdk/react/accordion";
import { ChevronDownIcon, ChevronUpIcon } from "lucide-react";
import type { ComponentProps, ReactNode } from "react";

import { cn } from "cn";

/** Only a string: UI SDK also takes a function of the part's state, which `ui/accordion` does not. */
type Styled<P> = Omit<P, "className"> & { className?: string };

function Accordion({ className, ...props }: Styled<ComponentProps<typeof AccordionPrimitive>>) {
	return <AccordionPrimitive className={cn("flex w-full flex-col", className)} {...props} />;
}

function AccordionItem({
	className,
	variant = "default",
	...props
}: Styled<ComponentProps<typeof AccordionItemPrimitive>> & { variant?: "default" | "card" }) {
	return (
		<AccordionItemPrimitive
			data-variant={variant}
			className={cn(
				variant === "card" ? "rounded-lg border bg-card" : "not-last:border-b",
				className,
			)}
			{...props}
		/>
	);
}

/**
 * A trigger is a heading, so its level follows the page it sits in (WCAG 2.2 SC 1.3.1). The header,
 * not the trigger, is the layout item in a flex row or a grid cell, so it takes the full width.
 */
function AccordionTrigger({
	className,
	children,
	headingLevel = 3,
	...props
}: Styled<ComponentProps<typeof AccordionTriggerPrimitive>> & {
	headingLevel?: 2 | 3 | 4 | 5;
	children?: ReactNode;
}) {
	const Heading = `h${headingLevel}` as const;
	return (
		<AccordionHeader render={<Heading />} className="flex w-full min-w-0 flex-1">
			<AccordionTriggerPrimitive
				tabIndex={0}
				className={cn(
					"group/accordion-trigger relative flex min-w-0 flex-1 items-start justify-between rounded-lg border border-transparent py-2.5 text-left text-sm font-medium transition-all hover:underline focus-visible:border-ring focus-visible:ring-3 focus-visible:ring-ring/50 focus-visible:outline-hidden aria-disabled:pointer-events-none aria-disabled:opacity-50 **:data-[slot=accordion-trigger-icon]:ml-auto **:data-[slot=accordion-trigger-icon]:size-4 **:data-[slot=accordion-trigger-icon]:text-muted-foreground",
					className,
				)}
				{...props}
			>
				{children}
				<ChevronDownIcon
					data-slot="accordion-trigger-icon"
					className="pointer-events-none shrink-0 group-aria-expanded/accordion-trigger:hidden"
				/>
				<ChevronUpIcon
					data-slot="accordion-trigger-icon"
					className="pointer-events-none hidden shrink-0 group-aria-expanded/accordion-trigger:inline"
				/>
			</AccordionTriggerPrimitive>
		</AccordionHeader>
	);
}

function AccordionContent({
	className,
	children,
	...props
}: Styled<ComponentProps<typeof AccordionPanel>> & { children?: ReactNode }) {
	return (
		<AccordionPanel
			className="overflow-hidden text-sm data-open:animate-accordion-down data-closed:animate-accordion-up"
			{...props}
		>
			<div
				className={cn(
					"h-(--accordion-panel-height) pt-0 pb-2.5 data-ending-style:h-0 data-starting-style:h-0 [&_a]:underline [&_a]:underline-offset-3 [&_a]:hover:text-foreground [&_p:not(:last-child)]:mb-4",
					className,
				)}
			>
				{children}
			</div>
		</AccordionPanel>
	);
}

export { Accordion, AccordionContent, AccordionItem, AccordionTrigger };
