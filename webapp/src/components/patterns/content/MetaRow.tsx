import type { ReactElement, ReactNode } from "react";

import { cn } from "cn";
import { DotSeparator } from "@/components/ui/separator";

export interface MetaRowProps {
	captions?: readonly ReactNode[];
	/** Chips reporting a state. Rendered after the captions, at their own rhythm. */
	badges?: ReactElement | undefined;
	className?: string;
}

const NO_CAPTIONS: readonly ReactNode[] = [];

/**
 * The line of facts under a row's title.
 *
 * Rendered as one run, the captions wrap independently. Keep each dot in the gap so that the
 * first caption on a new line hides its dot. Allow room for the focus ring on a timestamp.
 */
export function MetaRow({ captions = NO_CAPTIONS, badges, className }: MetaRowProps) {
	const shown = captions.filter(Boolean);
	return (
		<span className={cn("flex flex-wrap items-center gap-x-3 gap-y-1.5", className)}>
			{shown.length > 0 && (
				<span className="-mx-1 flex min-w-0 flex-wrap items-center gap-x-4 gap-y-1.5 overflow-x-clip px-1">
					{shown.map((caption, index) => (
						<span key={index} className="relative flex min-w-0 items-center wrap-anywhere">
							{index > 0 && <DotSeparator muted className="absolute -start-2.25" />}
							{caption}
						</span>
					))}
				</span>
			)}
			{badges !== undefined && (
				<span className="flex flex-wrap items-center gap-1.5">{badges}</span>
			)}
		</span>
	);
}
