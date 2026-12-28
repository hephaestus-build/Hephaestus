import type { ReactNode } from "react";

import { LockKeyhole, Milestone } from "lucide-react";

import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { rendersContent } from "@/lib/react-node";

interface HomePageProps {
	feedback: ReactNode;
	steps: ReactNode;
	goal: ReactNode;
	nearest?: ReactNode;
	firstSteps?: ReactNode;
	quiet?: boolean;
}

export function HomePage({
	feedback,
	steps,
	goal,
	nearest,
	firstSteps,
	quiet = false,
}: HomePageProps) {
	return (
		<PageLayout width="reading">
			<PageHeader title="Home" />
			<div className="-mt-2 flex items-center gap-1.5 text-sm text-muted-foreground">
				<LockKeyhole className="size-3.5" aria-hidden /> Only you
			</div>
			{rendersContent(nearest) && (
				<p className="flex items-start gap-2 rounded-md bg-muted/50 px-3 py-2 text-sm">
					<Milestone className="mt-0.5 size-4 shrink-0 text-muted-foreground" aria-hidden />
					<span>{nearest}</span>
				</p>
			)}
			{quiet && (
				<Section id="goal" title="Your goal">
					{goal}
				</Section>
			)}
			<Section title="Your feedback">{feedback}</Section>
			{firstSteps}
			<Section title="Next steps">{steps}</Section>
			{!quiet && (
				<Section id="goal" title="Your goal">
					{goal}
				</Section>
			)}
		</PageLayout>
	);
}
