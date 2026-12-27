import {
	TreeGroup,
	TreeItem,
	TreeItemCheckbox,
	type TreeItemData,
	TreeItemIndicator,
	TreeItemLabel,
	type TreeMode,
	Tree as TreePrimitive,
	type TreeProps as TreePrimitiveProps,
	visibleTreeRows,
} from "@ui-sdk/react/tree";
import { CheckIcon, ChevronRightIcon, MinusIcon } from "lucide-react";
import { type ReactNode, useId, useRef, useState } from "react";

import { cn } from "cn";
import { Skeleton } from "@/components/ui/skeleton";

interface TreeRowState {
	/** The row's depth, 1 at the top level. */
	level: number;
	/** Whether the row is a branch that is open. */
	expanded: boolean;
}

/** Only the rows near the scroll position render, for a tree of thousands of items. */
interface TreeWindow {
	/** Every row's height in pixels. Rows do not wrap in a windowed tree. */
	rowHeight: number;
	/** The scroll area's height in pixels. */
	height: number;
}

type TreeProps<Mode extends TreeMode = "single"> = Omit<
	TreePrimitiveProps<Mode>,
	"items" | "paths" | "children" | "className"
> & {
	/** The whole hierarchy, collapsed branches included. A leaf with `href` is a link. */
	items: TreeItemData[];
	/** An optional icon before the label. The text must identify the item on its own. */
	renderIcon?: (item: TreeItemData, state: TreeRowState) => ReactNode;
	/** What a row shows after its name, such as a count or a status. Screen readers hear it as the row's description. */
	renderEnd?: (item: TreeItemData, state: TreeRowState) => ReactNode;
	windowed?: TreeWindow;
	className?: string;
};

type RowOptions = Pick<TreeProps, "renderIcon" | "renderEnd" | "checkable">;

/**
 * **Use it** to explore a hierarchy such as folders and files. Give it a name and a full set of items.
 * **Not for** a short, flat list of options. Use Listbox.
 *
 * Arrow keys move between items. Type to find a name. Use TreeSkeleton while items load.
 * Use `checkable` to check a branch and its descendants with Space.
 * For a large tree, set `windowed` to render only the rows near the viewport.
 *
 * [APG tree view](https://www.w3.org/WAI/ARIA/apg/patterns/treeview/) · [UI SDK](https://ui-sdk.dev/docs/react/components/tree)
 */
function Tree<Mode extends TreeMode = "single">({ windowed, ...props }: TreeProps<Mode>) {
	if (windowed !== undefined) {
		return <WindowedTree {...props} window={windowed} />;
	}
	const { renderIcon, renderEnd, items, className, ...root } = props;
	return (
		<TreePrimitive {...root} items={items} className={cn("flex flex-col text-sm", className)}>
			<Rows
				items={items}
				renderIcon={renderIcon}
				renderEnd={renderEnd}
				checkable={root.checkable}
			/>
		</TreePrimitive>
	);
}

function Rows({ items, ...options }: RowOptions & { items: TreeItemData[] }) {
	return items.map((item) => (
		<Row key={item.value} item={item} {...options}>
			{item.children !== undefined && (
				<TreeGroup>
					<Rows items={item.children} {...options} />
				</TreeGroup>
			)}
		</Row>
	));
}

function Row({
	item,
	renderIcon,
	checkable,
	renderEnd,
	top,
	children,
}: RowOptions & {
	item: TreeItemData;
	top?: number;
	children?: ReactNode;
}) {
	const endId = useId();
	const branch = item.children !== undefined;
	return (
		<TreeItem
			value={item.value}
			disabled={item.disabled}
			branch={branch}
			className={cn(
				"relative outline-hidden",
				top !== undefined && "absolute inset-x-0 top-(--tree-row-top)",
			)}
			style={{
				"--tree-indent": "min(35%, (var(--tree-level) - 1) * 1.25rem + 0.5rem)",
				"--tree-row-top": top === undefined ? undefined : `${top}px`,
			}}
			render={(props, { level, expanded, selected, current, disabled, checked }) => {
				const state = { level, expanded };
				const end = renderEnd?.(item, state);
				const icon = renderIcon?.(item, state);
				return (
					<div {...props} aria-describedby={end == null ? undefined : endId}>
						<div
							className={cn(
								"flex h-[var(--tree-row-height,2rem)] min-w-0 items-center rounded-md text-sm outline-hidden select-none [[data-slot=tree-item]:focus-visible>&]:inset-ring-2 [[data-slot=tree-item]:focus-visible>&]:inset-ring-ring",
								disabled ? "opacity-50" : "hover:bg-muted",
								(selected || current) && "bg-highlight-wash font-medium hover:bg-highlight-wash",
							)}
						>
							<TreeItemLabel
								className="flex h-full min-w-0 flex-1 items-center gap-1.5 ps-(--tree-indent) pe-2 data-[failed]:text-destructive"
								render={item.href !== undefined && !branch ? <a href={item.href} /> : undefined}
							>
								{branch ? (
									<TreeItemIndicator className="flex size-4 shrink-0 items-center justify-center text-muted-foreground data-[expanded]:rotate-90 motion-safe:transition-transform motion-safe:duration-150 motion-safe:ease-out rtl:-scale-x-100">
										<ChevronRightIcon aria-hidden className="size-4" />
									</TreeItemIndicator>
								) : (
									<span aria-hidden className="size-4 shrink-0" />
								)}
								{checkable === true && (
									<TreeItemCheckbox className="grid size-4 shrink-0 place-items-center rounded-xs border border-control-edge text-primary-foreground data-[checked]:border-primary data-[checked]:bg-primary data-[indeterminate]:border-primary data-[indeterminate]:bg-primary">
										{checked === "indeterminate" ? (
											<MinusIcon aria-hidden className="size-3.5" />
										) : (
											checked && <CheckIcon aria-hidden className="size-3.5" />
										)}
									</TreeItemCheckbox>
								)}
								{icon != null && (
									<span
										aria-hidden
										className={cn(
											"shrink-0 [&>svg]:size-4",
											selected || current ? "text-highlight" : "text-muted-foreground",
										)}
									>
										{icon}
									</span>
								)}
								<span className="truncate">{item.label}</span>
							</TreeItemLabel>
							{end != null && (
								<span
									id={endId}
									className="flex max-w-[48%] items-center gap-1 overflow-hidden pe-2 text-xs whitespace-nowrap text-muted-foreground tabular-nums empty:hidden [&>span]:truncate [&>span:first-child]:shrink-0"
								>
									{end}
								</span>
							)}
						</div>
						{children}
					</div>
				);
			}}
		/>
	);
}

