import {
	History,
	ChevronDown,
	ChevronRight,
	CircleCheck,
	Footprints,
	FileText,
	GitPullRequest,
	Building2,
} from "lucide-react";
import { useState } from "react";
import { expect, screen } from "storybook/test";
import preview from "#.storybook/preview";
import {
	orbitPersonalFeedback,
	orbitPersonalResults,
	seminarCourse,
	story,
} from "#screenshot-story";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { text } from "@/components/practice-vocabulary/feedback-text";
import { getGroupVisual } from "@/components/practice-vocabulary/group-visuals";
import {
	PracticeFeedbackCard,
	type PracticeFeedbackCardEntry,
} from "@/components/practice-vocabulary/PracticeFeedbackCard";
import { InlineLink } from "@/components/ui/inline-link";
import {
	Select,
	SelectTrigger,
	SelectValue,
	SelectContent,
	requireSelection,
} from "@/components/ui/select";
import { formatShortDay } from "@/lib/dates";
import { withStandardPage } from "@/stories/decorators";

const { orbit, seminar, nightwatch } = story.workspaces;
const workspaces = [orbit, seminar, nightwatch];
const scopes = [
	{ label: "All workspaces", value: "all" },
	...workspaces.map((w) => ({ label: w.name, value: w.slug })),
];

function feedbackFor(id: string) {
	const row = orbitPersonalFeedback.find((r) => r.id === id);
	if (!row) {
		throw new Error("Missing Orbit Labs example");
	}
	return row;
}
const tests = feedbackFor(story.feedback.tests.id);
const verify = feedbackFor(story.feedback.verify.id);
type Feedback = typeof tests;

function cardFor(f: Feedback, quiet: boolean): PracticeFeedbackCardEntry {
	const { practice } = f;
	return {
		feedbackId: f.id,
		practiceName: practice.name,
		practiceSlug: practice.slug,
		group: {
			...practice.group,
			icon: getGroupVisual(practice.group.icon, practice.group.color).Icon,
		},
		headline: f.headline,
		body: f.body,
		nextStep: f.nextStep,
		preparedAt: new Date(f.preparedAt),
		timestamp: new Date(f.preparedAt),
		state: f.isNew && !quiet ? "new" : "open",
		condition: [text("Resolves after three reviews that meet the practice in a row.")],
		cleanNeeded: f.cleanNeeded,
		reviewedWork: f.evidence.map(({ item, recordedAt, resultId }) => ({
			ref: item,
			date: new Date(recordedAt),
			observationId: resultId,
			outcome: "NOT_MET",
		})),
		cleanWork: f.cleanWork.map(({ item, recordedAt, resultId }) => ({
			ref: item,
			date: new Date(recordedAt),
			observationId: resultId,
		})),
	};
}

function FeedbackDetails({ feedback, quiet = false }: { feedback: Feedback; quiet?: boolean }) {
	const [open, setOpen] = useState(false);
	const [discuss, setDiscuss] = useState(false);
	const [answer, setAnswer] = useState<string>();
	const [example, setExample] = useState<string>();
	const result = orbitPersonalResults.find((row) => row.id === example);
	return (
		<div className="space-y-3">
			<InlineLink size="sm" tone="action" aria-expanded={open} onClick={() => setOpen(!open)}>
				{open ? (
					<ChevronDown className="size-4" aria-hidden />
				) : (
					<ChevronRight className="size-4" aria-hidden />
				)}
				{open ? "Hide feedback" : "View feedback"}
			</InlineLink>
			{open && (
				<>
					<PracticeFeedbackCard
						card={cardFor(feedback, quiet)}
						resolution={answer}
						onResolve={(value) => setAnswer(value === answer ? undefined : value)}
						onDisagree={() => setAnswer(answer === "DISAGREE" ? undefined : "DISAGREE")}
						onOpenObservation={(work) => setExample(work.observationId)}
						why={
							<InlineLink size="sm" onClick={() => setExample(feedback.evidence[0]?.resultId)}>
								Why?
							</InlineLink>
						}
						discuss={
							<InlineLink size="sm" aria-expanded={discuss} onClick={() => setDiscuss(!discuss)}>
								Discuss
							</InlineLink>
						}
					/>
					{discuss && (
						<div className="space-y-2 rounded-lg border p-4 text-sm">
							<p className="font-medium">Ask Hephaestus · {orbit.name}</p>
							<p>
								{feedback.id === verify.id
									? "How could I make the steps in #226 easier to follow?"
									: "How can I test cache expiry in #226 without waiting for a real timeout?"}
							</p>
							<p className="text-xs text-muted-foreground">Example draft · No message sent</p>
						</div>
					)}
					{result && (
						<div className="space-y-1 rounded-lg border p-4 text-sm" role="status">
							<p className="font-medium">
								{result.review.item.label} · {result.review.item.title}
							</p>
							<p>{result.summary}</p>
						</div>
					)}
				</>
			)}
		</div>
	);
}
function Work({ number, title, day }: { number?: string; title?: string; day: string }) {
	const Icon = number === undefined ? FileText : GitPullRequest;
	return (
		<div className="flex items-start gap-2 text-sm">
			<Icon aria-hidden className="mt-0.5 size-4 shrink-0 text-muted-foreground" />
			<span className="min-w-0 font-medium">
				{number} {title}
			</span>
			<span className="ms-auto shrink-0 text-xs text-muted-foreground">{day}</span>
		</div>
	);
}

