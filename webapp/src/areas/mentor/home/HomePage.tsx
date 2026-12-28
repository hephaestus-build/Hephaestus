import type { ReactNode } from "react";

import { LockKeyhole, Milestone } from "lucide-react";

import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { Button } from "@/components/ui/button";
import { rendersContent } from "@/lib/react-node";
import { hasText } from "@/lib/text";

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

export function GoalSummary({ words, onEdit }: { words?: string; onEdit: () => void }) {
	const saved = hasText(words);
	return (
		<div className="flex flex-wrap items-baseline gap-x-3 gap-y-1 text-sm">
			<p className={saved ? "wrap-anywhere" : "text-muted-foreground"}>
				{saved ? words : "You have no goal yet."}
			</p>
			<Button size="sm" variant="outline" onClick={onEdit}>
				{saved ? "Edit" : "Set a goal"}
			</Button>
		</div>
	);
}
