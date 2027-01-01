import { Link } from "@tanstack/react-router";

import { InlineLink } from "@/components/ui/inline-link";
import { PAGE_LABELS } from "@/domain/navigation/navigation-labels";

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
			updated={title === undefined ? outline?.updated : undefined}
		>
			{outline === undefined ? (
				<OperatorText page="imprint" reader={reader} state={state}>
					<p>
						Look under{" "}
						<InlineLink tone="prose" render={<Link to="/privacy" />}>
							{PAGE_LABELS.privacy}
						</InlineLink>{" "}
						for contact details. If someone shared this address with you, ask them for the
						operator’s name, address and contact details.
					</p>
				</OperatorText>
			) : (
				<OperatorNotice outline={outline} title={title} />
			)}
		</SiteDocument>
	);
}
