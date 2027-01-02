import type { ReactNode } from "react";
import type { LearningRef } from "@/api/types.gen";

import { LineTabsLink, LineTabsRail } from "@/components/patterns/details/LineTabsRail";
import { PageBackLink } from "@/components/patterns/details/PageBack";
import { PageSectionContext } from "@/components/patterns/page/page-section";

const TABS = ["Outcomes", "Activities", "Resources"] as const;

/** The title and the tabs that the route gives to each list of Learning. */
export function LearningTabs({
	open,
	children,
}: {
	open: (typeof TABS)[number];
	children: ReactNode;
}) {
	const tabs = (
		<LineTabsRail render={<nav aria-label="Learning" />} className="justify-start gap-x-4 gap-y-1">
			{TABS.map((tab) => (
				<LineTabsLink
					key={tab}
					href={`#${tab.toLowerCase()}`}
					// oxlint-disable-next-line hephaestus/owned-interaction -- The router sets it, and a story has none.
					aria-current={tab === open ? "page" : undefined}
				>
					{tab}
				</LineTabsLink>
			))}
		</LineTabsRail>
	);
	return <PageSectionContext value={{ title: "Learning", tabs }}>{children}</PageSectionContext>;
}

export const storyEntryLink = ({ key }: LearningRef) => <a href={`#${key}`} />;

export const storyBack = (
	<PageBackLink render={<a href="#learning" />}>Back to Learning</PageBackLink>
);
