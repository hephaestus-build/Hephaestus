import type { ReactNode } from "react";

import { LockKeyhole, Milestone } from "lucide-react";

import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { rendersContent } from "@/lib/react-node";

interface HomePageProps {
	feedback?: ReactNode;
	steps?: ReactNode;
	goal?: ReactNode;
	nearest?: ReactNode;
	firstSteps?: ReactNode;
	empty?: ReactNode;
}

export function HomePage({ feedback, steps, goal, nearest, firstSteps, empty }: HomePageProps) {
	return (
		<PageLayout width="reading">
			<PageHeader
				title="Home"
				status={
					<span className="inline-flex items-center gap-1.5 text-sm text-muted-foreground">
						<LockKeyhole className="size-3.5" aria-hidden /> Only you
					</span>
				}
			/>
			{empty}
			{nearest}
			{rendersContent(feedback) && <Section title="Your feedback">{feedback}</Section>}
			{firstSteps}
			{rendersContent(steps) && <Section title="Next steps">{steps}</Section>}
			{rendersContent(goal) && (
				<Section id="goal" title="Your goal">
					{goal}
				</Section>
			)}
		</PageLayout>
	);
}

export function UpcomingStep({ children }: { children: ReactNode }) {
	return (
		<p className="flex items-start gap-2 rounded-md bg-muted/50 px-3 py-2 text-sm">
			<Milestone className="mt-0.5 size-4 shrink-0 text-muted-foreground" aria-hidden />
			{children}
		</p>
	);
}
