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

/** Use for a single empty result with an optional explanation and next step. For custom layouts, compose Empty. */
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
