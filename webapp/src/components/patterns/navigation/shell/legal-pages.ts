import { linkOptions } from "@tanstack/react-router";

import { PAGE_LABELS } from "@/lib/navigation-labels";

/** Rarely read, and in reach of every page: a German imprint may be two steps away at most. */
export const LEGAL_PAGES = [
	{ label: PAGE_LABELS.privacy, link: linkOptions({ to: "/privacy" }) },
	{ label: PAGE_LABELS.imprint, link: linkOptions({ to: "/imprint" }) },
	{ label: PAGE_LABELS.accessibility, link: linkOptions({ to: "/accessibility" }) },
	{ label: PAGE_LABELS.about, link: linkOptions({ to: "/about" }) },
];
