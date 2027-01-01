import { createFileRoute } from "@tanstack/react-router";

import { useLegalContent } from "@/site/hooks/use-legal-content";
import { useSiteReader } from "@/site/hooks/use-site-reader";
import { ImprintPage } from "@/site/ImprintPage";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";
import { pageHead } from "@/domain/navigation/page-title";

export const Route = createFileRoute("/imprint")({
	head: pageHead(PAGE_LABELS.imprint),
	component: ImprintContainer,
});

function ImprintContainer() {
	return <ImprintPage reader={useSiteReader()} state={useLegalContent("imprint")} />;
}
