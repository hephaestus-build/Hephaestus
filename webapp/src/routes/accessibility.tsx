import { createFileRoute } from "@tanstack/react-router";

import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { pageHead } from "@/modules/platform/navigation/shared/page-title";
import { AccessibilityPage } from "@/site/AccessibilityPage";
import { useLegalContent } from "@/site/hooks/use-legal-content";
import { useSiteReader } from "@/site/hooks/use-site-reader";

export const Route = createFileRoute("/accessibility")({
	head: pageHead(PAGE_LABELS.accessibility),
	component: AccessibilityContainer,
});

function AccessibilityContainer() {
	return <AccessibilityPage reader={useSiteReader()} state={useLegalContent("accessibility")} />;
}
