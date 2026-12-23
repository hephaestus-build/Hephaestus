import { LandingClosingSection } from "./LandingClosingSection";
import { LandingExampleSection } from "./LandingExampleSection";
import { LandingFaqSection } from "./LandingFaqSection";
import { LandingFeedbackSection } from "./LandingFeedbackSection";
import { LandingHeroSection } from "./LandingHeroSection";
import { LandingProjectOriginsSection } from "./LandingProjectOriginsSection";

interface LandingPageProps {
	onSignIn: () => void;
}

export function LandingPage({ onSignIn }: LandingPageProps) {
	return (
		<div className="flex flex-col">
			<LandingHeroSection onSignIn={onSignIn} />
			<LandingExampleSection />
			<LandingFeedbackSection />
			<LandingProjectOriginsSection />
			<LandingFaqSection />
			<LandingClosingSection onSignIn={onSignIn} />
		</div>
	);
}
