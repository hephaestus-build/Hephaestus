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
import { FOCUS_RING } from "@/components/ui/focus";
import { partClass } from "@/components/ui/part-class";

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
}: ComponentProps<typeof TabsPrimitive<Value>>) {
	return (
		<TabsPrimitive
			orientation={orientation}
			className={partClass("flex min-w-0 gap-2 data-horizontal:flex-col", className)}
			{...props}
		/>
	);
}

const tabsListVariants = cva(
	"group/tabs-list relative inline-flex w-fit max-w-full items-stretch text-muted-foreground data-vertical:h-fit data-vertical:flex-col",
	{
		variants: {
			variant: {
				default: "justify-center rounded-lg bg-muted p-0.75 data-horizontal:min-h-8",
				line: "gap-y-1 data-horizontal:flex-wrap data-horizontal:gap-x-4 data-vertical:p-0.75",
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
}: Omit<ComponentProps<typeof TabsListPrimitive>, "children"> &
	VariantProps<typeof tabsListVariants> & { children?: ReactNode }) {
	return (
		<TabsListPrimitive
			data-variant={variant}
			className={partClass(tabsListVariants({ variant }), className)}
			{...props}
		>
			<TabsIndicator
				className={cn(
					"pointer-events-none absolute top-0 left-0 h-(--active-tab-height) w-(--active-tab-width) translate-x-(--active-tab-left) translate-y-(--active-tab-top) duration-150 ease-enter not-data-visible:hidden group-has-[:focus-visible]/tabs-list:transition-none data-[activation-direction=none]:transition-none motion-safe:transition-[translate,width,height]",
					variant === "line"
						? "after:absolute after:rounded-full after:bg-highlight data-horizontal:after:inset-x-0 data-horizontal:after:bottom-0 data-horizontal:after:h-0.5 data-vertical:after:inset-y-0 data-vertical:after:-end-1 data-vertical:after:w-0.5"
						: "rounded-md bg-background shadow-xs ring-1 ring-foreground/5 dark:bg-input/50 dark:ring-foreground/10",
				)}
			/>
			{children}
		</TabsListPrimitive>
	);
}

/** Selects the panel with the same value. */
function TabsTrigger({ className, ...props }: ComponentProps<typeof TabsTab>) {
	return (
		<TabsTab
			className={partClass(
				cn(
					"relative inline-flex min-w-0 flex-auto items-center justify-center gap-1.5 rounded-md border border-transparent px-1.5 py-0.5 text-sm font-medium wrap-anywhere text-muted-foreground transition-colors hover:text-foreground focus-visible:border-ring has-data-[icon=inline-end]:pe-1 has-data-[icon=inline-start]:ps-1 data-[selected]:text-foreground data-disabled:pointer-events-none data-disabled:opacity-50 data-vertical:w-full data-vertical:justify-start [&_svg]:pointer-events-none [&_svg]:shrink-0 [&_svg:not([class*='size-'])]:size-4",
					"group-data-[variant=line]/tabs-list:data-[selected]:font-semibold group-data-[variant=line]/tabs-list:data-horizontal:max-w-full group-data-[variant=line]/tabs-list:data-horizontal:flex-none group-data-[variant=line]/tabs-list:data-horizontal:px-0 group-data-[variant=line]/tabs-list:data-horizontal:pt-0 group-data-[variant=line]/tabs-list:data-horizontal:pb-2",
					FOCUS_RING,
				),
				className,
			)}
			{...props}
		/>
	);
}

/** Shows the selected view and takes its name from its tab. */
function TabsContent({ className, ...props }: ComponentProps<typeof TabsPanel>) {
	return (
		<TabsPanel
			className={partClass(cn("min-w-0 flex-1 rounded-lg text-sm", FOCUS_RING), className)}
			{...props}
		/>
	);
}

export { Tabs, TabsContent, TabsList, TabsTrigger, tabsListVariants };
