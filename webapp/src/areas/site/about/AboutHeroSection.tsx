import type { StyleWithCustomProperties } from "@/areas/site/landing/custom-properties";
import { Hephaestus } from "@/areas/site/landing/Hephaestus";
import { LandingBubble } from "@/areas/site/landing/LandingCards";

export function AboutHeroSection() {
	return (
		<section aria-labelledby="about-hero-heading" className="space-y-4">
			<h1 id="about-hero-heading" className="text-4xl font-bold tracking-display sm:text-5xl">
				About Hephaestus
			</h1>
			<p className="text-xl font-semibold text-pretty">Your personal AI mentor.</p>
			<div
				className="flex items-center gap-3 py-2 sm:gap-5"
				style={{ "--figure": "6.5rem" } satisfies StyleWithCustomProperties}
			>
				<Hephaestus mood="glad" />
				<LandingBubble tail="left" speaker="Hephaestus says:">
					<p className="text-base leading-snug font-semibold text-balance sm:text-lg">
						I’d keep the part about the two windows.
					</p>
				</LandingBubble>
			</div>
			<p className="max-w-3xl text-lg leading-relaxed text-pretty text-muted-foreground">
				Imagine you’re writing a bug report. The booking page sold you the last seat twice. You
				mention that you had the page open in two windows. That detail gives a teammate a way to try
				it, too. I can point out what works in your report and explain why. I can make mistakes, so
				check my feedback against your work.
			</p>
		</section>
	);
}
