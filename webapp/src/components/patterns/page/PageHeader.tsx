import { type ReactElement, type ReactNode, type Ref, use } from "react";

import { cn } from "cn";
import { rendersContent } from "@/lib/react-node";

import { PageSectionContext } from "./page-section";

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
	/** Tabs that say more than the sidebar entry's own, such as a count beside each name. */
	tabs?: ReactNode;
	className?: string;
	/** A focus target when a confirmed action removes the control that opened it. */
	headingId?: string;
	headingRef?: Ref<HTMLHeadingElement>;
}

/**
 * Start the page with one title. Keep return navigation above the title and actions beside it. On a
 * page that is a tab of a sidebar entry, the entry gives the title and its tabs come next, so both
 * stay in place from tab to tab.
 */
export function PageHeader({
	back,
	title,
	status,
	description,
	actions,
	tabs,
	className,
	headingId,
	headingRef,
}: PageHeaderProps) {
	const section = use(PageSectionContext);
	const heading = (
		<h1
			ref={headingRef}
			id={headingId}
			tabIndex={headingId === undefined ? undefined : -1}
			className="min-w-0 text-xl type-display wrap-anywhere @xl/page-header:text-2xl"
		>
			{section?.title ?? title}
		</h1>
	);
	// A rich description can include a popover with a heading and paragraphs of its own.
	const Description = typeof description === "string" ? "p" : "div";
	const guidance = rendersContent(description) && (
		<Description className="max-w-2xl text-sm text-pretty wrap-anywhere text-muted-foreground">
			{description}
		</Description>
	);
	if (section === undefined && tabs === undefined) {
		return (
			<div className={cn("@container/page-header flex min-w-0 flex-col gap-2", className)}>
				{back}
				<HeaderRow actions={actions}>
					<TitleLine status={status}>{heading}</TitleLine>
					{guidance}
				</HeaderRow>
			</div>
		);
	}
	return (
		<div className={cn("@container/page-header flex min-w-0 flex-col gap-4", className)}>
			<HeaderRow actions={section?.actions}>{heading}</HeaderRow>
			{tabs ?? section?.tabs}
			{(guidance !== false || rendersContent(status) || actions !== undefined) && (
				<HeaderRow actions={actions}>
					{guidance}
					{status}
				</HeaderRow>
			)}
		</div>
	);
}

function TitleLine({ status, children }: { status: ReactNode; children: ReactNode }) {
	return (
		<div className="flex flex-wrap items-center gap-x-3 gap-y-1.5">
			{children}
			{status}
		</div>
	);
}

function HeaderRow({
	actions,
	children,
}: {
	actions: ReactElement | undefined;
	children: ReactNode;
}) {
	return (
		<div className="flex flex-wrap items-start gap-x-5 gap-y-3">
			<div className="min-w-0 flex-[1_1_22rem] space-y-1.5">{children}</div>
			{actions !== undefined && (
				<div className="flex max-w-full min-w-0 flex-wrap items-center gap-2">{actions}</div>
			)}
		</div>
	);
}