const historyRows = orbitPersonalResults.filter(
	(row) =>
		row.practice.slug === verify.practice.slug &&
		row.markedIncorrectAt === null &&
		(row.outcome === "MET" || row.outcome === "NOT_MET"),
);
function Changed({ quiet }: { quiet: boolean }) {
	const [history, setHistory] = useState(false);
	const later = verify.cleanWork[0];
	const earlier = verify.evidence[0];
	if (!later || !earlier) {
		return null;
	}
	const result = historyRows.find((r) => r.id === later.resultId);
	if (result?.summary === undefined) {
		return null;
	}
	return (
		<div className="space-y-3">
			<h3 className="font-semibold">You gave reviewers a way to check the cache expiry</h3>
			<div className="space-y-1">
				<Work
					number={earlier.item.label}
					title={earlier.item.title}
					day={formatShortDay(new Date(earlier.recordedAt))}
				/>
				<p className="ps-6 text-muted-foreground">{verify.body}</p>
			</div>
			<div className="space-y-1">
				<Work
					number={later.item.label}
					title={later.item.title}
					day={formatShortDay(new Date(later.recordedAt))}
				/>
				<p className="ps-6">{result.summary}</p>
			</div>
			<div className="flex flex-wrap items-start justify-between gap-3">
				<FeedbackDetails feedback={verify} quiet={quiet} />
				<InlineLink
					size="sm"
					tone="action"
					aria-expanded={history}
					onClick={() => setHistory(!history)}
				>
					<History className="size-4" aria-hidden />
					{history ? "Hide practice history" : "Practice history"}
				</InlineLink>
			</div>
			{history && (
				<div className="space-y-3 border-t pt-3">
					<p className="text-muted-foreground">{orbit.name} · Practice profile</p>
					<h4 className="font-semibold">{verify.practice.name}</h4>
					{historyRows.map((row) => (
						<div key={row.id} className="space-y-1">
							<Work
								title={row.review.item.title}
								number={row.review.item.label}
								day={formatShortDay(new Date(row.recordedAt))}
							/>
							<p className="ps-6 text-muted-foreground">
								{row.outcome === "MET" ? "Met" : "Not met"}
								{row.summary !== undefined && ` · ${row.summary}`}
							</p>
						</div>
					))}
				</div>
			)}
		</div>
	);
}

