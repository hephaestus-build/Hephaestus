import { createFileRoute } from "@tanstack/react-router";

import { AccessibilityPage } from "@/areas/site/AccessibilityPage";
import { HOME_BACK_PARENT, PageBack } from "@/components/patterns/details/PageBack";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { pageHead } from "@/lib/page-title";

export const Route = createFileRoute("/accessibility")({
	head: pageHead(PAGE_LABELS.accessibility),
	component: () => <AccessibilityPage back={<PageBack parent={HOME_BACK_PARENT} />} />,
});
