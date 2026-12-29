import type { ReactElement, ReactNode } from "react";

import { FOCUS_RING_INSET } from "@/components/ui/focus";
import { InlineLink } from "@/components/ui/inline-link";
import { formatNumber } from "@/lib/numbers";
import { rendersContent } from "@/lib/react-node";

interface ExceptionGroup {
	label: string;
	count: number;
	/** A short preview of the affected records, without links. */
	names?: ReactNode;
	/** Link to the list with this filter applied. */
	render: ReactElement;
}

/** Show only the groups that need attention. Each opens the records it counts. */
export function ExceptionStrip({ groups }: { groups: readonly ExceptionGroup[] }) {
	const visible = groups.filter(({ count }) => count > 0);
	if (visible.length === 0) {
		return null;
	}

	return (
		<ul className="flex flex-wrap gap-px overflow-hidden rounded-lg border bg-border">
			{visible.map(({ label, count, names, render }) => (
				<li key={label} className="min-w-0 flex-1 basis-56 bg-background hover:bg-muted">
					<InlineLink render={render} size="sm" className={`block h-full ${FOCUS_RING_INSET}`}>
						<span className="flex flex-col gap-1 px-4 py-3 wrap-anywhere">
							<span className="flex items-baseline justify-between gap-2 text-muted-foreground">
								{label}
								{rendersContent(names) && count > 1 ? (
									<span className="tabular-nums">{formatNumber(count)}</span>
								) : null}
							</span>
							<span className="font-medium">
								{rendersContent(names) ? names : formatNumber(count)}
							</span>
						</span>
					</InlineLink>
				</li>
			))}
		</ul>
	);
}
