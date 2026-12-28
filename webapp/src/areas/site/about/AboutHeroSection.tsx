import { PauseIcon, PlayIcon } from "lucide-react";
import { useState } from "react";

import { HephaestusFlame } from "@/components/brand/HephaestusFlame";
import { Button } from "@/components/ui/button";

export function AboutHeroSection() {
	const [canMove, setCanMove] = useState(false);
	const [paused, setPaused] = useState(false);
	return (
		<div className="flex items-center justify-between gap-6">
			<p className="max-w-prose text-pretty text-muted-foreground">
				<strong className="text-foreground">Your personal AI mentor.</strong> Hephaestus gets to
				know you and helps you grow. Tell it what you want to get better at. Before a meeting, you
				can practice what to say. Afterwards, come back to the conversation and talk through what
				happened. Hephaestus can also draw on your recent project work to help you decide what to
				try next.
			</p>
			<div className="relative shrink-0 self-start px-2 pt-4 sm:px-6">
				<HephaestusFlame
					interactive
					paused={paused}
					onMovingChange={setCanMove}
					className="w-16 sm:w-24"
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
	);
}
