import { LandingClosingSection } from "./LandingClosingSection";
import { LandingFaqSection } from "./LandingFaqSection";
import { LandingHeroSection } from "./LandingHeroSection";
import { LandingLastSeatSection } from "./LandingLastSeatSection";
import { LandingNextSection } from "./LandingNextSection";
import { LandingPrivateSection } from "./LandingPrivateSection";
import { LandingRehearsalSection } from "./LandingRehearsalSection";
import { LandingStartSection } from "./LandingStartSection";
import { LandingWayHomeSection } from "./LandingWayHomeSection";

interface LandingPageProps {
	onSignIn: () => void;
}

/** One small story from the first screen to the last: a bug report, a first talk, and the next speaker. */
export function LandingPage({ onSignIn }: LandingPageProps) {
	return (
		<div className="flex flex-col">
			<LandingHeroSection />
			<LandingLastSeatSection />
			<LandingRehearsalSection />
			<LandingWayHomeSection />
			<LandingNextSection />
			<LandingPrivateSection />
			<LandingStartSection onSignIn={onSignIn} />
			<LandingFaqSection />
			<LandingClosingSection onSignIn={onSignIn} />
		</div>
	);
}
