import { Link } from "@tanstack/react-router";
import { useId } from "react";

import { buttonVariants } from "@/components/ui/button";

import { LandingConversation } from "./LandingConversation";
import styles from "./LandingHeroSection.module.css";

export interface LandingHeroSectionProps {
	host: string;
}

export function LandingHeroSection({ host }: LandingHeroSectionProps) {
	const headingId = useId();
	return (
		<section
			aria-labelledby={headingId}
			className="grid items-center gap-x-16 gap-y-12 lg:grid-cols-[minmax(0,1.1fr)_minmax(0,1fr)]"
		>
			<div>
				<h1 id={headingId} className="text-4xl type-display text-balance sm:text-5xl lg:text-6xl">
					Your personal <span className={styles.underlined}>AI mentor.</span>
				</h1>
				<p className="mt-6 text-xl font-semibold text-pretty sm:text-2xl">
					Learn from the work you do every day.
				</p>
				<p className="mt-3 max-w-xl text-lg leading-relaxed text-pretty text-muted-foreground">
					Hephaestus gets to know you and what you want to learn. It remembers what you’ve tried and
					helps you decide what to do next.
				</p>
				<div className="mt-8 flex flex-col gap-x-4 gap-y-2 sm:flex-row sm:items-center">
					<Link
						to="/example"
						preload={false}
						className={buttonVariants({ size: "lg", className: "w-full sm:w-auto" })}
					>
						See an example of feedback
					</Link>
					<p className="text-sm text-muted-foreground max-sm:text-center">No sign-in needed</p>
				</div>
				<p className="mt-8 max-w-xl text-sm text-pretty text-muted-foreground">
					You’re on <strong className="font-medium wrap-anywhere text-foreground">{host}</strong>.
					Sign in at the address your team or course gave you.
				</p>
			</div>
			<LandingConversation />
		</section>
	);
}
