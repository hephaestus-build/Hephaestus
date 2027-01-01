import { Link } from "@tanstack/react-router";

import { InstitutionalAttribution } from "@/areas/operations/installation/site/landing/InstitutionalAttribution";
import { InlineLink } from "@/components/ui/inline-link";

export function LandingProjectOriginsSection() {
	return (
		<section aria-labelledby="project-origins-heading" className="border-y bg-muted/50">
			<div className="mx-auto grid w-full max-w-6xl items-center gap-6 px-4 py-10 min-[1200px]:px-0 sm:px-6 sm:py-14 md:grid-cols-[minmax(0,1fr)_auto]">
				<div className="max-w-2xl space-y-3">
					<h2 id="project-origins-heading" className="text-3xl type-display sm:text-4xl">
						Open source, from TUM
					</h2>
					<p className="text-muted-foreground">
						Hephaestus is developed by the Applied Education Technologies group at the Technical
						University of Munich.
					</p>
					<p className="text-sm text-muted-foreground">
						MIT license · led by Felix T.J. Dietrich at TUM
					</p>
					<InlineLink tone="prose" render={<Link to="/about" preload={false} />}>
						About the project and the research
					</InlineLink>
				</div>
				<InstitutionalAttribution />
			</div>
		</section>
	);
}
