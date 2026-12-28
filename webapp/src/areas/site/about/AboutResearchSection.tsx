import { DocLink } from "@/components/patterns/details/DocLink";
import { Section } from "@/components/patterns/page/Section";

/** What the research asks and what it cannot claim yet. The docs have the reasons and the measures. */
export function AboutResearchSection() {
	return (
		<Section title="Research" id="about-research">
			<div className="space-y-3 text-muted-foreground">
				<p>
					At the Technical University of Munich, researchers use Hephaestus to study AI-generated
					feedback. They ask whether and how it improves how developers apply engineering practices.
					No study results are published yet. Hephaestus makes no claim that it improves learning.
				</p>
				<p className="flex flex-wrap gap-x-5 gap-y-2 text-sm">
					<DocLink doc="research">The research behind Hephaestus</DocLink>
					<DocLink doc="privacy">How research use works</DocLink>
				</p>
			</div>
		</Section>
	);
}
