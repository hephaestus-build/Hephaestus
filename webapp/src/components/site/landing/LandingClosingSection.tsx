import { Link } from "@tanstack/react-router";
import { ArrowRight } from "lucide-react";
import { HephaestusMark } from "@/components/brand/HephaestusMark";
import { InlineLink } from "@/components/common/InlineLink";
import { Button } from "@/components/ui/button";
import styles from "./LandingIllustration.module.css";

interface LandingClosingSectionProps {
	onSignIn: () => void;
}

const TEXT_LINK =
	"inline-block py-0.5 font-medium text-brand-foreground underline decoration-brand-foreground/60 underline-offset-4 hover:text-brand-foreground focus-visible:text-brand-foreground";

export function LandingClosingSection({ onSignIn }: LandingClosingSectionProps) {
	// The band uses the dark palette's white primary button. Its own utility supplies the focus colors.
	return (
		<div className="dark">
			<section
				aria-labelledby="landing-closing-heading"
				className="w-full bg-brand py-14 on-brand md:py-20"
			>
				<div className="mx-auto flex w-full max-w-6xl flex-col items-start gap-8 px-4 md:flex-row md:items-center md:gap-10 md:px-6">
					<span className={styles.bandMark}>
						<HephaestusMark strokeWidth={1.75} />
					</span>
					<div className="flex-1">
						<h2
							id="landing-closing-heading"
							className="text-3xl font-bold tracking-display text-balance sm:text-4xl"
						>
							Start with the work in front of you.
						</h2>
						<p className="mt-3 max-w-xl text-lg leading-relaxed">
							Sign in to see the feedback on your work, and ask Hephaestus about it.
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
								className={TEXT_LINK}
							>
								Code on GitHub
							</InlineLink>
							<InlineLink render={<Link to="/about" preload={false} />} className={TEXT_LINK}>
								Developed at the Technical University of Munich
							</InlineLink>
						</p>
					</div>
				</div>
			</section>
		</div>
	);
}
