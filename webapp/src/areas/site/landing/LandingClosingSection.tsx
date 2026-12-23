import { cn } from "cn";
import { ArrowRight } from "lucide-react";

import { Button } from "@/components/ui/button";

import { Hephaestus, HephaestusHand } from "./Hephaestus";
import styles from "./LandingScenes.module.css";

interface LandingClosingSectionProps {
	onSignIn: () => void;
}

export function LandingClosingSection({ onSignIn }: LandingClosingSectionProps) {
	// The band uses the dark palette's white primary button. Its own utility supplies the focus colors.
	return (
		<div className="dark">
			<section
				aria-labelledby="landing-closing-heading"
				className={cn(styles.closing, "w-full bg-brand py-16 on-brand sm:py-24")}
			>
				<div
					className={cn(
						styles.wrap,
						"flex flex-col-reverse items-start gap-10 md:flex-row md:items-center md:justify-between",
					)}
				>
					<div>
						<h2 id="landing-closing-heading" className={cn(styles.headline, "max-w-2xl")}>
							What shall we look at together?
						</h2>
						<Button size="lg" onClick={onSignIn} className="mt-8">
							Sign in
							<ArrowRight data-icon="inline-end" />
						</Button>
					</div>
					<span className={cn(styles.waves, "md:mr-16")}>
						<Hephaestus mood="glad" follows />
						<HephaestusHand side="right" />
					</span>
				</div>
			</section>
		</div>
	);
}
