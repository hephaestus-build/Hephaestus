import { ArrowRight } from "lucide-react";
import { useState } from "react";
import { expect, fn } from "storybook/test";
import preview from "#.storybook/preview";

import {
	orbitPersonalFeedback,
	orbitPersonalLatestReview,
	orbitPersonalResults,
	orbitPlanAudience,
	seminarCourse,
	story,
} from "#screenshot-story";
import { dateText } from "@/areas/mentor/plans/own-plan";
import { GetStartedList } from "@/areas/workspaces/onboarding/GetStarted";
import { Section } from "@/components/patterns/page/Section";
import { NoWorkspace } from "@/components/patterns/status/NoWorkspace";
import { count, text } from "@/components/practice-vocabulary/feedback-text";
import { getGroupVisual } from "@/components/practice-vocabulary/group-visuals";
import { PracticeFeedbackDisclosure } from "@/components/practice-vocabulary/PracticeFeedbackDisclosure";
import { Button } from "@/components/ui/button";
import { InlineLink } from "@/components/ui/inline-link";
import { Skeleton } from "@/components/ui/skeleton";
import { itemName } from "@/lib/item-kinds";

import { withStandardPage } from "@/stories/decorators";

import {
	GoalSummary,
	HomePage,
	HomeComparison,
	HomeStandings,
	ContactDetails,
	RecentResults,
} from "./HomePage";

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
		<div className="flex items-start justify-between gap-3 rounded-lg border p-4 text-sm">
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
	.map(({ id, review, recordedAt, practice, outcome, summary }) => ({
		id,
		reviewId: review.id,
		item: review.item,
		recordedAt: new Date(recordedAt),
		practiceName: practice.name,
		outcome,
		summary,
	}));
function Progress({
	quiet = false,
	many = false,
	allWell = false,
}: {
	quiet?: boolean;
	many?: boolean;
	allWell?: boolean;
}) {
	return (
		<>
			<HomeComparison
				workspace={orbit.name}
				results={results}
				history={
					<InlineLink href="#history" tone="action" size="sm">
						Practice history <ArrowRight className="size-3.5" aria-hidden />
					</InlineLink>
				}
				onOpen={(result) => {
					openResult(result.id);
				}}
			/>
			{quiet && <p className="text-sm">No new or open feedback</p>}
			<HomeStandings
				footer={
					orbitPersonalLatestReview?.completedAt != null && (
						<p className="w-full border-t pt-3 text-sm text-muted-foreground">
							Last review{" "}
							<InlineLink href="#review" tone="action">
								{itemName(orbitPersonalLatestReview.item)} {orbitPersonalLatestReview.item.title} ·{" "}
								{dateText(orbitPersonalLatestReview.completedAt)}
							</InlineLink>
						</p>
					)
				}
				label={orbit.name}
				rows={[
					...(many || allWell
						? [
								{
									name: "Exercise the failure path",
									slug: "exercise-the-failure-path",
									standing: "STRENGTH" as const,
								},
								{
									name: "Name the expected behavior",
									slug: "name-the-expected-behavior",
									standing: "STRENGTH" as const,
								},
							]
						: []),
					{ ...story.feedback.tests.practice, standing: allWell ? "STRENGTH" : "DEVELOPING" },
					{ ...story.feedback.verify.practice, standing: allWell ? "STRENGTH" : "MIXED" },
					{ ...story.waitingUpdate, standing: "STRENGTH" },
					{
						name: "Keep the change reviewable",
						slug: "keep-the-change-reviewable",
						standing: "STRENGTH",
					},
				]}
				link={(slug) => <a href={`#${slug}`} />}
				all={
					<InlineLink href="#practices" tone="action" size="sm">
						All practices <ArrowRight className="size-3.5" aria-hidden />
					</InlineLink>
				}
			/>
		</>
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
	args: {
		ask: (
			<div className="flex flex-wrap gap-2">
				<Button variant="outline" size="sm">
					Ask in {orbit.name}
				</Button>
				<Button variant="outline" size="sm">
					Ask in {seminarCourse.name}
				</Button>
			</div>
		),
		steps: (
			<>
				<Steps />
				<div className="rounded-lg border p-4 text-sm">
					<p className="font-medium">Check the dates for both archives</p>
					<p className="text-muted-foreground">
						28 October 2026 · <InlineLink href="#seminar">Research methods</InlineLink> ·{" "}
						{seminarCourse.name}
					</p>
				</div>
			</>
		),
		progress: (
			<>
				<Progress />
				<HomeStandings
					label={nightwatch.name}
					rows={[{ ...story.waitingUpdate, standing: "MIXED" }]}
					link={(slug) => <a href={`#night-${slug}`} />}
					all={
						<InlineLink href="#night" size="sm" tone="action">
							All practices <ArrowRight className="size-3.5" aria-hidden />
						</InlineLink>
					}
				/>
			</>
		),
	},
});
export const ManyPractices = meta.story({
	args: { feedback: undefined, progress: <Progress many />, steps: undefined },
	play: async ({ canvas }) => {
		const practices = canvas.getByRole("list", { name: "Practices on Home" });
		await expect(practices.children).toHaveLength(5);
		await expect(practices.children[0]).toHaveTextContent("Needs attention");
		await expect(practices.children[1]).toHaveTextContent("Mixed feedback");
		await expect(practices.children[2]).toHaveTextContent("Going well");
	},
});
export const GoingWell = meta.story({
	args: { feedback: undefined, progress: <Progress allWell />, steps: undefined },
	play: async ({ canvas }) => {
		await expect(
			canvas
				.getAllByRole("link")
				.some((link) => link.textContent === "Include tests with the change"),
		).toBe(true);
		await expect(canvas.getAllByText("Going well", { exact: true })).toHaveLength(6);
	},
});

