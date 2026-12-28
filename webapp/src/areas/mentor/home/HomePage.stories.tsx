import { ArrowRight } from "lucide-react";
import { useState } from "react";
import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import {
	orbitPersonalFeedback,
	orbitPersonalLatestReview,
	orbitPersonalResults,
	orbitPlanAudience,
	story,
} from "#screenshot-story";
import { dateText } from "@/areas/mentor/plans/own-plan";
import { NoWorkspace } from "@/components/patterns/status/NoWorkspace";
import { count, text } from "@/components/practice-vocabulary/feedback-text";
import { FeedbackPoint } from "@/components/practice-vocabulary/FeedbackPoint";
import { getGroupVisual } from "@/components/practice-vocabulary/group-visuals";
import { PracticeFeedbackDisclosure } from "@/components/practice-vocabulary/PracticeFeedbackDisclosure";
import { PracticeWorkStrip } from "@/components/practice-vocabulary/PracticeWorkStrip";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { itemName } from "@/lib/item-kinds";
import { withStandardPage } from "@/stories/decorators";

import { GoalSummary, HomePage, UpcomingStep } from "./HomePage";

const save = fn();
const openResult = fn();
const { orbit, nightwatch } = story.workspaces;

function Cards({ many }: { many: boolean }) {
	const [open, setOpen] = useState<string | undefined>(orbitPersonalFeedback[0]?.id);
	return (
		<>
			<div className="space-y-2">
				{orbitPersonalFeedback.map((card) => (
					<PracticeFeedbackDisclosure
						key={card.id}
						disclosure={{
							id: card.id,
							headline: card.headline,
							practice: card.practice.name,
							workspace: many ? orbit.name : undefined,
							state: card.isNew ? "new" : "open",
							open: open === card.id,
							onOpenChange: (expanded) => setOpen(expanded ? card.id : undefined),
							detail: {
								status: "ready",
								card: {
									feedbackId: card.id,
									practiceName: card.practice.name,
									practiceSlug: card.practice.slug,
									group: {
										...card.practice.group,
										icon: getGroupVisual(card.practice.group.icon, card.practice.group.color).Icon,
									},
									headline: card.headline,
									body: card.body,
									nextStep: card.nextStep,
									preparedAt: new Date(card.preparedAt),
									timestamp: new Date(card.preparedAt),
									state: "open",
									condition: [
										text(
											`Resolves after ${count(card.cleanNeeded, "clean review", "clean reviews")} in a row.`,
										),
									],
									cleanNeeded: card.cleanNeeded,
									cleanWork: card.cleanWork.map(({ item, recordedAt, resultId }) => ({
										ref: item,
										date: new Date(recordedAt),
										observationId: resultId,
									})),
									reviewedWork: card.evidence.map(({ item, recordedAt, resultId }) => ({
										ref: item,
										date: new Date(recordedAt),
										outcome: "NOT_MET",
										observationId: resultId,
									})),
								},
							},
						}}
						point={
							<FeedbackPoint
								showHeadline={false}
								point={{
									kind: "IMPROVE",
									seen: card.headline,
									why: card.body,
									next: null,
									example: null,
									practiceNames: [card.practice.name],
									places: [],
								}}
							/>
						}
						showNextStepWithPoint
						workStrip={
							<PracticeWorkStrip
								marks={orbitPersonalResults
									.filter(({ practice }) => practice.slug === card.practice.slug)
									.slice(0, 5)
									.reverse()
									.map(({ id, review, recordedAt, outcome }) => ({
										id,
										work: itemName(review.item),
										at: new Date(recordedAt),
										outcome,
									}))}
								onOpenResult={openResult}
								openHistory={<InlineLink href="#history">Practice history</InlineLink>}
							/>
						}
						onResolve={save}
						onDisagree={fn()}
						onRate={fn()}
						why={
							<Button variant="ghost" size="sm">
								Why?
							</Button>
						}
						discuss={
							<Button variant="ghost" size="sm">
								Discuss
							</Button>
						}
					/>
				))}
			</div>
			<InlineLink href="#feedback" tone="action">
				All feedback <ArrowRight className="size-3.5" aria-hidden />
			</InlineLink>
		</>
	);
}

const goal = <GoalSummary words={story.goal} workspaceName={orbit.name} onEdit={fn()} />;

const steps = (
	<div className="space-y-2">
		<div className="flex items-start justify-between gap-3 rounded-lg border p-3 text-sm">
			<div className="space-y-1">
				<p className="font-medium">{story.plan.nextStep}</p>
				<p className="text-muted-foreground">
					{dateText(story.plan.due)} · {story.plan.name} · {orbit.name}
				</p>
				<p className="text-muted-foreground">Person to ask: {story.people.theo.name}</p>
			</div>
			<Button variant="outline" size="sm">
				Done
			</Button>
		</div>
		<InlineLink href="#plans" tone="action">
			All plans <ArrowRight className="size-3.5" aria-hidden />
		</InlineLink>
	</div>
);

const meta = preview.meta({
	component: HomePage,
	decorators: [withStandardPage],
	parameters: { layout: "fullscreen" },
	tags: ["page"],
	args: {
		feedback: <Cards many />,
		steps,
		goal,
		nearest: (
			<UpcomingStep>
				<InlineLink href="#step" tone="action">
					{dateText(story.plan.due)} · {story.plan.nextStep} · {story.plan.name} · {orbit.name}{" "}
					<ArrowRight className="size-3.5" aria-hidden />
				</InlineLink>
			</UpcomingStep>
		),
	},
});

