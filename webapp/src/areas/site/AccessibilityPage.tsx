import type { ReactNode } from "react";

import { DocLink } from "@/components/patterns/details/DocLink";
import { Section } from "@/components/patterns/page/Section";
import { InlineLink } from "@/components/ui/inline-link";
import { PAGE_LABELS } from "@/lib/navigation-labels";
import { REPOSITORY_URL } from "@/lib/source-links";

import { InfoPage } from "./InfoPage";

/** Who to tell about a barrier. The docs own the statement itself, with its checks and known limits. */
export function AccessibilityPage({ back }: { back?: ReactNode }) {
	return (
		<InfoPage back={back} title={PAGE_LABELS.accessibility}>
			<p className="text-pretty">
				Hephaestus aims to work with a keyboard, with magnified content, with speech input and with
				a screen reader. The accessibility statement says what we checked, what we found and what is
				not checked yet.
			</p>
			<DocLink doc="accessibility">Read the accessibility statement</DocLink>
			<Section title="Tell us about a barrier">
				<p className="text-pretty">
					If something stops you from using Hephaestus, open an{" "}
					<InlineLink tone="prose" external href={`${REPOSITORY_URL}/issues/new?template=bug.yml`}>
						issue on GitHub
					</InlineLink>
					. Say which page it was, what you tried to do, and which browser and assistive technology
					you use. The issue is public, so leave out anything private.
				</p>
			</Section>
		</InfoPage>
	);
}
