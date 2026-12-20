import { DocLink } from "@/components/common/DocLink";

export function AboutCallToActionSection() {
	return (
		<section aria-labelledby="about-participate-heading" className="space-y-3">
			<h2 id="about-participate-heading" className="text-2xl font-bold tracking-tight sm:text-3xl">
				Take part in research
			</h2>
			<p className="text-muted-foreground">
				An instance that runs a research program asks you separately whether to allow research use
				of your data. Saying no has no disadvantage, and you can change your answer later.
			</p>
			<DocLink doc="privacy">How research use works</DocLink>
		</section>
	);
}
