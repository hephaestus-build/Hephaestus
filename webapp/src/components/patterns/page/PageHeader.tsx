import { type ReactElement, type ReactNode, type Ref, use } from "react";

import { cn } from "cn";
import { rendersContent } from "@/lib/react-node";

import { PageSectionContext } from "./page-section";

export interface PageHeaderProps {
	/** PageBack for history, or PageBackLink for a fixed destination. */
	back?: ReactNode;
	title: string | ReactElement;
	/** A short state or timestamp that belongs to the title. */
	status?: ReactNode;
	/** One sentence of guidance. Put forms and filters below the header. */
	description?: ReactNode;
	/** Actions on this page. The group moves below the title when it needs more room. */
	actions?: ReactElement | undefined;
	/**
	 * `document` for a text that a reader opens from outside the task, such as About or Privacy: a larger
	 * title and lead, on the edge of the column of text.
	 */
	variant?: "default" | "document";
	/** Tabs that say more than the sidebar entry's own, such as a count beside each name. */
	tabs?: ReactNode;
	className?: string;
	/** A focus target when a confirmed action removes the control that opened it. */
	headingId?: string;
	headingRef?: Ref<HTMLHeadingElement>;
}

/** The first line of a page (`data-title-line`), level with the navigation button that a phone shows at its start. */
export const TITLE_LINE =
	"flex min-h-(--title-line-height,0px) items-center ps-(--title-line-inset,0px) *:self-center";

/**
 * The head of a page: one title, the way back above it and the page's actions beside it.
 *
 * **Use it** once on each page, as the first child of `PageLayout`.
 * **Not for** a heading inside the page: use `Section`. Not for the head of a drawer level: use `LevelHeader`.
 *
 * On a page that is a tab of a sidebar entry, the entry gives the title and its tabs come next, so both
 * stay in place from tab to tab. Pass `headingId` when an action removes the control that had focus:
 * the title can then take focus.
 */
export function PageHeader({
	back,
	title,
	status,
	description,
	actions,
	variant = "default",
	tabs,
	className,
	headingId,
	headingRef,
}: PageHeaderProps) {
	const section = use(PageSectionContext);
	const document = variant === "document";
	const heading = (
		<h1
			ref={headingRef}
			id={headingId}
			tabIndex={headingId === undefined ? undefined : -1}
			className={cn(
				"min-w-0 type-display wrap-anywhere",
				document ? "text-3xl" : "text-xl @xl/page-header:text-2xl",
			)}
		>
			{section?.title ?? title}
		</h1>
	);
	// A rich description can include a popover with a heading and paragraphs of its own.
	const Description = typeof description === "string" ? "p" : "div";
	const guidance = rendersContent(description) && (
		<Description
			className={cn(
				"max-w-2xl text-pretty wrap-anywhere text-muted-foreground",
				document ? "text-lg" : "text-sm",
			)}
		>
			{description}
		</Description>
	);
	if (document) {
		return (
			<div className={cn("@container/page-header flex min-w-0 flex-col gap-3", className)}>
				<TitleLine first>{heading}</TitleLine>
				{guidance}
			</div>
		);
	}
	const backLine = rendersContent(back) && (
		<div data-title-line className={TITLE_LINE}>
			{back}
		</div>
	);
	if (section === undefined && tabs === undefined) {
		return (
			<div className={cn("@container/page-header flex min-w-0 flex-col gap-2", className)}>
				{backLine}
				<HeaderRow actions={actions}>
					<TitleLine status={status} first={!rendersContent(back)}>
						{heading}
					</TitleLine>
					{guidance}
				</HeaderRow>
			</div>
		);
	}
	return (
		<div className={cn("@container/page-header flex min-w-0 flex-col gap-4", className)}>
			<div className="flex min-w-0 flex-col gap-2">
				{tabs !== undefined && backLine}
				<HeaderRow actions={section?.actions} titleOnly>
					<TitleLine first={tabs === undefined || !rendersContent(back)}>{heading}</TitleLine>
				</HeaderRow>
			</div>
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

function TitleLine({
	status,
	first,
	children,
}: {
	status?: ReactNode;
	/** Nothing of the page stands above it. */
	first: boolean;
	children: ReactNode;
}) {
	return (
		<div
			data-title-line={first ? "" : undefined}
			className={cn("flex flex-wrap items-center gap-x-3 gap-y-1.5", first && TITLE_LINE)}
		>
			{children}
			{status}
		</div>
	);
}

function HeaderRow({
	actions,
	titleOnly = false,
	children,
}: {
	actions: ReactElement | undefined;
	/** The name of a sidebar entry is short, so its actions stay beside it on a phone too. */
	titleOnly?: boolean;
	children: ReactNode;
}) {
	return (
		<div className="flex flex-wrap items-start gap-x-5 gap-y-3">
			<div className={cn("min-w-0 space-y-1.5", titleOnly ? "flex-auto" : "flex-[1_1_22rem]")}>
				{children}
			</div>
			{actions !== undefined && (
				<div className="flex max-w-full min-w-0 flex-wrap items-center gap-2">{actions}</div>
			)}
		</div>
	);
}
