import { createFileRoute } from "@tanstack/react-router";
import { use } from "react";

import { AccessibilityPage } from "@/areas/site/AccessibilityPage";
import { useSiteReader } from "@/areas/site/hooks/use-site-reader";
import { SendFeedbackContext } from "@/components/patterns/navigation/shell/send-feedback";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { pageHead } from "@/lib/page-title";

export const Route = createFileRoute("/accessibility")({
	head: pageHead(PAGE_LABELS.accessibility),
	component: AccessibilityContainer,
});

function AccessibilityContainer() {
	return <AccessibilityPage reader={useSiteReader()} onReport={use(SendFeedbackContext)} />;
}
