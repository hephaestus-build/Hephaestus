import { cn } from "cn";

import { sectionTitleVariants } from "@/components/patterns/page/Section";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { hasText } from "@/lib/text";

import { documentOutline, withoutDate } from "./lib/document-outline";
import type { LegalContentState } from "./lib/legal";
import { OperatorDocument, OperatorSection } from "./OperatorDocument";
import { OperatorText, type SiteReader } from "./OperatorText";
import { SiteDocument } from "./SiteDocument";

export interface ImprintPageProps {
	reader: SiteReader;
	state: LegalContentState;
}

/** Who runs this server, and how to reach them. */
export function ImprintPage({ reader, state }: ImprintPageProps) {
	return (
		<SiteDocument
			page="imprint"
			reader={reader}
			lead="Who runs this server, and how to reach them."
		>
			{state.status === "ready" && state.content.source === "override" ? (
				<Imprint markdown={state.content.markdown} />
			) : (
				<OperatorText
					name="imprint"
					reader={reader}
					state={state}
					askInstead="Ask the person who gave you access who runs it."
				/>
			)}
		</SiteDocument>
	);
}

function Imprint({ markdown }: { markdown: string }) {
	const { title, intro, sections, facts } = documentOutline(markdown);
	// Most imprints start with the same word as the page.
	const ownTitle = title === PAGE_LABELS.imprint ? undefined : title;
	const level = ownTitle === undefined ? 2 : 3;
	return (
		<div>
			{ownTitle !== undefined && (
				<h2 className={cn(sectionTitleVariants({ size: "lg" }), "mb-3")}>{ownTitle}</h2>
			)}
			<OperatorDocument level={level}>{withoutDate(intro)}</OperatorDocument>
			{sections.map((section) => (
				<OperatorSection key={section.id} section={section} level={level} />
			))}
			{hasText(facts.updated) && (
				<p className="mt-8 text-sm text-muted-foreground">Last updated: {facts.updated}</p>
			)}
		</div>
	);
}
