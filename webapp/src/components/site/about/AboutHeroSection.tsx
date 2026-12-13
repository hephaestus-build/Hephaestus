export function AboutHeroSection() {
	return (
		<section aria-labelledby="about-hero-heading" className="space-y-4">
			<h1 id="about-hero-heading" className="text-4xl font-bold tracking-display sm:text-5xl">
				About Hephaestus
			</h1>
			<p className="text-xl font-semibold text-pretty">An AI mentor for the work you are doing.</p>
			<p className="max-w-3xl text-lg leading-relaxed text-pretty text-muted-foreground">
				Hephaestus is an open-source AI mentor for learning through real project work. Software
				engineering is the first use case. Hephaestus can give feedback on pull requests, merge
				requests and issues. It shows what the feedback is based on and helps you decide what to try
				next.
			</p>
		</section>
	);
}
