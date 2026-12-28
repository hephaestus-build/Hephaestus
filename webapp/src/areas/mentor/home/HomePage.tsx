import { Fragment, type ReactNode } from "react";

import { LockKeyhole, Milestone } from "lucide-react";

import { FeedbackCardsInfo } from "@/areas/mentor/feedback/FeedbackCardsInfo";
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
	goalFirst?: boolean;
	nearest?: ReactNode;
	firstSteps?: ReactNode;
	empty?: ReactNode;
}

export function HomePage({
	feedback,
	steps,
	goal,
	goalFirst,
	nearest,
	firstSteps,
	empty,
}: HomePageProps) {
	const goalSection = rendersContent(goal) && (
		<Section key="goal" id="goal" title="Your goal">
			{goal}
		</Section>
	);
	const sections = (
		<Fragment key="activity">
			{rendersContent(feedback) && (
				<Section title="Your feedback" info={<FeedbackCardsInfo />}>
					{feedback}
				</Section>
			)}
			{firstSteps}
			{rendersContent(steps) && <Section title="Next steps">{steps}</Section>}
		</Fragment>
	);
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
			{goalFirst === true ? [goalSection, sections] : [sections, goalSection]}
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

export function GoalSummary({
	words,
	workspaceName,
	onEdit,
}: {
	words?: string;
	workspaceName?: string;
	onEdit: () => void;
}) {
	const saved = hasText(words);
	return (
		<div className="space-y-1 text-sm">
			<div className="flex flex-wrap items-baseline gap-x-3 gap-y-1">
				<p className={saved ? "wrap-anywhere" : "text-muted-foreground"}>
					{saved ? words : "You have no goal yet."}
				</p>
				<Button size="sm" variant="outline" onClick={onEdit}>
					{saved ? "Edit" : "Set a goal"}
				</Button>
			</div>
			{saved && (
				<p className="text-muted-foreground">
					{hasText(workspaceName)
						? `Used in private answers in ${workspaceName}.`
						: "Kept for you."}
				</p>
			)}
		</div>
	);
}
