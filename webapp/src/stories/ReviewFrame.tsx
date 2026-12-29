import type { ReactNode } from "react";

import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { CopyButton } from "@/components/ui/copy-button";
import { rendersContent } from "@/lib/react-node";

interface ReviewFrameProps {
	/** Keep this reference when the board is reordered. */
	id: string;
	label: string;
	/** Both copies mount at once. Use useId for relationships inside the example. */
	children: ReactNode | ((theme: "light" | "dark") => ReactNode);
	details?: ReactNode;
}

/** One example in both themes. The board decides how much width each pair gets. */
export function ReviewFrame({ id, label, children, details }: ReviewFrameProps) {
	return (
		<figure className="@container/review flex min-w-0 flex-col">
			<div className="grid flex-1 overflow-clip rounded-lg border @lg/review:grid-cols-2">
				{(["light", "dark"] as const).map((theme) => (
					<div
						key={theme}
						role="group"
						aria-label={`${label}, ${theme}`}
						className={`${theme === "light" ? "light scheme-light" : "dark scheme-dark"} flex min-w-0 items-center justify-center bg-background p-4 text-foreground`}
					>
						{typeof children === "function" ? children(theme) : children}
					</div>
				))}
			</div>
			<figcaption className="flex flex-wrap items-center gap-x-2 pt-1 text-sm">
				<span className="flex items-center gap-1">
					<code className="text-xs text-muted-foreground select-all">{id}</code>
					<CopyButton value={id} aria-label={`Copy ${id}`} />
				</span>
				<span className="min-w-0 flex-1 font-medium wrap-anywhere">{label}</span>
				{rendersContent(details) && (
					<Collapsible className="min-w-0 data-open:w-full">
						<CollapsibleSummary aria-label={`Details for ${id}`}>Details</CollapsibleSummary>
						<CollapsibleContent>{details}</CollapsibleContent>
					</Collapsible>
				)}
			</figcaption>
		</figure>
	);
}
