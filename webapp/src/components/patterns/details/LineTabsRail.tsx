import { mergeProps, renderElement } from "@ui-sdk/react/primitive";

import { cn } from "cn";
import type { ElementProps } from "@/components/ui/element-props";
import { FOCUS_RING } from "@/components/ui/focus";
import { Skeleton } from "@/components/ui/skeleton";
import type { PageId } from "@/domain/navigation/navigation-labels";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import { formatNumber } from "@/lib/numbers";

/**
 * The row that holds line tabs and the controls beside them, with one line under all of it.
 *
 * **Use it** for tabs that are pages or sections with an address: put `LineTabsLink` items in a navigation landmark, and the controls of the page at the other end.
 * **Not for** views that change in place without an address: use `Tabs` with `variant="line"` on its list. Not for a choice between two or three modes: use `SegmentedControl`.
 *
 * `LineTabCount` adds a count and omits one that is unknown. `LineTabsSkeleton` holds the place of the
 * tabs while the page loads. `PageTabLink` is the tab of a page that brings its own header.
 */
export function LineTabsRail({ className, render, ...props }: ElementProps<"div">) {
	return renderElement(
		"div",
		mergeProps(
			{
				className: cn(
					"relative flex flex-wrap items-end justify-between gap-x-6 gap-y-2 before:pointer-events-none before:absolute before:inset-x-0 before:bottom-0 before:h-px before:bg-border",
					className,
				),
			},
			props,
		),
		render,
	);
}

/** Omit an unknown count. Keep a space before a known count in the accessible name. */
export function LineTabCount({ count }: { count: number | undefined }) {
	if (count === undefined) {
		return null;
	}
	return (
		<>
			{" "}
			<span className="font-normal text-muted-foreground tabular-nums">{formatNumber(count)}</span>
		</>
	);
}

/** Use a router link in a navigation landmark. The router marks the current page with aria-current. */
export function LineTabsLink({ className, render, ...props }: ElementProps<"a">) {
	return renderElement(
		"a",
		mergeProps(
			{
				className: cn(
					"relative inline-flex items-center gap-1.5 rounded-sm pb-2 text-sm font-medium whitespace-nowrap text-muted-foreground transition-colors hover:text-foreground",
					"after:absolute after:inset-x-0 after:bottom-0 after:h-0.5 after:rounded-full after:bg-highlight after:opacity-0 after:transition-opacity",
					"aria-[current=page]:font-semibold aria-[current=page]:text-foreground aria-[current=page]:after:opacity-100",
					FOCUS_RING,
					className,
				),
			},
			props,
		),
		render,
	);
}

/**
 * A tab whose page brings its own header. The same tab in the new header takes the focus of this one.
 */
export function PageTabLink({ page, ...props }: ElementProps<"a"> & { page: PageId }) {
	const id = `page-tab-${page}`;
	return <LineTabsLink {...props} id={id} ref={useFocusOnLeave(id)} />;
}

/** Match the number of tabs that the page will show after it loads. */
export function LineTabsSkeleton({ tabs }: { tabs: number }) {
	return (
		<LineTabsRail aria-hidden>
			<div className="flex min-w-0 gap-x-4 pb-2">
				{Array.from({ length: tabs }, (_, index) => (
					<Skeleton key={index} className="h-5 w-24" />
				))}
			</div>
		</LineTabsRail>
	);
}