export const ThreeWorkspaces = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("heading", { name: "Home" })).toBeVisible();
		await expect(canvas.getByText("Next step", { exact: true })).toBeVisible();
		await expect(canvas.getByText("New", { exact: true })).toBeVisible();
		await expect(
			canvas.getAllByText("State how to verify the change", { exact: true }),
		).toHaveLength(1);
		await expect(canvas.getByRole("button", { name: "I fixed this" })).toBeVisible();
		const strip = canvas.getByRole("list", {
			name: "Latest reviews of your work for this practice",
		});
		await expect(strip.querySelectorAll("button")).toHaveLength(5);
		await userEvent.click(canvas.getByRole("button", { name: /#226.*20 Oct.*Met/u }));
		await expect(openResult).toHaveBeenCalledWith(orbitPersonalFeedback[0]?.cleanWork[0]?.resultId);
		await userEvent.click(canvas.getByRole("button", { name: "Feedback timeline" }));
		await expect(canvas.getByRole("button", { name: "Feedback timeline" })).toHaveAttribute(
			"aria-expanded",
			"true",
		);
		await userEvent.click(canvas.getByRole("button", { name: /^New behavior arrives/u }));
		await expect(canvas.getByRole("button", { name: /^New behavior arrives/u })).toHaveAttribute(
			"aria-expanded",
			"true",
		);
		await userEvent.click(canvas.getByRole("button", { name: "I fixed this" }));
		await expect(save).toHaveBeenCalledWith("ADDRESSED");
	},
});

export const OneWorkspace = meta.story({
	args: {
		feedback: <Cards many={false} />,
		nearest: undefined,
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "About feedback cards" })).toBeVisible();
	},
});

export const FirstDay = meta.story({
	args: {
		nearest: undefined,
		feedback: (
			<p className="text-sm text-muted-foreground">
				Nothing for you yet. Hephaestus writes here when a review of your work has something to say.
			</p>
		),
		firstSteps: (
			<section className="space-y-3">
				<h2 className="text-lg font-semibold">First steps</h2>
				<ul className="divide-y rounded-lg border text-sm">
					<li className="p-3">Choose where Hephaestus can use AI</li>
					<li className="p-3">Connect your GitHub account</li>
					<li className="p-3">Open a pull request for your first review</li>
					<li className="p-3">
						<InlineLink href="#example">See an example</InlineLink>
					</li>
				</ul>
			</section>
		),
		steps: (
			<p className="text-sm text-muted-foreground">
				Your next steps appear when a plan is published for you.
			</p>
		),
		goal: <GoalSummary onEdit={fn()} />,
	},
});

export const NothingNew = meta.story({
	args: {
		goalFirst: true,
		nearest: undefined,
		feedback: (
			<p className="text-sm">
				Nothing new.{" "}
				{orbitPersonalLatestReview?.completedAt != null && (
					<>
						Last review:{" "}
						<InlineLink href="#review">
							{orbitPersonalLatestReview.item.label},{" "}
							{dateText(orbitPersonalLatestReview.completedAt)}
						</InlineLink>
					</>
				)}
			</p>
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("heading", { level: 2 })[0]).toHaveTextContent("Your goal");
		await expect(canvas.getByText("Used in private answers in Orbit Labs.")).toBeVisible();
	},
});

export const Teacher = meta.story({
	args: {
		nearest: undefined,
		goal: <GoalSummary onEdit={fn()} />,
		feedback: (
			<p className="text-sm text-muted-foreground">
				Nothing for you yet. Hephaestus writes here when a review of your work has something to say.
			</p>
		),
		steps: (
			<div className="space-y-2 text-sm">
				<div className="rounded-lg border p-3">
					<InlineLink href="#release" tone="action">
						{story.plan.name} · {count(orbitPlanAudience.length, "person", "people")} · You are the
						person to ask <ArrowRight className="size-3.5" aria-hidden />
					</InlineLink>
				</div>
				<InlineLink href="#plans" tone="action">
					All plans <ArrowRight className="size-3.5" aria-hidden />
				</InlineLink>
			</div>
		),
	},
});

export const WithoutWorkspace = meta.story({
	args: {
		feedback: undefined,
		steps: undefined,
		goal: <GoalSummary onEdit={fn()} />,
		nearest: undefined,
		empty: (
			<NoWorkspace
				headingLevel={2}
				creation="allowed"
				secondaryAction={
					<InlineLink href="#administration" tone="prose">
						Instance administration
					</InlineLink>
				}
			/>
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("heading", { name: "No workspace" })).toBeVisible();
		await expect(canvas.getByRole("link", { name: "Create workspace" })).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Set a goal" })).toBeVisible();
	},
});

export const WorkspaceUnavailable = meta.story({
	args: {
		feedback: (
			<>
				<div
					role="status"
					className="flex items-center justify-between gap-2 rounded-md border p-3 text-sm"
				>
					<span>We could not read {nightwatch.name}.</span>
					<Button variant="outline" size="sm">
						Try again
					</Button>
				</div>
				<Cards many />
			</>
		),
	},
});

export const Loading = meta.story({
	args: {
		nearest: undefined,
		feedback: <Skeleton className="h-28 w-full" />,
		steps: <Skeleton className="h-16 w-full" />,
	},
});
