import type { ComponentProps, ReactNode } from "react";

import { cn } from "cn";
import { Card, CardContent, CardHeader, CardTitle } from "@/components/ui/card";
import { Skeleton } from "@/components/ui/skeleton";

/**
 * The grid stat tiles sit in: one column, then two, then four across, by the width the grid gets
 * rather than the viewport's. The caller wraps it in an `@container`.
 */
export const STAT_TILE_GRID = "grid grid-cols-1 gap-3 @sm:grid-cols-2 @2xl:grid-cols-4";

export interface StatTileProps {
	/**
	 * `interactive` when the whole tile is a link. `muted` when it has nothing to show, which mutes
	 * the figure too.
	 */
	variant?: ComponentProps<typeof Card>["variant"];
	/** The glyph before the title, already toned by the caller. */
	icon: ReactNode;
	title: ReactNode;
	/** The headline figure. Left out where there is none: `detail` then says why. */
	value?: ReactNode;
	/** What the figure counts, after it: "of your 18 practices". */
	qualifier?: string;
	/** Under the figure, in the same block: a comparison with the period before. */
	detail?: ReactNode;
	/** What the tile shows under the figure: bars, a range, chips. */
	children?: ReactNode;
}

/**
 * One figure of a page in a tile: an icon, a title, the figure with what it counts, and room below for its detail.
 *
 * **Use it** for the headline figures of a page, in a grid with `STAT_TILE_GRID`.
 * **Not for** a figure in a sentence or a row: write it as text. Not for a ranking or a score of a person: Hephaestus shows none.
 *
 * `variant="interactive"` makes the whole tile a link. `variant="muted"` is a tile with nothing to show,
 * and `detail` then says why. While the figure loads, use `StatTileSkeleton` with the page's content in
 * its loading shape.
 */
export function StatTile({
	variant,
	icon,
	title,
	value,
	qualifier,
	detail,
	children,
}: StatTileProps) {
	return (
		<Card variant={variant} size="sm" className="w-full">
			<CardHeader>
				<CardTitle className="flex items-center gap-2 text-sm font-medium">
					{icon}
					{title}
				</CardTitle>
			</CardHeader>
			<CardContent className="flex flex-1 flex-col gap-3">
				<div className="space-y-1">
					{value !== undefined && (
						/*
						 * A `div`, not a `p`: a loading tile's value is a block skeleton. Baseline alignment
						 * makes the line's own height follow the font's ascent and descent (24 to 27px across
						 * system fonts), so the line holds more than the tallest of them and a loading tile's 28px line
						 * matches it with any font; it grows only when the qualifier wraps.
						 */
						<div className="flex min-h-7 items-baseline gap-1.5">
							<span
								className={cn(
									// A number never breaks: the words beside it take the next line.
									"text-2xl leading-none type-display wrap-normal tabular-nums",
									variant === "muted" ? "text-muted-foreground" : "text-foreground",
								)}
							>
								{value}
							</span>
							{qualifier !== undefined && (
								<span className="text-sm text-muted-foreground">{qualifier}</span>
							)}
						</div>
					)}
					{detail}
				</div>
				{children}
			</CardContent>
		</Card>
	);
}

/** `StatTile`'s lines while its figure loads; `children` is the page's content in its loading shape. */
export function StatTileSkeleton({ children }: { children?: ReactNode }) {
	return (
		<Card size="sm" className="w-full" aria-hidden>
			<CardHeader>
				<Skeleton className="h-5 w-36" />
			</CardHeader>
			<CardContent className="flex flex-1 flex-col gap-3">
				<Skeleton className="my-0.5 h-6 w-24" />
				{children}
			</CardContent>
		</Card>
	);
}
