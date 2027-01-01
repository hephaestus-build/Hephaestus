import { type ReactNode, type Ref, useId } from "react";

import { HephaestusLogo } from "@/components/brand/HephaestusLogo";
import { LegalLinks } from "@/components/patterns/access/LegalLinks";

import { PageHeader } from "./PageHeader";
import { PageLayout } from "./PageLayout";
import { StandardPageSurface } from "./StandardPageSurface";

export interface ApprovalPageProps {
	title: string;
	/** The caller supplies the skeleton for its request. */
	loading: boolean;
	/** Focus the result when it replaces the action. */
	headingRef?: Ref<HTMLHeadingElement>;
	children: ReactNode;
}

/**
 * One decision on a page of its own, outside the app navigation: the logo, a title, the question and the legal links.
 *
 * **Use it** for a page that a link from outside opens to ask for one answer, such as access for an
 * app or approval of a device.
 * **Not for** a confirmation inside the app: use `ConfirmDialog`.
 *
 * While `loading`, the caller shows the skeleton of its own request. Pass `headingRef` so that the
 * result takes focus when it replaces the action.
 */
export function ApprovalPage({ title, loading, headingRef, children }: ApprovalPageProps) {
	const headingId = useId();
	return (
		<StandardPageSurface>
			<PageLayout width="narrow">
				<HephaestusLogo />
				<section aria-labelledby={headingId} aria-busy={loading} className="space-y-4">
					<PageHeader title={title} headingId={headingId} headingRef={headingRef} />
					{children}
				</section>
				<LegalLinks />
			</PageLayout>
		</StandardPageSurface>
	);
}