function Scope({ name }: { name: string }) {
	return (
		<span className="inline-flex items-center gap-1.5 text-xs font-medium text-muted-foreground">
			<Building2 aria-hidden className="size-3.5" />
			{name}
		</span>
	);
}
function Current({ multiple }: { multiple: boolean }) {
	return (
		<Section title="What to work on">
			<div className="divide-y rounded-xl border text-sm">
				<article className="space-y-3 p-4">
					<div className="flex flex-wrap items-center justify-between gap-2">
						<h3 className="font-semibold">{tests.practice.name}</h3>
						{multiple && <Scope name={orbit.name} />}
					</div>
					<p>
						The retry in {story.work.retries.label} and the cache expiry in {story.work.cache.label}{" "}
						both lack a test.
					</p>
					<div className="flex items-start gap-2 rounded-lg bg-warning/5 p-3">
						<Footprints aria-hidden className="mt-0.5 size-4 shrink-0 text-warning" />
						<p>{tests.nextStep}</p>
					</div>
					<FeedbackDetails feedback={tests} />
				</article>
				{multiple && <Seminar multiple />}
			</div>
		</Section>
	);
}
const doc = seminarCourse.work.find((row) => row.person.id === story.people.alex.id);
function Seminar({ multiple }: { multiple: boolean }) {
	const [expanded, setExpanded] = useState(false);
	return (
		<article className="space-y-2 p-4">
			<div className="flex flex-wrap items-center justify-between gap-2">
				<h3 className="font-semibold">Compare the two archives</h3>
				{multiple && <Scope name={seminar.name} />}
			</div>
			<p>
				Do both archives cover the same years? The review couldn’t find the dates for the second
				archive.
			</p>
			<InlineLink
				size="sm"
				tone="action"
				aria-expanded={expanded}
				onClick={() => setExpanded(!expanded)}
			>
				{expanded ? (
					<ChevronDown className="size-4" aria-hidden />
				) : (
					<ChevronRight className="size-4" aria-hidden />
				)}
				{expanded ? "Hide review" : "View review"}
			</InlineLink>
			{expanded && (
				<div className="space-y-2 border-t pt-3">
					<Work title={doc?.item.title ?? ""} day="16 Oct" />
					<p>Give the first and last year for each archive.</p>
					<p className="text-muted-foreground">
						Hephaestus couldn’t determine whether this work met the practice.
					</p>
				</div>
			)}
		</article>
	);
}
function Topics({
	single = false,
	quiet = false,
	first = false,
}: {
	single?: boolean;
	quiet?: boolean;
	first?: boolean;
}) {
	const [scope, setScope] = useState<string>(single ? orbit.slug : "all");
	const multiple = scope === "all";
	const orbitVisible = !first && (multiple || scope === orbit.slug);
	const [sample, setSample] = useState(false);
	return (
		<PageLayout width="reading">
			<PageHeader
				title="Home"
				actions={
					single ? undefined : (
						<Select value={scope} items={scopes} onValueChange={requireSelection<string>(setScope)}>
							<SelectTrigger aria-label="Show work from" size="sm">
								<SelectValue />
							</SelectTrigger>
							<SelectContent aria-label="Workspaces" />
						</Select>
					)
				}
			/>
			{first && (
				<Section title="Before your first review">
					<div className="space-y-3 rounded-xl border p-4 text-sm">
						<h3 className="font-semibold">How will someone check your change?</h3>
						<p>
							In your next pull request, tell the reviewer what to try and what they should see.
						</p>
						<InlineLink
							size="sm"
							tone="action"
							aria-expanded={sample}
							onClick={() => setSample(!sample)}
						>
							{sample ? "Hide example" : "See an example"}
						</InlineLink>
						{sample && (
							<p className="border-s-2 ps-3">
								“Open the alerts list and go to page two. You should see the next ten alerts, with
								none repeated from page one.”
							</p>
						)}
					</div>
				</Section>
			)}
			{!quiet && orbitVisible && <Current multiple={multiple} />}
			{!quiet && scope === seminar.slug && (
				<Section title="What to work on">
					<div className="rounded-xl border text-sm">
						<Seminar multiple={false} />
					</div>
				</Section>
			)}
			{orbitVisible && (
				<Section title="What changed">
					<article className="space-y-3 rounded-xl border p-4 text-sm">
						<div className="flex flex-wrap items-center justify-between gap-2">
							<span className="inline-flex items-center gap-1.5 text-xs font-medium text-success">
								<CircleCheck aria-hidden className="size-4" />
								Met on later work
							</span>
							{multiple && <Scope name={orbit.name} />}
						</div>
						<Changed quiet={quiet} />
					</article>
				</Section>
			)}
			{scope === nightwatch.slug && (
				<p className="text-sm text-muted-foreground">
					No new or open feedback in {nightwatch.name}.
				</p>
			)}
		</PageLayout>
	);
}
const meta = preview.meta({
	component: Topics,
	decorators: [withStandardPage],
	parameters: { layout: "fullscreen" },
	tags: ["page"],
});
export const AcrossWorkspaces = meta.story({});
export const OneWorkspace = meta.story({ args: { single: true } });
export const FirstDay = meta.story({ args: { single: true, first: true } });
export const QuietDay = meta.story({ args: { single: true, quiet: true } });
export const FollowUp = meta.story({
	play: async ({ canvas, userEvent }) => {
		await userEvent.click(canvas.getByRole("combobox", { name: "Show work from" }));
		await userEvent.click(await screen.findByRole("option", { name: orbit.name }));
		await expect(canvas.queryByText("Compare the two archives")).toBeNull();
		const changed = canvas.getByRole("region", { name: "What changed" });
		const button = canvas
			.getAllByRole("button", { name: "View feedback" })
			.find((b) => changed.contains(b));
		if (!button) {
			throw new Error("Missing original feedback");
		}
		await userEvent.click(button);
		await expect(await canvas.findByText(verify.headline)).toBeVisible();
	},
});
