import {
	SelectClear as SelectClearPrimitive,
	SelectEmpty as SelectEmptyPrimitive,
	SelectInput as SelectInputPrimitive,
	SelectList as SelectListPrimitive,
	SelectStatus as SelectStatusPrimitive,
} from "@ui-sdk/react/select";
import { SearchIcon, XIcon } from "lucide-react";
import type * as React from "react";

import { cn } from "cn";

import type { AccessibleNameProps } from "@/components/ui/accessible-name";
import { buttonVariants } from "@/components/ui/button";
import { SelectItems } from "@/components/ui/select";

// The parts a searchable, clearable `Select` adds. They live apart from `select.tsx`, so a route
// with only a plain `Select` does not load them (webapp/AGENTS.md § Routing, the bundle budget).

/** Only a string: UI SDK also takes a function of the part's state, which no caller needs. */
type Styled<P> = Omit<P, "className"> & { className?: string };

/**
 * The search field at the top of a select's list, with the list it filters, its empty message and a
 * Clear beside the trigger. Opening the list focuses the field, and closing empties it.
 *
 * **Use it** for a select with more options than a reader scans at a glance, like a filter of
 * practices or repositories, and with `multiple` for a filter that takes several.
 * **Not for** a few options: use `Select` alone. Not for free text that need not match an option:
 * use `Input`.
 *
 * Do: put `SelectClear` beside the trigger, where Tab reaches it. Don't: put a control inside the
 * list: Tab from the field closes the list.
 *
 * [APG combobox](https://www.w3.org/WAI/ARIA/apg/patterns/combobox/) · [UI SDK](https://ui-sdk.dev/docs/react/components/select)
 */
function SelectInput({
	className,
	...props
}: Styled<React.ComponentProps<typeof SelectInputPrimitive>>) {
	return (
		<div className="relative">
			<SearchIcon
				aria-hidden
				className="pointer-events-none absolute start-2 top-1/2 size-4 -translate-y-1/2 text-muted-foreground"
			/>
			<SelectInputPrimitive
				className={cn(
					"field-surface h-9 w-full min-w-0 ps-7.5 pe-2 text-base outline-hidden placeholder:text-muted-foreground focus-visible:border-ring focus-visible:ring-2 focus-visible:ring-focus-halo disabled:cursor-not-allowed disabled:opacity-50 pointer-fine:text-sm",
					className,
				)}
				{...props}
			/>
		</div>
	);
}

type SelectListProps = Omit<
	Styled<React.ComponentProps<typeof SelectListPrimitive>>,
	"aria-label" | "aria-labelledby"
> &
	AccessibleNameProps;

/**
 * The list scrolls under a fixed search field. Omit children to show the matching options
 * from the root, or supply SelectItem children for custom rows.
 */
function SelectList({ className, children, ...props }: SelectListProps) {
	return (
		<SelectListPrimitive
			className={cn(
				"max-h-72 scroll-py-1 overflow-x-hidden overflow-y-auto overscroll-contain pt-1.5 outline-none",
				className,
			)}
			{...props}
		>
			{children ?? <SelectItems />}
		</SelectListPrimitive>
	);
}

/** Shows a message while the search matches nothing. */
function SelectEmpty({
	className,
	...props
}: Styled<React.ComponentProps<typeof SelectEmptyPrimitive>>) {
	return (
		<SelectEmptyPrimitive
			className={cn("py-6 text-center text-sm text-muted-foreground empty:hidden", className)}
			{...props}
		/>
	);
}

type SelectClearProps = Omit<
	Styled<React.ComponentProps<typeof SelectClearPrimitive>>,
	"aria-label" | "aria-labelledby"
> &
	AccessibleNameProps;

/**
 * Selects nothing and returns focus to the trigger. It sits beside the trigger, where Tab reaches it:
 * Tab from inside the list closes the list. Shown while something is selected. An X by default.
 */
function SelectClear({ className, children, ...props }: SelectClearProps) {
	return (
		<SelectClearPrimitive
			// Safari otherwise skips buttons in the default Tab order.
			tabIndex={0}
			className={cn(buttonVariants({ variant: "ghost", size: "icon-sm" }), className)}
			{...props}
		>
			{children ?? <XIcon aria-hidden />}
		</SelectClearPrimitive>
	);
}

/** Put after SelectList to announce loading, failure, or the result count. Supply status on Select. */
function SelectStatus({
	className,
	...props
}: Styled<React.ComponentProps<typeof SelectStatusPrimitive>>) {
	return (
		<SelectStatusPrimitive
			className={cn(
				"px-2 py-1.5 text-sm wrap-anywhere text-muted-foreground empty:hidden",
				className,
			)}
			{...props}
		/>
	);
}

export { SelectClear, SelectEmpty, SelectInput, SelectList, SelectStatus };
