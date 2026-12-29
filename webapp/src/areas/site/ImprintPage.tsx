import { PAGE_LABELS } from "@/lib/navigation-labels";

import { publishedOutline } from "./lib/document-outline";
import type { LegalContentState } from "./lib/legal";
import { OperatorNotice } from "./OperatorDocument";
import { OperatorText, type SiteReader } from "./OperatorText";
import { SiteDocument } from "./SiteDocument";

export interface ImprintPageProps {
	reader: SiteReader;
	state: LegalContentState;
}

/** Who runs this server, and how to reach them. */
export function ImprintPage({ reader, state }: ImprintPageProps) {
	const outline = publishedOutline(state);
	// Most imprints start with the same word as the page.
	const title = outline?.title === PAGE_LABELS.imprint ? undefined : outline?.title;
	return (
		<SiteDocument
			page="imprint"
			reader={reader}
			lead="Who runs this server, and how to reach them."
			updated={title === undefined ? outline?.facts.updated : undefined}
		>
			{outline === undefined ? (
				<OperatorText
					name="imprint"
					reader={reader}
					state={state}
					askInstead="Ask the person who gave you access who runs it."
				/>
			) : (
				<OperatorNotice outline={outline} title={title} />
			)}
		</SiteDocument>
	);
}
