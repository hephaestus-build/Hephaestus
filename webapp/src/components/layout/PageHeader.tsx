import type { ReactElement, ReactNode } from "react";

import { cn } from "cn";

import { rendersContent } from "@/lib/react-node";

export interface PageHeaderProps {
	back?: ReactNode;
	icon?: ReactNode;
	title: string;
	description?: ReactNode;
	actions?: ReactElement | undefined;
	className?: string;
	/**
	 * Gives the title this id and lets it take focus, for a page where a confirmed request removes
	 * the control that had focus, as a delete removes its row.
	 */
	headingId?: string;
}

export function PageHeader({
	back,
	icon,
	title,
	description,
	actions,
	className,
	headingId,
}: PageHeaderProps) {
	return (
		<header className={cn("flex flex-wrap items-start justify-between gap-4", className)}>
			{rendersContent(back) && <div className="w-full">{back}</div>}
			<div className="min-w-0 flex-1 space-y-1.5">
				<div className="flex items-start gap-3">
					{rendersContent(icon) && (
						<div
							className="mt-1.5 shrink-0 text-muted-foreground [&_svg]:size-6"
							aria-hidden="true"
						>
							{icon}
						</div>
					)}
					<h1
						id={headingId}
						tabIndex={headingId === undefined ? undefined : -1}
						className="min-w-0 type-display text-3xl break-words"
					>
						{title}
					</h1>
				</div>
				{rendersContent(description) && (
					<p className="max-w-2xl text-sm text-pretty text-muted-foreground">{description}</p>
				)}
			</div>
			{actions !== undefined && (
				<div className="flex w-full flex-wrap items-center gap-2 sm:w-auto">{actions}</div>
			)}
		</header>
	);
}
