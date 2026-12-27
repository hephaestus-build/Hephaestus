import {
	CollapsiblePanel,
	Collapsible as CollapsiblePrimitive,
	CollapsibleTrigger as CollapsibleTriggerPrimitive,
} from "@ui-sdk/react/collapsible";
import { ChevronRightIcon } from "lucide-react";
import type { ComponentProps, ReactNode } from "react";

import { partClass } from "./part-class";

/**
 * **Use it** for optional details that expand in place below a trigger.
 * **Not for** several related sections that open independently. Use Accordion.
 *
 * The panel unmounts when it closes. Use `keepMounted` to preserve an unfinished edit.
 * A disabled trigger stays in the tab order. Closing the panel from inside returns focus to the trigger.
 *
 * Use `CollapsibleSummary` directly before the content for a disclosure with a chevron.
 * Use `CollapsibleTrigger` to supply a custom control, such as a sidebar item.
 *
 * [APG disclosure](https://www.w3.org/WAI/ARIA/apg/patterns/disclosure/) · [UI SDK](https://ui-sdk.dev/docs/react/components/collapsible)
 */
function Collapsible(props: ComponentProps<typeof CollapsiblePrimitive>) {
	return <CollapsiblePrimitive {...props} />;
}

/* `tabIndex={0}`, which a caller can override, for the reason in `button.tsx`. */
/** Toggles the panel and exposes its expanded state. */
function CollapsibleTrigger({
	tabIndex = 0,
	...props
}: ComponentProps<typeof CollapsibleTriggerPrimitive>) {
	return <CollapsibleTriggerPrimitive tabIndex={tabIndex} {...props} />;
}

/** A text trigger with a rotating chevron. Its adjacent panel animates to the height measured by UI SDK. */
function CollapsibleSummary({
	className,
	children,
	...props
}: Omit<ComponentProps<typeof CollapsibleTrigger>, "children"> & { children: ReactNode }) {
	return (
		<CollapsibleTrigger
			className={partClass(
				"disclosure-summary group/summary flex min-h-9 w-fit max-w-full items-center gap-1.5 rounded-md text-start text-sm font-medium wrap-anywhere underline-offset-4 hover:underline focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-ring aria-disabled:pointer-events-none aria-disabled:opacity-50",
				className,
			)}
			{...props}
		>
			<ChevronRightIcon
				aria-hidden
				className="size-4 shrink-0 text-muted-foreground transition-transform duration-150 ease-enter group-data-open/summary:rotate-90 motion-reduce:transition-none rtl:-scale-x-100"
			/>
			{children}
		</CollapsibleTrigger>
	);
}

/** Holds the details that the trigger reveals. */
function CollapsibleContent(props: ComponentProps<typeof CollapsiblePanel>) {
	return <CollapsiblePanel {...props} />;
}

export { Collapsible, CollapsibleContent, CollapsibleSummary, CollapsibleTrigger };
