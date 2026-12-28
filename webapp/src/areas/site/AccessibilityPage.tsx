import { Link } from "@tanstack/react-router";

import { DocLink } from "@/components/patterns/details/DocLink";
import { Section } from "@/components/patterns/page/Section";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { REPOSITORY_URL } from "@/lib/source-links";

import type { SiteReader } from "./OperatorText";
import { SiteDocument } from "./SiteDocument";

const NEW_ISSUE = `${REPOSITORY_URL}/issues/new?template=bug.yml`;

export interface AccessibilityPageProps {
	reader: SiteReader;
	/** Opens the feedback form of the app. Absent for a visitor, who has none. */
	onReport?: () => void;
}

/**
 * How to report a barrier, privately first, and what the last audit found. This is the short form of
 * the statement in `docs/user/accessibility.mdx`, which owns the facts. Change both together.
 */
export function AccessibilityPage({ reader, onReport }: AccessibilityPageProps) {
	const imprint = (
		<InlineLink tone="prose" render={<Link to="/imprint" />}>
			{PAGE_LABELS.imprint}
		</InlineLink>
	);
	return (
		<SiteDocument
			page="accessibility"
			reader={reader}
			lead="How to report a barrier, and which ones we know."
		>
			<Section size="lg" title="Report a barrier">
				<p>
					Say which page you used, what you tried to do and what stopped you. Include your browser
					and any assistive technology you used.
				</p>
				{onReport === undefined ? (
					<p>Write privately to the operator of this server: {imprint}.</p>
				) : (
					<>
						<Button onClick={onReport}>Report a barrier</Button>
						<p>
							The admins of this server read your report, with your name and email address. You can
							also write to the operator: {imprint}.
						</p>
					</>
				)}
				<p>
					You can also{" "}
					<InlineLink tone="prose" external href={NEW_ISSUE}>
						report a barrier on GitHub
					</InlineLink>
					. GitHub reports are public, so leave out private details.
				</p>
			</Section>
			<Section size="lg" title="Accessibility status">
				<p>
					Hephaestus has not established WCAG 2.2 Level AA conformance. On 3 October 2026, scripts
					checked 51 pages and three keyboard tasks. The audit did not test screen readers. Some
					forms left buttons disabled without saying which field was missing.
				</p>
				<p>
					<DocLink doc="accessibility">Accessibility statement</DocLink>
				</p>
			</Section>
		</SiteDocument>
	);
}
