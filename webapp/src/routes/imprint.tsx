import { createFileRoute } from "@tanstack/react-router";

import { useLegalContent } from "@/areas/site/hooks/use-legal-content";
import { LegalPage } from "@/areas/site/LegalPage";
import { LEGAL_PAGE_TITLES } from "@/areas/site/lib/legal";
import { HOME_BACK_PARENT, PageBack } from "@/components/patterns/details/PageBack";
import { pageHead } from "@/lib/page-title";

export const Route = createFileRoute("/imprint")({
	head: pageHead(LEGAL_PAGE_TITLES.imprint),
	component: ImprintContainer,
});

function ImprintContainer() {
	const state = useLegalContent("imprint");
	return (
		<LegalPage
			back={<PageBack parent={HOME_BACK_PARENT} />}
			title={LEGAL_PAGE_TITLES.imprint}
			state={state}
		/>
	);
}
