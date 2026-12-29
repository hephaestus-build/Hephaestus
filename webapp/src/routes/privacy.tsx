import { createFileRoute } from "@tanstack/react-router";

import { useLegalContent } from "@/areas/site/hooks/use-legal-content";
import { LegalPage } from "@/areas/site/LegalPage";
import { LEGAL_PAGE_TITLES } from "@/areas/site/lib/legal";
import { HOME_BACK_PARENT, PageBack } from "@/components/patterns/details/PageBack";
import { pageHead } from "@/lib/page-title";

export const Route = createFileRoute("/privacy")({
	head: pageHead(LEGAL_PAGE_TITLES.privacy),
	component: PrivacyContainer,
});

function PrivacyContainer() {
	const state = useLegalContent("privacy");
	return (
		<LegalPage
			back={<PageBack parent={HOME_BACK_PARENT} />}
			title={LEGAL_PAGE_TITLES.privacy}
			state={state}
		/>
	);
}
