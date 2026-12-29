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

/** A single decision on a standalone page, outside the app navigation. */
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