export const OpenAnotherCard = meta.story({
	play: async ({ canvas, userEvent }) => {
		await expect(canvas.getByRole("heading", { name: "Home" })).toBeVisible();
		await expect(canvas.getByText("Next step", { exact: true })).toBeVisible();
		await expect(canvas.getByText("New", { exact: true })).toBeVisible();
		await expect(
			canvas.getByRole("heading", { name: "State how to verify the change" }),
		).toBeVisible();
		await expect(canvas.getByRole("button", { name: "I fixed this" })).toBeVisible();
		await expect(canvas.getByText(/The description says the query/u)).toBeVisible();
		await expect(canvas.getByText(/The description asks the reviewer/u)).toBeVisible();
		await userEvent.click(canvas.getByRole("button", { name: /pull request #226/iu }));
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
		feedback: (
			<p className="text-sm">No feedback yet. Feedback from reviews of your work appears here.</p>
		),
		ask: undefined,
		firstSteps: (
			<Section title="First steps">
				<div className="flex flex-wrap items-baseline gap-3 text-sm">
					<span>1 of 3 done</span>
					<InlineLink href="#connect" tone="action">
						Next · Connect your GitHub account
					</InlineLink>
				</div>
				<GetStartedList
					state={{
						status: "ready",
						setup: [
							{
								id: "ai",
								title: "Choose where Hephaestus can use AI",
								status: "done",
								summary: "You chose reviews on your work.",
							},
							{
								id: "connect",
								title: "Connect your GitHub account",
								status: "to-do",
								summary: "Hephaestus can then find the work you wrote.",
								action: <Button size="sm">Connect GitHub</Button>,
							},
							{
								id: "review",
								title: "Open a pull request",
								status: "cannot-start",
								summary: "Your first review will show which practices you met.",
							},
						],
						next: {
							rowId: "connect",
							about: "Connect your GitHub account",
							render: <a href="#connect" />,
						},
						learn: [
							{
								id: "example",
								title: "See an example",
								summary: "Read a review and the work behind it.",
								render: <a href="#example" />,
							},
						],
					}}
				/>
			</Section>
		),
		steps: undefined,
		goal: <GoalSummary onEdit={fn()} />,
	},
	play: async ({ canvas }) => {
		await expect(
			canvas.getByText("No feedback yet. Feedback from reviews of your work appears here."),
		).toBeVisible();
		await expect(canvas.getByText("What do you want to get better at?")).toBeVisible();
		await expect(canvas.getByRole("button", { name: "Set a goal" })).toBeVisible();
	},
});

export const NothingNew = meta.story({
	args: {
		feedback: undefined,
		steps: undefined,
		progress: <Progress quiet />,
		ask: (
			<div className="flex max-w-sm flex-col items-end gap-1">
				<Button variant="outline" size="sm">
					Ask Hephaestus
				</Button>
				<span className="text-xs text-muted-foreground">
					What should I keep doing in my next change?
				</span>
			</div>
		),
	},
	play: async ({ canvas }) => {
		await expect(canvas.getAllByRole("heading", { level: 2 })[0]).toHaveTextContent(
			"Your progress",
		);
		await expect(canvas.getByText("No new or open feedback")).toBeVisible();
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
		reviews: (
			<Section title={`Recent review results · ${orbit.name}`}>
				<RecentResults
					link={(id) => <a href={`#${id}`} />}
					rows={orbitPersonalResults
						.filter((row) => row.markedIncorrectAt === null)
						.slice(0, 3)
						.map((row) => ({
							...row,
							recordedAt: new Date(row.recordedAt),
							item: row.review.item,
							practiceName: row.practice.name,
						}))}
				/>
			</Section>
		),
		firstSteps: (
			<div role="status" className="rounded-lg border border-warning/40 bg-warning/5 p-3 text-sm">
				<InlineLink href="#connection" tone="action">
					Check GitHub in {nightwatch.name} <ArrowRight className="size-3.5" aria-hidden />
				</InlineLink>
			</div>
		),
		feedback: undefined,
		progress: undefined,
		plansFirst: true,
		goal: <GoalSummary onEdit={fn()} />,
		steps: (
			<div className="space-y-2 text-sm">
				<div className="rounded-lg border p-4">
					<InlineLink href="#release" tone="action">
						{story.plan.name} · {count(orbitPlanAudience.length, "person", "people")} · You are the
						person to ask <ArrowRight className="size-3.5" aria-hidden />
					</InlineLink>
					<ContactDetails
						names={orbitPlanAudience.map((person) => person.name)}
						dates={[{ name: story.plan.nextStep, date: story.plan.due }]}
					/>
				</div>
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
					<span>
						Hephaestus could not load some feedback or plan details for {nightwatch.name}.
					</span>
					<Button
						aria-label={`Reload feedback and plans for ${nightwatch.name}`}
						variant="outline"
						size="sm"
					>
						Reload feedback and plans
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

const ownDocuments = seminarCourse.reviews.filter((row) => row.person.id === story.people.alex.id);
const seminarResults = seminarCourse.observations.flatMap((result) => {
	const review = ownDocuments.find((entry) => entry.id === result.reviewId);
	return review &&
		result.practice.slug === seminarCourse.practices[0]?.slug &&
		result.markedIncorrectAt === null
		? [
				{
					id: result.id,
					reviewId: review.id,
					item: review.item,
					outcome: result.outcome,
					practiceName: result.practice.name,
					recordedAt: new Date(result.recordedAt),
					summary: result.summary,
				},
			]
		: [];
});
export const Seminar = meta.story({
	args: {
		feedback: undefined,
		steps: undefined,
		ask: (
			<Button variant="outline" size="sm">
				Ask Hephaestus
			</Button>
		),
		progress: (
			<HomeComparison
				evidence={(row) =>
					row.outcome === "COULD_NOT_DETERMINE" ? (
						<>
							<p>
								Did both archives cover the same years? The dates for the second archive are
								missing.
							</p>
							<p>Give the first and last year for each archive.</p>
						</>
					) : (
						<p>{row.summary}</p>
					)
				}
				workspace={seminarCourse.name}
				results={seminarResults}
				history={
					<InlineLink href="#history" tone="action" size="sm">
						Practice history <ArrowRight className="size-3.5" aria-hidden />
					</InlineLink>
				}
				onOpen={fn()}
			/>
		),
		goal: (
			<GoalSummary
				words="Explain why I chose these two archives"
				workspaceName={seminarCourse.name}
				onEdit={fn()}
			/>
		),
	},
});
