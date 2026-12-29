import { cn } from "cn";

import { PAGE_GUTTERS } from "@/components/patterns/page/StandardPageSurface";

import { LandingHeroSection } from "./LandingHeroSection";
import { LandingSections } from "./LandingSections";

export interface LandingPageProps {
	/** The address of this server, which a visitor compares with the one they were given. */
	host: string;
}

export function LandingPage({ host }: LandingPageProps) {
	return (
		<div className={cn("pt-6 pb-16 sm:pt-10 lg:pt-20 lg:pb-24", PAGE_GUTTERS)}>
			<div className="mx-auto flex max-w-6xl flex-col gap-16 lg:gap-24">
				<LandingHeroSection host={host} />
				<LandingSections />
			</div>
		</div>
	);
}
