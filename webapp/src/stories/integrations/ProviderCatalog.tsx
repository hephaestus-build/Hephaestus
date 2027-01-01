import { cn } from "cn";
import { Catalog, type CatalogPart } from "@/stories/Catalog";
import s from "@/domain/integrations/NativeSurface.module.css";

declare const __INTEGRATION_PAGES__: Record<string, string>;
export interface ProviderCatalogGroup {
	name: string;
	hint: string;
	parts: readonly (Omit<CatalogPart, "href"> & { page: string; section?: string })[];
}

const sections = ["Foundations", "Components", "Items", "Citations", "Feedback", "Examples"];

export function ProviderCatalog({
	tool,
	groups,
	introduction,
}: {
	tool: string;
	groups: readonly ProviderCatalogGroup[];
	introduction?: string;
}) {
	const parts = groups.flatMap((group) =>
		group.parts.map((part) => {
			const page = part.page === "Evidence" ? "Citation" : part.page;
			const title = __INTEGRATION_PAGES__[`${tool}/${page}`];
			if (title === undefined) {
				throw new Error(`Missing story for ${tool}/${page}`);
			}
			const id = title.toLowerCase().replaceAll(/[ /]+/gu, "-");
			return { ...part, section: title.split("/")[2], href: `./?path=/story/${id}--default` };
		}),
	);
	const library = sections
		.map((name) => ({ name, hint: "", parts: parts.filter((part) => part.section === name) }))
		.filter((group) => group.parts.length > 0);
	return (
		<div className={cn(s.paper, s.wrapper, s.catalog)} data-source={tool}>
			<Catalog groups={library} header={introduction !== undefined && <p>{introduction}</p>} />
		</div>
	);
}
