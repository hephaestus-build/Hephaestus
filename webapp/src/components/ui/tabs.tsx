import {
	TabsList as TabsListPrimitive,
	TabsPanel,
	Tabs as TabsPrimitive,
	TabsTab,
} from "@ui-sdk/react/tabs";
import { cva, type VariantProps } from "class-variance-authority";
import type { ComponentProps, ReactNode } from "react";

import { cn } from "cn";

/*
 * Deliberate choices:
 *
 * 1. `TabsContent` draws a focus ring: the half-transparent ring and a solid 1 px outline in the
 *    ring colour. A panel with nothing tabbable inside is a tab stop of its own, which
 *    upstream's bare `outline-none` leaves with no sign that it has focus (WCAG 2.2 SC 2.4.7). The
 *    `outline-none` goes too: it sets the outline style to `none`, which voids `outline-1`.
 *    Upstream report: https://github.com/shadcn-ui/ui/issues/7128
 */
/**
 * **Use it** for related views of the same subject, such as a review summary and its files.
 * **Not for** a choice that a form submits. Use RadioGroup.
 *
 * Panels supply their own empty, loading and error messages. Tabs can have no selection.
 *
 * Do: give the list an accessible name and each tab a short label.
 * Don't: use tabs for links that navigate to unrelated pages.
 *
 * [APG tabs](https://www.w3.org/WAI/ARIA/apg/patterns/tabs/) · [UI SDK](https://ui-sdk.dev/docs/components/tabs)
 */
function Tabs<Value extends string>({
	className,
	orientation = "horizontal",
	...props
}: Omit<ComponentProps<typeof TabsPrimitive<Value>>, "className"> & { className?: string }) {
	return (
		<TabsPrimitive
			orientation={orientation}
			className={cn("group/tabs flex gap-2 data-[orientation=horizontal]:flex-col", className)}
			{...props}
		/>
	);
}

const tabsListVariants = cva(
	"group/tabs-list inline-flex w-fit items-center justify-center rounded-lg p-0.75 text-muted-foreground group-data-[orientation=horizontal]/tabs:h-8 group-data-[orientation=vertical]/tabs:h-fit group-data-[orientation=vertical]/tabs:flex-col data-[variant=line]:rounded-none",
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

/** Names the group and presents the tabs in a row or column. */
function TabsList({
	className,
	variant = "default",
	...props
}: Omit<ComponentProps<typeof TabsListPrimitive>, "className"> &
	VariantProps<typeof tabsListVariants> & { className?: string }) {
	return (
		<TabsListPrimitive
			data-variant={variant}
			className={cn(tabsListVariants({ variant }), className)}
			{...props}
		/>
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
				"relative inline-flex h-[calc(100%-1px)] flex-1 items-center justify-center gap-1.5 rounded-md border border-transparent px-1.5 py-0.5 text-sm font-medium whitespace-nowrap text-foreground/60 transition-all group-data-[orientation=vertical]/tabs:w-full group-data-[orientation=vertical]/tabs:justify-start hover:text-foreground focus-visible:border-ring focus-visible:ring-3 focus-visible:ring-focus-halo focus-visible:outline-1 focus-visible:outline-ring has-data-[icon=inline-end]:pr-1 has-data-[icon=inline-start]:pl-1 aria-disabled:pointer-events-none aria-disabled:opacity-50 group-data-[variant=default]/tabs-list:data-[selected]:shadow-sm group-data-[variant=line]/tabs-list:data-[selected]:shadow-none dark:text-muted-foreground dark:hover:text-foreground [&_svg]:pointer-events-none [&_svg]:shrink-0 [&_svg:not([class*='size-'])]:size-4",
				"group-data-[variant=line]/tabs-list:bg-transparent group-data-[variant=line]/tabs-list:data-[selected]:bg-transparent dark:group-data-[variant=line]/tabs-list:data-[selected]:border-transparent dark:group-data-[variant=line]/tabs-list:data-[selected]:bg-transparent",
				"data-[selected]:bg-background data-[selected]:text-foreground dark:data-[selected]:border-input dark:data-[selected]:bg-input/30 dark:data-[selected]:text-foreground",
				"after:absolute after:bg-foreground after:opacity-0 after:transition-opacity group-data-[orientation=horizontal]/tabs:after:inset-x-0 group-data-[orientation=horizontal]/tabs:after:bottom-[-5px] group-data-[orientation=horizontal]/tabs:after:h-0.5 group-data-[orientation=vertical]/tabs:after:inset-y-0 group-data-[orientation=vertical]/tabs:after:-right-1 group-data-[orientation=vertical]/tabs:after:w-0.5 group-data-[variant=line]/tabs-list:data-[selected]:after:opacity-100",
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
				"flex-1 rounded-lg text-sm focus-visible:ring-3 focus-visible:ring-focus-halo focus-visible:outline-1 focus-visible:outline-ring",
				className,
			)}
			{...props}
		/>
	);
}

export { Tabs, TabsContent, TabsList, TabsTrigger, tabsListVariants };
