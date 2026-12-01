import {
	TreeGroup,
	TreeItem,
	type TreeItemData,
	TreeItemIndicator,
	TreeItemLabel,
	type TreeMode,
	Tree as TreePrimitive,
	type TreeProps as TreePrimitiveProps,
	visibleTreeRows,
} from "@ui-sdk/react/tree";
import { ChevronRightIcon } from "lucide-react";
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
	/** What a row shows after its name, such as a count or a status. Screen readers hear it as the row's description. */
	renderEnd?: (item: TreeItemData, state: TreeRowState) => ReactNode;
	windowed?: TreeWindow;
	className?: string;
};

/**
 * Rows of `TreeItemLabel`: the row carries the item's state, since an item's own background would
 * cover its children. Each level indents 1.25rem, from its item's `--tree-indent`.
 */
const ROW =
	"flex h-8 min-w-0 items-center gap-1.5 rounded-md ps-(--tree-indent) pe-2 text-sm text-foreground outline-hidden select-none hover:bg-muted data-[selected]:bg-accent data-[selected]:text-accent-foreground data-[current]:font-medium data-[disabled]:opacity-50 [[data-slot=tree-item]:focus-visible>&]:ring-2 [[data-slot=tree-item]:focus-visible>&]:ring-ring [&>a]:min-w-0";

/** A tree on UI SDK's Tree: one tab stop, arrow keys between rows, typeahead, and the WAI-ARIA tree pattern. */
function Tree<Mode extends TreeMode = "single">({
	items,
	renderEnd,
	windowed,
	className,
	expanded,
	defaultExpanded,
	onExpandedChange,
	...props
}: TreeProps<Mode>) {
	// A windowed tree flattens the open branches itself, so it reads which are open on every render.
	const [ownExpanded, setOwnExpanded] = useState(defaultExpanded ?? []);
	const open = expanded ?? ownExpanded;
	const shared = {
		...props,
		items,
		onExpandedChange: (
			next: string[],
			details: Parameters<NonNullable<typeof onExpandedChange>>[1],
		) => {
			// The caller may cancel the change, which then never reaches the tree.
			onExpandedChange?.(next, details);
			if (!details.canceled) {
				setOwnExpanded(next);
			}
		},
	};
	if (windowed !== undefined) {
		return (
			<WindowedTree
				{...shared}
				expanded={open}
				window={windowed}
				renderEnd={renderEnd}
				className={className}
			/>
		);
	}
	return (
		<TreePrimitive
			{...shared}
			expanded={expanded}
			defaultExpanded={defaultExpanded}
			className={cn("flex flex-col text-sm", className)}
		>
			<Rows items={items} level={1} renderEnd={renderEnd} expanded={open} />
		</TreePrimitive>
	);
}

function Rows({
	items,
	level,
	renderEnd,
	expanded,
}: {
	items: TreeItemData[];
	level: number;
	renderEnd: TreeProps["renderEnd"];
	expanded: string[];
}) {
	return items.map((item) => (
		<Row key={item.value} item={item} level={level} renderEnd={renderEnd} expanded={expanded}>
			{item.children !== undefined && (
				<TreeGroup>
					<Rows items={item.children} level={level + 1} renderEnd={renderEnd} expanded={expanded} />
				</TreeGroup>
			)}
		</Row>
	));
}

function Row({
	item,
	level,
	renderEnd,
	expanded,
	top,
	children,
}: {
	item: TreeItemData;
	level: number;
	renderEnd: TreeProps["renderEnd"];
	expanded: string[];
	/** Its offset in pixels, in a windowed tree. */
	top?: number;
	children?: ReactNode;
}) {
	const endId = useId();
	const branch = item.children !== undefined;
	const end = renderEnd?.(item, { level, expanded: expanded.includes(item.value) });
	return (
		<TreeItem
			value={item.value}
			disabled={item.disabled}
			branch={branch}
			aria-describedby={end === undefined || end === null ? undefined : endId}
			className={cn(
				"relative outline-hidden",
				top !== undefined && "absolute inset-x-0 top-(--tree-row-top)",
			)}
			style={{
				"--tree-indent": `${(level - 1) * 1.25 + 0.5}rem`,
				"--tree-row-top": top === undefined ? undefined : `${top}px`,
			}}
		>
			<TreeItemLabel
				className={cn(ROW, end !== undefined && end !== null && "pe-24")}
				render={item.href !== undefined && !branch ? <a href={item.href} /> : undefined}
			>
				{branch ? (
					<TreeItemIndicator className="flex size-4 shrink-0 items-center justify-center text-muted-foreground transition-transform data-[expanded]:rotate-90 motion-reduce:transition-none rtl:-scale-x-100">
						<ChevronRightIcon aria-hidden className="size-4" />
					</TreeItemIndicator>
				) : (
					<span aria-hidden className="size-4 shrink-0" />
				)}
				<span className="truncate">{item.label}</span>
			</TreeItemLabel>
			{end !== undefined && end !== null && (
				<span
					id={endId}
					className="absolute end-2 top-0 flex h-8 items-center gap-1 text-xs text-muted-foreground"
				>
					{end}
				</span>
			)}
			{children}
		</TreeItem>
	);
}

function WindowedTree<Mode extends TreeMode>({
	items,
	expanded,
	window: { rowHeight, height },
	renderEnd,
	className,
	onHighlight,
	...props
}: Omit<TreePrimitiveProps<Mode>, "items" | "className" | "children" | "expanded"> & {
	items: TreeItemData[];
	expanded: string[];
	window: TreeWindow;
	renderEnd: TreeProps["renderEnd"];
	className?: string;
}) {
	const scroller = useRef<HTMLDivElement>(null);
	const [scrollTop, setScrollTop] = useState(0);
	const rows = visibleTreeRows(items, expanded);
	// A few rows past each edge, so a fast scroll does not show an empty band.
	const first = Math.max(0, Math.floor(scrollTop / rowHeight) - 4);
	const last = Math.min(rows.length, Math.ceil((scrollTop + height) / rowHeight) + 4);
	return (
		<div
			ref={scroller}
			className={cn("h-(--tree-window) overflow-auto overscroll-contain", className)}
			style={{ "--tree-window": `${height}px` }}
			onScroll={(event) => setScrollTop(event.currentTarget.scrollTop)}
		>
			<TreePrimitive
				{...props}
				items={items}
				expanded={expanded}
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
				{rows.slice(first, last).map(({ item, index, level }) => (
					<Row
						key={item.value}
						item={item}
						level={level}
						renderEnd={renderEnd}
						expanded={expanded}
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
