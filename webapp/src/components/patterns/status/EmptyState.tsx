import { cn } from "cn";
import type { ReactNode } from "react";

import {
	Empty,
	EmptyContent,
	EmptyDescription,
	EmptyHeader,
	EmptyMedia,
	EmptyTitle,
} from "@/components/ui/empty";
import { rendersContent } from "@/lib/react-node";

export interface EmptyStateProps {
	icon?: ReactNode;
	title: string;
	/** Set the level when the title heads a page or section. Omit it inside a named region. */
	headingLevel?: 1 | 2 | 3;
	description?: ReactNode;
	action?: ReactNode;
	/** `outlined` marks an empty region inside a page; `plain` fills a page or a panel that has its own edge. */
	variant?: "outlined" | "plain";
	className?: string;
}

/**
 * A region with nothing to show: a title and, where they help, an icon, one sentence and the next step.
 *
 * **Use it** when a list, a search or a page has no result. Say what is absent and offer the step that fills it, if one exists.
 * **Not for** a failed request: use `QueryErrorAlert`, because "nothing here" would be false. Not for first-run guidance or an illustration: compose `Empty`.
 *
 * `outlined` marks an empty region inside a page. `plain` fills a page, or a panel that has its own edge.
 * Set `headingLevel` when the title heads a page or a section. Omit it inside a region that already has a name.
 */
export function EmptyState({
	icon,
	title,
	headingLevel,
	description,
	action,
	variant = "outlined",
	className,
}: EmptyStateProps) {
	return (
		<Empty
			variant={variant}
			className={cn(variant === "outlined" && headingLevel !== undefined && "min-h-60", className)}
		>
			<EmptyHeader>
				{rendersContent(icon) && <EmptyMedia variant="icon">{icon}</EmptyMedia>}
				<EmptyTitle
					role={headingLevel === undefined ? undefined : "heading"}
					aria-level={headingLevel}
				>
					{title}
				</EmptyTitle>
				{rendersContent(description) && <EmptyDescription>{description}</EmptyDescription>}
			</EmptyHeader>
			{rendersContent(action) && <EmptyContent>{action}</EmptyContent>}
		</Empty>
	);
}
