import { Link, linkOptions } from "@tanstack/react-router";
import type { ReactNode } from "react";

import { LineTabsRail, PageTabLink } from "@/components/patterns/details/LineTabsRail";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { PAGE_LABELS } from "@/lib/navigation-labels";

const PAGES = [
	{ id: "about", link: linkOptions({ to: "/about" }) },
	{ id: "privacy", link: linkOptions({ to: "/privacy" }) },
	{ id: "imprint", link: linkOptions({ to: "/imprint" }) },
	{ id: "accessibility", link: linkOptions({ to: "/accessibility" }) },
] as const;

export interface InfoPageProps {
	/** The way back to the page that the reader came from. */
	back?: ReactNode;
	title: string;
	children: ReactNode;
}

/** The frame that the pages about Hephaestus and its operator share, signed in or not. */
export function InfoPage({ back, title, children }: InfoPageProps) {
	return (
		<PageLayout width="reading">
			<PageHeader
				back={back}
				title={title}
				tabs={
					<LineTabsRail
						render={<nav aria-label="About Hephaestus" />}
						className="justify-start gap-x-4 gap-y-1"
					>
						{PAGES.map(({ id, link }) => (
							// A tab replaces the one before it, so Back leaves these pages in one step.
							<PageTabLink key={id} page={id} render={<Link {...link} replace />}>
								{PAGE_LABELS[id]}
							</PageTabLink>
						))}
					</LineTabsRail>
				}
			/>
			{children}
		</PageLayout>
	);
}
