import { createFileRoute } from "@tanstack/react-router";

import { useLegalContent } from "@/areas/operations/installation/site/hooks/use-legal-content";
import { useSiteReader } from "@/areas/operations/installation/site/hooks/use-site-reader";
import { ImprintPage } from "@/areas/operations/installation/site/ImprintPage";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { pageHead } from "@/lib/page-title";

export const Route = createFileRoute("/imprint")({
	head: pageHead(PAGE_LABELS.imprint),
	component: ImprintContainer,
});

function ImprintContainer() {
	return <ImprintPage reader={useSiteReader()} state={useLegalContent("imprint")} />;
}
