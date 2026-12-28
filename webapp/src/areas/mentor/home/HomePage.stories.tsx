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
import { StandingSummaryBox } from "@/areas/reviews/vocabulary/StandingSummaryBox";
import { Section } from "@/components/patterns/page/Section";
import { NoWorkspace } from "@/components/patterns/status/NoWorkspace";
import { count, text } from "@/components/practice-vocabulary/feedback-text";
import { getGroupVisual } from "@/components/practice-vocabulary/group-visuals";
import { PracticeFeedbackDisclosure } from "@/components/practice-vocabulary/PracticeFeedbackDisclosure";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";

import { withStandardPage } from "@/stories/decorators";

import { GoalSummary, HomePage, HomeComparison } from "./HomePage";

const save = fn();
const openResult = fn();
const { orbit, nightwatch } = story.workspaces;

function Cards({ many, collapsed = false }: { many: boolean; collapsed?: boolean }) {
	const [open, setOpen] = useState<string | undefined>(
		collapsed ? undefined : orbitPersonalFeedback[0]?.id,
	);
	return (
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
										`Resolves after ${count(card.cleanNeeded, "review that meets the practice", "reviews that meet the practice")} in a row.`,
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
	);
}

const goal = <GoalSummary words={story.goal} workspaceName={orbit.name} onEdit={fn()} />;

function Steps() {
	const [done, setDone] = useState(false);
	return (
		<div className="flex items-start justify-between gap-3 rounded-lg border p-3 text-sm">
			<div className="min-w-0 space-y-1">
				<p className="font-medium">{story.plan.nextStep}</p>
				<p className="text-muted-foreground">
					{done ? "Done" : dateText(story.plan.due)} ·{" "}
					<InlineLink href="#plan">{story.plan.name}</InlineLink> · {orbit.name}
				</p>
				<p className="text-muted-foreground">Person to ask: {story.people.theo.name}</p>
			</div>
			<Button variant="outline" size="sm" onClick={() => setDone(!done)}>
				{done ? "Undo" : "Mark done"}
			</Button>
		</div>
	);
}

const results = orbitPersonalResults
	.filter(
		(result) =>
			result.practice.slug === story.feedback.verify.practice.slug &&
			result.markedIncorrectAt == null,
	)
	.map(({ id, review, recordedAt, practice, outcome, problem }) => ({
		id,
		reviewId: review.id,
		item: review.item,
		recordedAt: new Date(recordedAt),
		practiceName: practice.name,
		outcome,
		summary: problem?.summary,
	}));
function Progress({ quiet = false }: { quiet?: boolean }) {
	return (
		<Section title={quiet ? "Your recent work" : "Your progress"}>
			<HomeComparison
				workspace={orbit.name}
				results={results}
				history={
					<InlineLink href="#history" tone="action" size="sm">
						Practice history
					</InlineLink>
				}
				onOpen={(result) => {
					openResult(result.id);
				}}
			/>
			{quiet && <p className="text-sm">No open feedback.</p>}
			{orbitPersonalLatestReview?.completedAt != null && (
				<p className="text-sm">
					Last review{" "}
					<InlineLink href="#review" tone="action">
						{orbitPersonalLatestReview.item.label},{" "}
						{dateText(orbitPersonalLatestReview.completedAt)}
					</InlineLink>
				</p>
			)}
			<StandingSummaryBox
				layout="fill"
				label={orbit.name}
				counts={{ DEVELOPING: 1, MIXED: 1, STRENGTH: 2 }}
			>
				<InlineLink href="#practices" tone="action" size="sm">
					All practices <ArrowRight className="size-3.5" aria-hidden />
				</InlineLink>
			</StandingSummaryBox>
		</Section>
	);
}

const meta = preview.meta({
	component: HomePage,
	decorators: [withStandardPage],
	parameters: { layout: "fullscreen" },
	tags: ["page"],
	args: {
		feedback: <Cards many />,
		steps: <Steps />,
		goal,
		ask: (
			<Button variant="outline" size="sm">
				Ask in {orbit.name}
			</Button>
		),
		feedbackLink: (
			<InlineLink href="#feedback" tone="action" size="sm">
				All feedback <ArrowRight className="size-3.5" aria-hidden />
			</InlineLink>
		),
		plansLink: (
			<InlineLink href="#plans" tone="action" size="sm">
				All plans <ArrowRight className="size-3.5" aria-hidden />
			</InlineLink>
		),
		progress: <Progress />,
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
	},
	play: async ({ canvas }) => {
		await expect(canvas.getByRole("button", { name: "About feedback cards" })).toBeVisible();
	},
});

export const FirstDay = meta.story({
	args: {
		progress: undefined,
		feedback: undefined,
		ask: undefined,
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
		steps: undefined,
		goal: <GoalSummary onEdit={fn()} />,
	},
});

export const NothingNew = meta.story({
	args: {
		feedback: undefined,
		steps: undefined,
		progress: <Progress quiet />,
		ask: (
			<div className="flex flex-wrap items-center gap-2">
				<span className="text-sm text-muted-foreground">
					What should I keep doing in my next change?
				</span>
				<Button variant="outline" size="sm">
					Ask Hephaestus
				</Button>
			</div>
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("heading", { level: 2 })[0]).toHaveTextContent(
			"Your recent work",
		);
		await expect(canvas.getByText("No open feedback.")).toBeVisible();
	},
});

export const DueSoon = meta.story({
	args: { plansFirst: true, feedback: <Cards many collapsed /> },
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("button", { name: "Mark done" }));
		await userEvent.click(canvas.getByRole("button", { name: "Undo" }));
		await expect(canvas.getByRole("button", { name: "Mark done" })).toBeVisible();
	},
});

export const Teacher = meta.story({
	args: {
		feedback: undefined,
		progress: undefined,
		plansFirst: true,
		goal: <GoalSummary onEdit={fn()} />,
		steps: (
			<div className="space-y-2 text-sm">
				<div className="rounded-lg border p-3">
					<InlineLink href="#release" tone="action">
						{story.plan.name} · {count(orbitPlanAudience.length, "person", "people")} · You are the
						person to ask <ArrowRight className="size-3.5" aria-hidden />
					</InlineLink>
				</div>
				<InlineLink href="#connection">Check connections in {nightwatch.name}</InlineLink>
			</div>
		),
	},
});

export const WithoutWorkspace = meta.story({
	args: {
		progress: undefined,
		plansLink: undefined,
		feedbackLink: undefined,
		ask: undefined,
		feedback: undefined,
		steps: undefined,
		goal: <GoalSummary onEdit={fn()} />,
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
		progress: undefined,
		goal: undefined,
		ask: undefined,
		feedback: <Skeleton className="h-28 w-full" />,
		steps: <Skeleton className="h-16 w-full" />,
	},
});