function WindowedTree<Mode extends TreeMode>({
	items,
	expanded,
	defaultExpanded,
	onExpandedChange,
	window: { rowHeight, height },
	renderIcon,
	renderEnd,
	className,
	onHighlight,
	...props
}: TreeProps<Mode> & { window: TreeWindow }) {
	// The virtual window needs the open branches before their rows mount.
	const [ownExpanded, setOwnExpanded] = useState(defaultExpanded ?? []);
	const open = expanded ?? ownExpanded;
	const scroller = useRef<HTMLDivElement>(null);
	const [scrollTop, setScrollTop] = useState(0);
	const rows = visibleTreeRows(items, open);
	// A few rows past each edge, so a fast scroll does not show an empty band.
	const first = Math.max(0, Math.floor(scrollTop / rowHeight) - 4);
	const last = Math.min(rows.length, Math.ceil((scrollTop + height) / rowHeight) + 4);
	return (
		<div
			ref={scroller}
			className={cn("h-(--tree-window) overflow-auto overscroll-contain", className)}
			style={{ "--tree-window": `${height}px`, "--tree-row-height": `${rowHeight}px` }}
			onScroll={(event) => setScrollTop(event.currentTarget.scrollTop)}
		>
			<TreePrimitive
				{...props}
				items={items}
				expanded={open}
				onExpandedChange={(next, details) => {
					onExpandedChange?.(next, details);
					if (expanded === undefined && !details.canceled) {
						setOwnExpanded(next);
					}
				}}
				className="relative h-(--tree-rows) text-sm"
				style={{ "--tree-rows": `${rows.length * rowHeight}px` }}
				onHighlight={(value, details) => {
					// Focus can move to a row that is not rendered yet: scroll it into the window first.
					const area = scroller.current;
					if (area !== null) {
						const top = details.index * rowHeight;
						if (top < area.scrollTop) {
							area.scrollTop = top;
						} else if (top + rowHeight > area.scrollTop + area.clientHeight) {
							area.scrollTop = top + rowHeight - area.clientHeight;
						}
						setScrollTop(area.scrollTop);
					}
					onHighlight?.(value, details);
				}}
			>
				{rows.slice(first, last).map(({ item, index }) => (
					<Row
						key={item.value}
						item={item}
						renderEnd={renderEnd}
						renderIcon={renderIcon}
						checkable={props.checkable}
						top={index * rowHeight}
					/>
				))}
			</TreePrimitive>
		</div>
	);
}

/** Rows that stand in while a tree loads, at the height and indent of real ones. */
function TreeSkeleton({ rows = 6, className }: { rows?: number; className?: string }) {
	return (
		<div aria-hidden className={cn("flex flex-col", className)} data-slot="tree-skeleton">
			{Array.from({ length: rows }, (_, row) => (
				<div
					key={row}
					className="flex h-8 items-center gap-1.5 ps-(--tree-indent) pe-2"
					style={{ "--tree-indent": `${0.5 + (row % 3) * 1.25}rem` }}
				>
					<Skeleton className="size-4" />
					<Skeleton
						className="h-3.5 w-(--tree-skeleton-width)"
						style={{ "--tree-skeleton-width": `${40 + ((row * 37) % 45)}%` }}
					/>
				</div>
			))}
		</div>
	);
}

export { Tree, TreeSkeleton };
export type { TreeProps, TreeRowState, TreeWindow };
export { treeFromPaths, visibleTreeRows, type TreeItemData } from "@ui-sdk/react/tree";
