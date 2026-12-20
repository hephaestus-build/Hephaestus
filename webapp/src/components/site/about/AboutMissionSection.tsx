export function AboutMissionSection() {
	return (
		<div className="space-y-10">
			<section aria-labelledby="about-research-heading" className="space-y-3">
				<h2 id="about-research-heading" className="text-2xl font-bold tracking-tight sm:text-3xl">
					The research question
				</h2>
				<p className="text-muted-foreground">
					People learn the practices of their field by doing real work and getting feedback on it.
					The people who can give that feedback have little time. At the Technical University of
					Munich, researchers use Hephaestus to study AI-generated feedback. They ask whether and
					how it improves how developers apply engineering practices.
				</p>
			</section>
			<section aria-labelledby="about-design-heading" className="space-y-3">
				<h2 id="about-design-heading" className="text-2xl font-bold tracking-tight sm:text-3xl">
					Why it is built this way
				</h2>
				<ul className="list-disc space-y-3 ps-5 text-muted-foreground">
					<li>
						<strong className="text-foreground">Feedback while the work is open.</strong> Feedback
						can appear on open work when a workspace admin turns on Post on the work. After a merge
						or close, it can post only if the workspace turns on Post feedback after merge.
					</li>
					<li>
						<strong className="text-foreground">Evidence you can check.</strong> Each piece of
						feedback cites the lines or the place it looked, so you can see what it is based on.
					</li>
					<li>
						<strong className="text-foreground">One next step.</strong> When a review finds a
						problem it can point to, it suggests what to try next.
					</li>
					<li>
						<strong className="text-foreground">You decide.</strong> Fix the work, ask why, or
						disagree. There are no scores, grades or ranks.
					</li>
				</ul>
			</section>
			<section aria-labelledby="about-evidence-heading" className="space-y-3">
				<h2 id="about-evidence-heading" className="text-2xl font-bold tracking-tight sm:text-3xl">
					What is measured, and what is not evidence yet
				</h2>
				<p className="text-muted-foreground">The project keeps three questions apart:</p>
				<ol className="list-decimal space-y-3 ps-5 text-muted-foreground">
					<li>
						<strong className="text-foreground">Is the feedback right and useful?</strong>{" "}
						Hephaestus is tested offline against a small set of development cases. These cases check
						for regressions. They do not estimate quality in real use.
					</li>
					<li>
						<strong className="text-foreground">Do people use it?</strong> Use is something the
						research observes. It is never a target for the product.
					</li>
					<li>
						<strong className="text-foreground">Do people apply the practice later?</strong> This is
						the open research question. The study design is not published yet.
					</li>
				</ol>
				<p className="text-muted-foreground">
					No study results are published yet. Hephaestus makes no claim that it improves learning.
				</p>
			</section>
		</div>
	);
}
