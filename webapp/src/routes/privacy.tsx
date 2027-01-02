import { createFileRoute } from "@tanstack/react-router";

import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { pageHead } from "@/modules/platform/navigation/shared/page-title";
import { useLegalContent } from "@/site/hooks/use-legal-content";
import { useSiteReader } from "@/site/hooks/use-site-reader";
import { PrivacyPage } from "@/site/PrivacyPage";

export const Route = createFileRoute("/privacy")({
	head: pageHead(PAGE_LABELS.privacy),
	component: PrivacyContainer,
});

function PrivacyContainer() {
	return <PrivacyPage reader={useSiteReader()} state={useLegalContent("privacy")} />;
}
