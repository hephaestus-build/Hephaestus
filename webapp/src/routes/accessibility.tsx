import { createFileRoute } from "@tanstack/react-router";

import { AccessibilityPage } from "@/areas/operations/installation/site/AccessibilityPage";
import { useLegalContent } from "@/areas/operations/installation/site/hooks/use-legal-content";
import { useSiteReader } from "@/areas/operations/installation/site/hooks/use-site-reader";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { pageHead } from "@/lib/page-title";

export const Route = createFileRoute("/accessibility")({
	head: pageHead(PAGE_LABELS.accessibility),
	component: AccessibilityContainer,
});

function AccessibilityContainer() {
	return <AccessibilityPage reader={useSiteReader()} state={useLegalContent("accessibility")} />;
}
