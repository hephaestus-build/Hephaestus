import { HephaestusLogoMark, HephaestusWordmark } from "@tumaet/hephaestus-ui/brand/HephaestusLogo";
import { FeedbackTrustNote } from "@/components/site/FeedbackTrustNote";

export function AboutHeroSection() {
	return (
		<section aria-labelledby="about-hero-heading" className="space-y-6 py-4 text-center">
			<HephaestusLogoMark className="mx-auto size-16" />

			<h1 id="about-hero-heading" className="text-4xl font-bold tracking-display sm:text-5xl">
				About <HephaestusWordmark />
			</h1>
			<p className="text-2xl font-semibold tracking-tight text-balance">
				Get better at the work you already do.
			</p>
			<p className="mx-auto max-w-2xl text-xl leading-relaxed text-pretty text-muted-foreground">
				Hephaestus is an open-source AI mentor for learning through real project work. It gives
				evidence-backed feedback on pull requests and issues.
			</p>
			<p className="mx-auto max-w-2xl text-lg leading-relaxed text-pretty text-muted-foreground">
				Developers grow by doing real work and getting feedback from people who know the craft:
				senior developers, reviewers, teachers and team leads. Hephaestus gives you feedback
				alongside them, on the practices your team chose, such as writing clear issues or testing a
				change. When a review finds a problem it can point to in your work, it can suggest a next
				step. You can ask about the feedback in a conversation, and you decide what to do with it.
			</p>
			<FeedbackTrustNote className="mx-auto max-w-2xl text-base leading-relaxed text-pretty text-muted-foreground" />
		</section>
	);
}
