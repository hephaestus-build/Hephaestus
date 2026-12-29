import { Link } from "@tanstack/react-router";

import { DocLink } from "@/components/patterns/details/DocLink";
import { Section } from "@/components/patterns/page/Section";
import { InlineLink } from "@/components/ui/inline-link";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { REPOSITORY_URL } from "@/lib/source-links";

import { publishedOutline } from "./lib/document-outline";
import type { LegalContentState } from "./lib/legal";
import { OperatorNotice } from "./OperatorDocument";
import { OperatorText, type SiteReader } from "./OperatorText";
import { SiteDocument } from "./SiteDocument";

const NEW_ISSUE = `${REPOSITORY_URL}/issues/new?template=bug.yml`;

export interface AccessibilityPageProps {
	reader: SiteReader;
	/** The statement of the operator, who answers for this server. */
	state: LegalContentState;
}

/**
 * The statement of the operator, how to ask for help, and what the project tested. The last part is the
 * short form of `docs/user/accessibility.mdx`, which owns the facts. Change both together.
 */
export function AccessibilityPage({ reader, state }: AccessibilityPageProps) {
	const outline = publishedOutline(state);
	const imprint = (
		<InlineLink tone="prose" render={<Link to="/imprint" />}>
			{PAGE_LABELS.imprint}
		</InlineLink>
	);
	return (
		<SiteDocument page="accessibility" reader={reader}>
			{outline === undefined ? (
				<OperatorText page="accessibility" reader={reader} state={state} />
			) : (
				<OperatorNotice outline={outline} title={outline.title ?? "Accessibility statement"} />
			)}
			<Section size="lg" title="Report a barrier">
				{outline === undefined ? (
					<p>
						Look in the {imprint} for the server operator’s contact details. If you cannot find
						them, ask whoever shared this address how to reach the operator.
					</p>
				) : (
					<p>Look for a contact in this server’s accessibility statement or in the {imprint}.</p>
				)}
				<p>
					Say which page you used, what you tried to do and what stopped you. You can ask for
					another way to complete the task. If you can, include your browser version and any
					assistive technology you used.
				</p>
			</Section>
			<Section size="lg" title="What the project tested">
				<p>
					The Hephaestus project has not established conformance with WCAG 2.2 Level AA. The
					automated checks on 3 October 2026 covered the web app as it was then. They did not
					include screen readers.
				</p>
				<p>
					<DocLink doc="accessibility">Project accessibility statement</DocLink>
				</p>
			</Section>
			<Section size="lg" title="Report a bug to the project">
				<p>
					This GitHub issue will be public. Leave out personal details and private workspace data,
					including in screenshots.
				</p>
				<p>
					<InlineLink tone="prose" external href={NEW_ISSUE}>
						Open a public issue on GitHub
					</InlineLink>
				</p>
			</Section>
		</SiteDocument>
	);
}
