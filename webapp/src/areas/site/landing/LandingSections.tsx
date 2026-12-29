import { Link } from "@tanstack/react-router";
import type { ReactNode } from "react";

import { DocLink } from "@/components/patterns/details/DocLink";
import { Section } from "@/components/patterns/page/Section";
import { InlineLink } from "@/components/ui/inline-link";

/** What a visitor asks after the first screen: what comes next, for whom, under which rules, and how to get it. */
export function LandingSections() {
	return (
		<div className="grid gap-x-16 gap-y-12 leading-relaxed text-pretty md:grid-cols-2">
			<Section size="lg" title="What happens next?">
				<p>
					What did your teammates notice when they saw the sketches? Come back to the same
					conversation in <strong>Ask Hephaestus</strong> and talk through what you’d change.
				</p>
				<p>
					You can start before your first review. Bring a decision you’re facing or rehearse a
					conversation you’ve been putting off.
				</p>
				<Links>
					<DocLink doc="conversationExamples">What can I ask?</DocLink>
				</Links>
			</Section>
			<Section size="lg" title="Who is Hephaestus for today?">
				<p>We’re starting with software engineering teams and courses.</p>
				<p>
					A practice is a way of working your team agrees on, such as explaining why you made a
					decision. Hephaestus can review your work against those practices. You can ask why,
					disagree or try a suggestion and see what changes.
				</p>
			</Section>
			<Section size="lg" title="Your choices and privacy">
				<p>
					You choose which AI may answer your questions. AI can make mistakes. Check its feedback
					against your work. Hephaestus doesn’t score, grade or rank you.
				</p>
				<Links>
					<DocLink doc="whoCanSeeWhat">Who can see what</DocLink>
					<DocLink doc="yourAiChoice">Your AI choice</DocLink>
					<InlineLink tone="prose" render={<Link to="/privacy" />}>
						Privacy on this server
					</InlineLink>
				</Links>
			</Section>
			<Section size="lg" title="Set up Hephaestus">
				<p>
					A workspace admin chooses the practices to review. If you host Hephaestus, you choose the
					AI models.
				</p>
				<Links>
					<DocLink doc="teamRequirements">Team requirements</DocLink>
					<DocLink doc="useInACourse">Use Hephaestus in a course</DocLink>
					<DocLink doc="firstSteps">Host Hephaestus</DocLink>
				</Links>
				<p>
					The Applied Education Technologies research group at the Technical University of Munich
					maintains Hephaestus.{" "}
					<InlineLink tone="prose" render={<Link to="/about" />}>
						About the open-source project
					</InlineLink>
				</p>
			</Section>
		</div>
	);
}

function Links({ children }: { children: ReactNode }) {
	return <div className="flex flex-col items-start gap-1.5">{children}</div>;
}
