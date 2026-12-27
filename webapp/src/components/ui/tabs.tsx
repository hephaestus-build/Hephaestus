import {
	TabsIndicator,
	TabsList as TabsListPrimitive,
	TabsPanel,
	Tabs as TabsPrimitive,
	TabsTab,
} from "@ui-sdk/react/tabs";
import { cva, type VariantProps } from "class-variance-authority";
import type { ComponentProps, ReactNode } from "react";

import { cn } from "cn";

/**
 * **Use it** for related views of the same subject, such as a review summary and its files.
 * **Not for** a choice that a form submits. Use RadioGroup.
 *
 * Panels supply their own empty, loading and error messages. Tabs can have no selection.
 *
 * Do: give the list an accessible name and each tab a short label.
 * Don't: use tabs for links that navigate to unrelated pages.
 *
 * [APG tabs](https://www.w3.org/WAI/ARIA/apg/patterns/tabs/) · [UI SDK](https://ui-sdk.dev/docs/react/components/tabs)
 */
function Tabs<Value extends string>({
	className,
	orientation = "horizontal",
	...props
}: Omit<ComponentProps<typeof TabsPrimitive<Value>>, "className"> & { className?: string }) {
	return (
		<TabsPrimitive
			orientation={orientation}
			className={cn(
				"group/tabs flex min-w-0 gap-2 data-[orientation=horizontal]:flex-col",
				className,
			)}
			{...props}
		/>
	);
}

const tabsListVariants = cva(
	"group/tabs-list relative inline-flex w-fit max-w-full items-stretch justify-center rounded-lg p-0.75 text-muted-foreground group-data-[orientation=horizontal]/tabs:min-h-8 group-data-[orientation=vertical]/tabs:h-fit group-data-[orientation=vertical]/tabs:flex-col data-[variant=line]:rounded-none",
	{
		variants: {
			variant: {
				default: "bg-muted",
				line: "gap-1 bg-transparent",
			},
		},
		defaultVariants: {
			variant: "default",
		},
	},
);

/** Names the group. The marker follows the selected tab, including when a label wraps. */
function TabsList({
	className,
	variant = "default",
	children,
	...props
}: Omit<ComponentProps<typeof TabsListPrimitive>, "className" | "children"> &
	VariantProps<typeof tabsListVariants> & { className?: string; children?: ReactNode }) {
	return (
		<TabsListPrimitive
			data-variant={variant}
			className={cn(tabsListVariants({ variant }), className)}
			{...props}
		>
			<TabsIndicator
				className={cn(
					"pointer-events-none absolute top-0 left-0 h-(--active-tab-height) w-(--active-tab-width) translate-x-(--active-tab-left) translate-y-(--active-tab-top) duration-150 ease-enter not-data-visible:hidden group-has-[:focus-visible]/tabs-list:transition-none data-[activation-direction=none]:transition-none motion-safe:transition-[translate,width,height]",
					variant === "line"
						? "after:absolute after:rounded-full after:bg-highlight data-horizontal:after:inset-x-0 data-horizontal:after:-bottom-1 data-horizontal:after:h-0.5 data-vertical:after:inset-y-0 data-vertical:after:-end-1 data-vertical:after:w-0.5"
						: "rounded-md bg-background shadow-xs ring-1 ring-foreground/5 dark:bg-input/50 dark:ring-foreground/10",
				)}
			/>
			{children}
		</TabsListPrimitive>
	);
}

/** Selects the panel with the same value. */
function TabsTrigger({
	className,
	...props
}: Omit<ComponentProps<typeof TabsTab>, "className" | "children"> & {
	className?: string;
	children?: ReactNode;
}) {
	return (
		<TabsTab
			// `aria-disabled:`, never `disabled:`: a disabled tab stays focusable, as the tabs pattern asks,
			// so it carries `aria-disabled` and never the native attribute — a `disabled:` rule compiles
			// to `&:disabled` and matches nothing.
			className={cn(
				"relative inline-flex min-w-0 flex-auto items-center justify-center gap-1.5 rounded-md border border-transparent px-1.5 py-0.5 text-sm font-medium wrap-anywhere text-muted-foreground transition-colors group-data-[orientation=vertical]/tabs:w-full group-data-[orientation=vertical]/tabs:justify-start hover:text-foreground focus-visible:border-ring focus-visible:ring-3 focus-visible:ring-focus-halo focus-visible:outline-1 focus-visible:outline-ring has-data-[icon=inline-end]:pe-1 has-data-[icon=inline-start]:ps-1 aria-disabled:pointer-events-none aria-disabled:opacity-50 data-[selected]:text-foreground [&_svg]:pointer-events-none [&_svg]:shrink-0 [&_svg:not([class*='size-'])]:size-4",
				className,
			)}
			{...props}
		/>
	);
}

/** Shows the selected view and takes its name from its tab. */
function TabsContent({
	className,
	...props
}: Omit<ComponentProps<typeof TabsPanel>, "className"> & { className?: string }) {
	return (
		<TabsPanel
			className={cn(
				"min-w-0 flex-1 rounded-lg text-sm focus-visible:ring-3 focus-visible:ring-focus-halo focus-visible:outline-1 focus-visible:outline-ring",
				className,
			)}
			{...props}
		/>
	);
}

export { Tabs, TabsContent, TabsList, TabsTrigger, tabsListVariants };
