import { Link } from "@tanstack/react-router";
import { ArrowRight } from "lucide-react";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";

interface LandingClosingSectionProps {
	onSignIn: () => void;
}

export function LandingClosingSection({ onSignIn }: LandingClosingSectionProps) {
	// The band wears the dark palette in both color modes.
	return (
		<div className="dark">
			<section
				aria-labelledby="landing-closing-heading"
				className="w-full border-t bg-card py-14 text-foreground md:py-20"
			>
				<div className="mx-auto flex w-full max-w-6xl flex-col items-start gap-8 px-4 min-[1200px]:px-0 sm:px-6 md:flex-row md:items-center md:gap-10">
					<div className="flex-1">
						<h2
							id="landing-closing-heading"
							className="text-3xl type-display text-balance sm:text-4xl"
						>
							Start with the work in front of you.
						</h2>
						<p className="mt-3 max-w-xl text-lg leading-relaxed">
							Sign in and tell Hephaestus what you want to get better at.
						</p>
					</div>
					<div className="flex w-full flex-col gap-4 sm:w-auto sm:items-end">
						<Button size="lg" onClick={onSignIn} className="w-full sm:w-auto">
							Sign in
							<ArrowRight data-icon="inline-end" />
						</Button>
						<p className="flex flex-col gap-2 text-base sm:items-end">
							<InlineLink
								href="https://github.com/hephaestus-build/Hephaestus"
								external
								tone="prose"
								className="inline-block"
							>
								Code on GitHub
							</InlineLink>
							<InlineLink
								render={<Link to="/about" preload={false} />}
								tone="prose"
								className="inline-block"
							>
								Developed at the Technical University of Munich
							</InlineLink>
						</p>
					</div>
				</div>
			</section>
		</div>
	);
}
