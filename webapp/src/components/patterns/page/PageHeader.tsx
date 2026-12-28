import type { ReactElement, ReactNode, Ref } from "react";

import { cn } from "cn";
import { rendersContent } from "@/lib/react-node";

export interface PageHeaderProps {
	/** PageBack for history, or PageBackLink for a fixed destination. */
	back?: ReactNode;
	title: string;
	/** A short state or timestamp that belongs to the title. */
	status?: ReactNode;
	/** One sentence of guidance. Put forms and filters below the header. */
	description?: ReactNode;
	/** Actions on this page. The group moves below the title when it needs more room. */
	actions?: ReactElement | undefined;
	className?: string;
	/** A focus target when a confirmed action removes the control that opened it. */
	headingId?: string;
	headingRef?: Ref<HTMLHeadingElement>;
}

/** Start the page with one title. Keep return navigation above the title and actions beside it. */
export function PageHeader({
	back,
	title,
	status,
	description,
	actions,
	className,
	headingId,
	headingRef,
}: PageHeaderProps) {
	// A rich description can include a popover with a heading and paragraphs of its own.
	const Description = typeof description === "string" ? "p" : "div";
	return (
		<div className={cn("@container/page-header flex min-w-0 flex-col gap-2", className)}>
			{back}
			<div className="flex flex-wrap items-start gap-x-5 gap-y-3">
				<div className="min-w-0 flex-[1_1_22rem] space-y-1.5">
					<div className="flex flex-wrap items-center gap-x-3 gap-y-1.5">
						<h1
							ref={headingRef}
							id={headingId}
							tabIndex={headingId === undefined ? undefined : -1}
							className="min-w-0 text-xl type-display wrap-anywhere @xl/page-header:text-2xl"
						>
							{title}
						</h1>
						{status}
					</div>
					{rendersContent(description) && (
						<Description className="max-w-2xl text-sm text-pretty wrap-anywhere text-muted-foreground">
							{description}
						</Description>
					)}
				</div>
				{actions !== undefined && (
					<div className="flex max-w-full min-w-0 flex-wrap items-center gap-2">{actions}</div>
				)}
			</div>
		</div>
	);
}
