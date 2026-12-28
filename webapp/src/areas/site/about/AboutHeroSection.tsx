import { PauseIcon, PlayIcon } from "lucide-react";
import { useId, useState } from "react";

import { HephaestusFlame } from "@/components/brand/HephaestusFlame";
import { Button } from "@/components/ui/button";

export function AboutHeroSection() {
	const headingId = useId();
	const [canMove, setCanMove] = useState(false);
	const [paused, setPaused] = useState(false);
	return (
		<section aria-labelledby={headingId} className="space-y-4">
			<div className="flex flex-col-reverse items-center gap-4 sm:flex-row sm:justify-between">
				<div className="w-full space-y-4 sm:w-auto">
					<h1 id={headingId} className="text-4xl type-display sm:text-5xl">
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
				Hephaestus gets to know you and helps you grow. Tell it what you want to get better at.
				Before a meeting, you can practice what to say. Afterwards, come back to the conversation
				and talk through what happened. Hephaestus can also draw on your recent project work to help
				you decide what to try next.
			</p>
		</section>
	);
}
