import type { ReactNode } from "react";

import { hasText } from "@/lib/text";

export interface WorkSummaryPart {
	key: string;
	/** A number with its noun, as a link to the items that it counts, or as text. */
	content: ReactNode;
}

export interface WorkSummaryLineProps {
	/** What the numbers are counted from: "Since Friday 17:40", "This week". */
	since?: string;
	parts: WorkSummaryPart[];
}

/**
 * The one line of numbers above a work view. A wide page shows it as a sentence. On a phone each
 * number is a chip, and the chips scroll sideways.
 */
export function WorkSummaryLine({ since, parts }: WorkSummaryLineProps) {
	return (
		<div className="flex min-w-0 flex-col gap-1.5 text-sm sm:flex-row sm:items-baseline">
			{hasText(since) && <span className="shrink-0 text-muted-foreground">{since}</span>}
			<ul
				aria-label={since}
				className="flex min-w-0 gap-2 overflow-x-auto sm:flex-wrap sm:gap-0 sm:overflow-visible"
			>
				{parts.map(({ key, content }) => (
					<li
						key={key}
						className="shrink-0 rounded-full border px-2.5 py-1 sm:rounded-none sm:border-0 sm:p-0 sm:[&+li]:before:mx-1.5 sm:[&+li]:before:text-muted-foreground sm:[&+li]:before:content-['·']"
					>
						{content}
					</li>
				))}
			</ul>
		</div>
	);
}
