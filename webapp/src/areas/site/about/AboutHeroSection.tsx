import { PauseIcon, PlayIcon } from "lucide-react";
import { useState } from "react";

import { HephaestusFlame } from "@/components/brand/HephaestusFlame";
import { Button } from "@/components/ui/button";

export function AboutHeroSection() {
	const [canMove, setCanMove] = useState(false);
	const [paused, setPaused] = useState(false);
	return (
		<section aria-labelledby="about-hero-heading" className="space-y-4">
			<div className="flex flex-col-reverse items-center gap-4 sm:flex-row sm:justify-between">
				<div className="w-full space-y-4 sm:w-auto">
					<h1 id="about-hero-heading" className="type-display text-4xl sm:text-5xl">
						About Hephaestus
					</h1>
					<p className="text-xl font-semibold text-pretty">Your personal AI mentor.</p>
				</div>
				<div className="relative shrink-0 px-6 pt-6">
					<HephaestusFlame
						interactive
						paused={paused}
						onMovingChange={setCanMove}
						className="w-36 sm:w-44"
					/>
					{canMove && (
						<div className="absolute right-0 bottom-0">
							<Button
								variant="quiet"
								size="icon-sm"
								aria-label={paused ? "Resume flame animation" : "Pause flame animation"}
								onClick={() => setPaused(!paused)}
							>
								{paused ? <PlayIcon /> : <PauseIcon />}
							</Button>
						</div>
					)}
				</div>
			</div>
			<p className="max-w-3xl text-lg leading-relaxed text-pretty text-muted-foreground">
				Developers grow by doing real work and getting feedback from people who know the craft:
				senior developers, reviewers, teachers and team leads. Hephaestus gives you feedback
				alongside them, on the practices your team chose, such as writing clear issues or testing a
				change. When a review finds a problem it can point to in your work, it can suggest a next
				step. You can ask about the feedback in a conversation, and you decide what to do with it.
			</p>
		</section>
	);
}
