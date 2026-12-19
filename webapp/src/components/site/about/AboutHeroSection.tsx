export function AboutHeroSection() {
	return (
		<section aria-labelledby="about-hero-heading" className="space-y-4">
			<h1 id="about-hero-heading" className="text-4xl font-bold tracking-display sm:text-5xl">
				About Hephaestus
			</h1>
			<p className="text-xl font-semibold text-pretty">Your personal AI mentor.</p>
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
