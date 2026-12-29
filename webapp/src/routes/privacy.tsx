import { createFileRoute } from "@tanstack/react-router";

import { useLegalContent } from "@/areas/site/hooks/use-legal-content";
import { useSiteReader } from "@/areas/site/hooks/use-site-reader";
import { PrivacyPage } from "@/areas/site/PrivacyPage";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { pageHead } from "@/lib/page-title";

export const Route = createFileRoute("/privacy")({
	head: pageHead(PAGE_LABELS.privacy),
	component: PrivacyContainer,
});

function PrivacyContainer() {
	return <PrivacyPage reader={useSiteReader()} state={useLegalContent("privacy")} />;
}
