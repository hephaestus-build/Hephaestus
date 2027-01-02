import { Link, linkOptions } from "@tanstack/react-router";
import { cn } from "cn";
import type { ReactNode } from "react";

import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout, type PageLayoutProps } from "@/components/patterns/page/PageLayout";
import { InlineLink } from "@/components/ui/inline-link";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { hasText } from "@/lib/text";

import { LastUpdated } from "./LastUpdated";
import type { SiteReader } from "./OperatorText";

const PAGES = [
	{ id: "about", link: linkOptions({ to: "/about" }) },
	{ id: "privacy", link: linkOptions({ to: "/privacy" }) },
	{ id: "imprint", link: linkOptions({ to: "/imprint" }) },
	{ id: "accessibility", link: linkOptions({ to: "/accessibility" }) },
] as const;

type SitePageId = (typeof PAGES)[number]["id"];

/** The column of text of each page, also where something stands beside it. */
export const TEXT_COLUMN = "mx-auto w-full max-w-xl";

export interface SiteDocumentProps {
	page: SitePageId;
	reader: SiteReader;
	/** The start of About, which introduces Hephaestus. The other pages start with their name. */
	header?: ReactNode;
	/** The date of the text, where the title of the page is also the title of the text. */
	updated?: string;
	/** `document` for a long text with its contents beside it, `reading` for text with cards. */
	width?: Extract<PageLayoutProps["width"], "narrow" | "document" | "reading">;
	/** Facts that end the page, on one line with the links to the other pages. */
	facts?: ReactNode;
	children: ReactNode;
}

/** One form for About, Privacy, Imprint and Accessibility, with the links from each to the others. */
export function SiteDocument({
	page,
	reader,
	header,
	updated,
	width = "narrow",
	facts,
	children,
}: SiteDocumentProps) {
	return (
		<PageLayout width={width} className={cn(width === "reading" && "@3xl/surface:gap-12")}>
			{header ?? (
				<PageHeader
					variant="document"
					className={TEXT_COLUMN}
					title={PAGE_LABELS[page]}
					description={hasText(updated) && <LastUpdated>{updated}</LastUpdated>}
				/>
			)}
			{children}
			{/* Signed out, the footer of the site has the links. */}
			{(facts !== undefined || reader !== "signed-out") && (
				<footer
					className={cn(
						"flex flex-wrap items-center justify-between gap-x-8 gap-y-3 border-t pt-4 text-sm text-muted-foreground",
						width !== "reading" && TEXT_COLUMN,
					)}
				>
					{facts !== undefined && (
						<div className="flex flex-wrap items-center gap-x-4 gap-y-1">{facts}</div>
					)}
					{reader !== "signed-out" && (
						<nav aria-label="Related pages" className="flex flex-wrap items-center gap-x-5 gap-y-1">
							{PAGES.filter(({ id }) => id !== page).map(({ id, link }) => (
								<InlineLink key={id} tone="muted" render={<Link {...link} />}>
									{PAGE_LABELS[id]}
								</InlineLink>
							))}
						</nav>
					)}
				</footer>
			)}
		</PageLayout>
	);
}
