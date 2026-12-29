import { DocLink } from "@/components/patterns/details/DocLink";

export function LandingFeedbackSection() {
	return (
		<section
			aria-labelledby="landing-feedback-heading"
			className="mx-auto w-full max-w-6xl px-4 py-10 min-[1200px]:px-0 sm:px-6 sm:py-14"
		>
			<h2 id="landing-feedback-heading" className="text-3xl type-display sm:text-4xl">
				How the feedback works
			</h2>
			<ul className="mt-4 max-w-3xl list-disc space-y-2 ps-5 text-muted-foreground">
				<li>Feedback is about your work, without scores, grades or ranks.</li>
				<li>
					AI writes the feedback and can make mistakes. Check the evidence, ask why, or disagree.
				</li>
				<li>
					Each member chooses which AI may answer their questions to Hephaestus:{" "}
					<strong>In-house</strong>, <strong>Cloud</strong> or <strong>No AI</strong>. Hephaestus
					does not review the work of a member who chose <strong>No AI</strong>.{" "}
					<DocLink doc="whoCanSeeWhat">Who can see what</DocLink>
				</li>
			</ul>
		</section>
	);
}
