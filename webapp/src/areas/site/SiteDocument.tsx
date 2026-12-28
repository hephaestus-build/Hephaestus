import { Link, linkOptions } from "@tanstack/react-router";
import { cn } from "cn";
import type { ReactNode } from "react";

import { MetaRow } from "@/components/patterns/content/MetaRow";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout, type PageLayoutProps } from "@/components/patterns/page/PageLayout";
import { InlineLink } from "@/components/ui/inline-link";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { hasText } from "@/lib/text";

import { LastUpdated } from "./OperatorDocument";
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
	/** The figure above the title. */
	picture?: ReactNode;
	/** The title, where it is more than the name of the page. */
	title?: string;
	/** One sentence that says what the reader finds here. */
	lead: string;
	/** The date of the text, where the page has one text. */
	updated?: string;
	/** `document` for a long text with its contents and facts beside it. */
	width?: Extract<PageLayoutProps["width"], "narrow" | "document">;
	/** Facts that end the page, in one block with the links to the other pages. */
	facts?: ReactNode;
	children: ReactNode;
}

/** One form for About, Privacy, Imprint and Accessibility, with the links from each to the others. */
export function SiteDocument({
	page,
	reader,
	picture,
	title = PAGE_LABELS[page],
	lead,
	updated,
	width = "narrow",
	facts,
	children,
}: SiteDocumentProps) {
	return (
		<PageLayout width={width}>
			<PageHeader
				variant="document"
				className={TEXT_COLUMN}
				picture={picture}
				title={title}
				description={
					hasText(updated) ? (
						<div className="space-y-2">
							<p>{lead}</p>
							<LastUpdated>{updated}</LastUpdated>
						</div>
					) : (
						lead
					)
				}
			/>
			{children}
			<footer className={cn("flex flex-col gap-2 text-sm text-muted-foreground", TEXT_COLUMN)}>
				{facts}
				{/* Signed out, the footer of the site has these links. */}
				{reader !== "signed-out" && (
					<nav aria-label="More about this server">
						<MetaRow
							captions={PAGES.filter(({ id }) => id !== page).map(({ id, link }) => (
								<InlineLink key={id} tone="muted" render={<Link {...link} />}>
									{PAGE_LABELS[id]}
								</InlineLink>
							))}
						/>
					</nav>
				)}
			</footer>
		</PageLayout>
	);
}
