import { cn } from "cn";
import { RepeatIcon, ScanSearchIcon, SplitIcon, ThumbsUpIcon, WrenchIcon } from "lucide-react";
import { useId, type ComponentProps, type ReactElement, type ReactNode } from "react";

import { stepName, type WorkflowNode } from "@/areas/reviews/admin/workflows/workflow-graph";
import { ShareBar } from "@/components/patterns/metrics/ShareBar";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { Badge } from "@/components/ui/badge";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { InlineLink } from "@/components/ui/inline-link";
import { formatNumber } from "@/lib/numbers";

import { STEP_STATE_DEFS } from "@/areas/reviews/live-review/live-review-defs";
import {
	checkSteps,
	criteriaOf,
	expectedOfText,
	measuredText,
	subjectCount,
	subjectWord,
	type Criterion,
	type CriterionFacts,
	type CriterionOption,
	type PictureFinding,
	type PictureWorkflow,
	type ReadFacts,
	type ReviewFacts,
	type SubjectKind,
} from "./picture";
import { ANSWER_FORM_DEFS, EVALUATOR_DEFS, NO_READING_FILLS, READING_DEFS } from "./picture-defs";

type Level = 2 | 3 | 4 | 5;
const BELOW: Record<Level, Level> = { 2: 3, 3: 4, 4: 5, 5: 5 };
function Heading({ level, ...props }: { level: Level } & ComponentProps<"h2">) {
	const Tag = `h${level}` as const;
	return <Tag {...props} />;
}

export interface WorkflowPictureProps {
	/** One Workflow on its own page, or each Workflow of one Review. */
	workflows: readonly PictureWorkflow[];
	/** The facts of one Review. Absent: the picture before a run. */
	review?: ReviewFacts;
	/** The level of the four titles. A Workflow name and a question take the next two levels. */
	level?: 2 | 3;
	workflowLink?: (workflow: PictureWorkflow) => ReactElement | undefined;
	/** Where a question leads: the Checks of this Review for its criterion. */
	criterionLink?: (criterion: Criterion) => ReactElement | undefined;
	findingLink?: (finding: PictureFinding) => ReactElement | undefined;
}

/**
 * How a Workflow checks work, in four steps: when it starts, what it reads, what it asks, and what it
 * records as a Finding. With `review`, the same picture holds the facts of one Review.
 *
 * **Use it** on the page of a Workflow and on a Review. Pass each Workflow of the Review.
 * **Not for** the time and cost of a run: use `WorkflowRuns`. Not for one answer: open its Check.
 *
 * The picture is an ordered list, so a keyboard, a screen reader and a phone read it in its order.
 * On a wide page the four steps stand side by side.
 */
export function WorkflowPicture({
	workflows,
	review,
	level = 2,
	workflowLink,
	criterionLink,
	findingLink,
}: WorkflowPictureProps) {
	const many = workflows.length > 1;
	const reads = new Map<string, PictureWorkflow["reads"][number]>();
	for (const read of workflows.flatMap((workflow) => workflow.reads)) {
		const known = reads.get(read.key);
		reads.set(read.key, known ? { ...known, required: known.required || read.required } : read);
	}
	const criteria = workflows.flatMap((workflow) => workflow.criteria);
	const sub = BELOW[level];
	return (
		<div className="@container">
			<ol
				aria-label={review ? "What this review did" : "How this workflow checks work"}
				className="grid gap-x-6 gap-y-8 @5xl:grid-cols-[minmax(0,11rem)_minmax(0,14rem)_minmax(0,1fr)_minmax(0,15rem)]"
			>
				<Stage n={1} title="When" level={level}>
					{review?.started !== undefined && <p className="text-sm">{review.started}</p>}
					{workflows.map((workflow) => (
						<div key={workflow.key} className="space-y-1 text-sm">
							{many && <p className="font-medium">{workflow.name}</p>}
							<ul className={cn("space-y-1", review && "text-muted-foreground")}>
								{workflow.when.map((sentence) => (
									<li key={sentence}>{sentence}</li>
								))}
							</ul>
						</div>
					))}
				</Stage>
				<Stage n={2} title="Reads" level={level}>
					<ul className="space-y-2">
						{[...reads.values()].map((read) => (
							<li key={read.key} className="space-y-1 rounded-lg border bg-card p-3 text-sm">
								<p className="font-medium">{read.name}</p>
								<ReadLines required={read.required} facts={review?.reads[read.key]} />
							</li>
						))}
					</ul>
				</Stage>
				<Stage n={3} title="Checks" level={level}>
					{workflows.map((workflow) => (
						<div key={workflow.key} className="space-y-3">
							{many && (
								<Heading level={sub} className="text-sm font-semibold">
									<InlineLink tone="inherit" render={workflowLink?.(workflow)}>
										{workflow.name}
									</InlineLink>
									{workflow.version !== undefined && (
										<span className="font-normal text-muted-foreground">
											{" "}
											· Version {formatNumber(workflow.version)}
										</span>
									)}
								</Heading>
							)}
							<Steps
								workflow={workflow}
								nodes={checkSteps(workflow.steps)}
								review={review}
								level={many ? BELOW[sub] : sub}
								criterionLink={criterionLink}
							/>
						</div>
					))}
				</Stage>
				<Stage n={4} title="Findings" level={level}>
					{review?.findings === undefined ? (
						<FindingRules criteria={criteria} waiting={review !== undefined} />
					) : (
						<Findings findings={review.findings} findingLink={findingLink} />
					)}
				</Stage>
			</ol>
		</div>
	);
}

function Stage({
	n,
	title,
	level,
	children,
}: {
	n: number;
	title: string;
	level: Level;
	children: ReactNode;
}) {
	const id = useId();
	return (
		<li className="min-w-0">
			<section aria-labelledby={id} className="space-y-3">
				<Heading
					level={level}
					id={id}
					className="flex items-center gap-2 text-sm font-semibold text-muted-foreground"
				>
					<span
						aria-hidden
						className="inline-flex size-5 items-center justify-center rounded-full bg-muted text-xs tabular-nums"
					>
						{n}
					</span>
					{title}
				</Heading>
				{children}
			</section>
		</li>
	);
}

function Reasons({ items }: { items: readonly { label: string; text: string }[] }) {
	return items.map((item) => (
		<p key={`${item.label}-${item.text}`}>
			{item.label}: {item.text}
		</p>
	));
}
const counted = (count: number | undefined, verb: string) =>
	count === undefined ? `Some ${verb}` : `${formatNumber(count)} ${verb}`;

function ReadLines({ required, facts }: { required: boolean; facts?: ReadFacts }) {
	const need = required ? "Required" : "Optional";
	if (!facts) {
		return <p className="text-xs text-muted-foreground">{need}</p>;
	}
	const { found, read } = facts;
	return (
		<div className="space-y-1 text-xs text-muted-foreground">
			{facts.state !== "finished" && (
				<StatusBadge def={definitionFor(STEP_STATE_DEFS, facts.state)} size="xs" />
			)}
			{read !== undefined && (
				<p className="text-foreground">
					{found === undefined
						? `${formatNumber(read)} read`
						: `${formatNumber(read)} of ${formatNumber(found)} read`}
					{facts.state === "running" && " so far"}
				</p>
			)}
			<Reasons
				items={facts.notRead.map(({ count, reason }) => ({
					label: facts.state === "failed" ? "Not read" : counted(count, "not read"),
					text: reason,
				}))}
			/>
			<p>{need}</p>
		</div>
	);
}

function Steps({
	workflow,
	nodes,
	review,
	level,
	criterionLink,
}: {
	workflow: PictureWorkflow;
	nodes: readonly WorkflowNode[];
	review?: ReviewFacts;
	level: Level;
	criterionLink?: WorkflowPictureProps["criterionLink"];
}) {
	const inner = { workflow, review, level, criterionLink };
	return (
		<ol className="space-y-3">
			{nodes.map((node) =>
				node.kind === "check" ? (
					<li key={node.id}>
						<CheckStep node={node} {...inner} />
					</li>
				) : (
					<li key={`${node.kind}-${node.line}`} className="space-y-3 border-s-2 border-border ps-3">
						<p className="flex items-center gap-1.5 text-xs font-medium text-muted-foreground">
							{node.kind === "loop" ? (
								<RepeatIcon aria-hidden className="size-3.5" />
							) : (
								<SplitIcon aria-hidden className="size-3.5" />
							)}
							{stepName(node)}
						</p>
						<Steps nodes={node.body} {...inner} />
						{node.otherwise && (
							<>
								<p className="text-xs font-medium text-muted-foreground">Otherwise</p>
								<Steps nodes={node.otherwise} {...inner} />
							</>
						)}
					</li>
				),
			)}
		</ol>
	);
}

function CheckStep({
	workflow,
	node,
	review,
	level,
	criterionLink,
}: {
	workflow: PictureWorkflow;
	node: WorkflowNode;
	review?: ReviewFacts;
	level: Level;
	criterionLink?: WorkflowPictureProps["criterionLink"];
}) {
	return (
		<div className="rounded-lg border bg-card">
			<div className="flex flex-wrap items-center gap-x-2 gap-y-1 border-b px-3 py-2">
				<p className="me-auto text-sm font-medium">{node.label}</p>
				{node.secondLook === true && (
					<Badge variant="outline">
						<ScanSearchIcon aria-hidden />
						Second look
					</Badge>
				)}
				{node.by !== undefined && <StatusBadge def={definitionFor(EVALUATOR_DEFS, node.by)} />}
			</div>
			{node.secondLook === true && !review && (
				<p className="border-b px-3 py-2 text-xs text-muted-foreground">
					Second look: one more call tries to refute each answer that reads as needs work.
				</p>
			)}
			<ul className="divide-y">
				{criteriaOf(workflow, node).map((criterion) => (
					<li key={criterion.key} className="space-y-3 p-3">
						<Heading level={level} className="text-sm font-medium text-balance">
							<InlineLink tone="inherit" render={criterionLink?.(criterion)}>
								{criterion.question}
							</InlineLink>
						</Heading>
						{review && (
							<Facts criterion={criterion} facts={review.criteria[criterion.key] ?? QUEUED} />
						)}
						{review ? (
							<Collapsible>
								<CollapsibleSummary>How it is asked</CollapsibleSummary>
								<CollapsibleContent>
									<Asked criterion={criterion} />
								</CollapsibleContent>
							</Collapsible>
						) : (
							<Asked criterion={criterion} />
						)}
					</li>
				))}
			</ul>
		</div>
	);
}
const QUEUED = { state: "queued" } satisfies CriterionFacts;

/** The kinds of subject that are the piece of work itself, so a Review has one of them. */
const WHOLE: ReadonlySet<SubjectKind> = new Set(["PULL_REQUEST", "ISSUE", "DOCUMENT", "DESIGN"]);

function basisText(basis: Criterion["basis"]) {
	if (basis.kind === "WORK") {
		return "A requirement of the work itself, such as a condition that its issue sets.";
	}
	return basis.kind === "PRACTICE" ? (
		<>
			The practice “{basis.name}”: {basis.text}
		</>
	) : (
		<>
			“{basis.text}” · {basis.source}
		</>
	);
}

/** What a Check asks and how it can be answered: the part of the picture that needs no run. */
function Asked({ criterion }: { criterion: Criterion }) {
	const form = definitionFor(ANSWER_FORM_DEFS, criterion.form, undefined);
	return (
		<DescriptionList variant="compact" size="sm">
			<DescriptionListRow label="About">
				{WHOLE.has(criterion.subject)
					? `The ${subjectWord(criterion.subject, 1)}`
					: `Each ${subjectWord(criterion.subject, 1)}`}
			</DescriptionListRow>
			<DescriptionListRow label="Applies when">
				{criterion.appliesWhen ?? "Always"}
			</DescriptionListRow>
			<DescriptionListRow label="Expected of">{expectedOfText(criterion)}</DescriptionListRow>
			<DescriptionListRow label="Basis">{basisText(criterion.basis)}</DescriptionListRow>
			<DescriptionListRow label="Answer">
				{form && (
					<span className="inline-flex items-center gap-1 font-medium text-foreground">
						<form.icon aria-hidden className="size-3.5" />
						{form.label}
					</span>
				)}
				{criterion.form === "MEASUREMENT" ? (
					<p>
						In {criterion.unit}. {criterion.method}
					</p>
				) : (
					<ul className="mt-1 space-y-1">
						{criterion.options.map((option) => (
							<li key={option.key}>
								<Option option={option} />
							</li>
						))}
					</ul>
				)}
			</DescriptionListRow>
		</DescriptionList>
	);
}

function Option({ option }: { option: CriterionOption }) {
	const reading = option.readsAs && definitionFor(READING_DEFS, option.readsAs, undefined);
	return (
		<>
			<span className="font-medium text-foreground">{option.label}</span>: {option.anchor}
			{reading && (
				<span className="ms-1 inline-flex items-center gap-1 whitespace-nowrap">
					<reading.icon aria-hidden className={cn("size-3", reading.tone)} />
					{reading.label}
				</span>
			)}
		</>
	);
}

/** One fill for each option: the reading gives the colour, and the place among its reading the strength. */
function optionParts(
	options: readonly CriterionOption[],
	answers: Readonly<Record<string, number>>,
) {
	const seen = new Map<string, number>();
	return options.map((option) => {
		const reading = option.readsAs ?? "NONE";
		const place = seen.get(reading) ?? 0;
		seen.set(reading, place + 1);
		const def = option.readsAs && definitionFor(READING_DEFS, option.readsAs, undefined);
		const fills = def?.fills ?? NO_READING_FILLS;
		return {
			key: option.key,
			label: option.label,
			value: answers[option.key] ?? 0,
			fill: fills[Math.min(place, fills.length - 1)] ?? "bg-muted-foreground",
			icon: def && <def.icon aria-hidden className={cn("size-3 shrink-0", def.tone)} />,
		};
	});
}

function Facts({ criterion, facts }: { criterion: Criterion; facts: CriterionFacts }) {
	if (facts.state === "queued" || facts.state === "skipped" || facts.state === "failed") {
		return (
			<div className="space-y-1 text-xs text-muted-foreground">
				<StatusBadge def={definitionFor(STEP_STATE_DEFS, facts.state)} size="xs" />
				{facts.state === "skipped" && <p>{facts.decision}</p>}
				{facts.state === "failed" && (
					<p>{facts.failure} This says nothing about the reviewed work.</p>
				)}
			</div>
		);
	}
	const { found, eligible, examined, answers, measured } = facts;
	const kind = criterion.subject;
	const none = found !== undefined && found - eligible;
	return (
		<div className="space-y-2 text-xs text-muted-foreground">
			{facts.state === "running" && (
				<StatusBadge def={definitionFor(STEP_STATE_DEFS, "running")} size="xs" />
			)}
			{criterion.form === "MEASUREMENT"
				? measured !== undefined && <MeasuredFigure values={measured} criterion={criterion} />
				: answers !== undefined &&
					examined > 0 &&
					(examined === 1 && WHOLE.has(kind) ? (
						<OneAnswer options={criterion.options} answers={answers} />
					) : (
						<ShareBar
							label={`Answers to “${criterion.question}”`}
							parts={optionParts(criterion.options, answers)}
						/>
					))}
			<div className="space-y-1">
				<p>
					{found === undefined
						? `The list of ${subjectWord(kind, 2)} could not be read to its end. ${formatNumber(examined)} checked`
						: [
								`${subjectCount(kind, found)} found`,
								none !== false && none > 0 && `${formatNumber(none)} do not apply`,
								`${formatNumber(examined)} of ${formatNumber(eligible)} checked`,
							]
								.filter(Boolean)
								.join(" · ")}
					{facts.state === "running" && " so far"}
				</p>
				<Reasons
					items={facts.notChecked.map(({ count, reason }) => ({
						label: counted(count, "not checked"),
						text: reason,
					}))}
				/>
				<Reasons
					items={facts.inconclusive.map(({ count, missing }) => ({
						label: counted(count, "without an answer"),
						text: missing,
					}))}
				/>
			</div>
		</div>
	);
}

/** The answer about the piece of work itself, in words: one answer needs no bar. */
function OneAnswer({
	options,
	answers,
}: {
	options: readonly CriterionOption[];
	answers: Readonly<Record<string, number>>;
}) {
	const option = options.find(({ key }) => (answers[key] ?? 0) > 0);
	const reading = option?.readsAs && definitionFor(READING_DEFS, option.readsAs, undefined);
	return (
		option && (
			<p className="flex items-center gap-1.5 text-sm font-semibold text-foreground">
				{reading && <reading.icon aria-hidden className={cn("size-4", reading.tone)} />}
				{option.label}
			</p>
		)
	);
}

function MeasuredFigure({
	values,
	criterion,
}: {
	values: readonly { value: number; of?: number }[];
	criterion: Extract<Criterion, { form: "MEASUREMENT" }>;
}) {
	const [only] = values;
	if (only === undefined) {
		return null;
	}
	if (values.length === 1) {
		return (
			<p className="text-lg font-semibold text-foreground tabular-nums">
				{measuredText(only, criterion.unit)}
			</p>
		);
	}
	const numbers = values.map((item) => item.value);
	return (
		<p className="text-sm font-medium text-foreground tabular-nums">
			{formatNumber(Math.min(...numbers))} to {formatNumber(Math.max(...numbers))} {criterion.unit}
			<span className="font-normal text-muted-foreground">
				{" "}
				· {subjectCount(criterion.subject, values.length)} measured
			</span>
		</p>
	);
}

function FindingRules({ criteria, waiting }: { criteria: readonly Criterion[]; waiting: boolean }) {
	const readings = new Set(
		criteria.flatMap((criterion) =>
			criterion.form === "MEASUREMENT" ? [] : criterion.options.map((option) => option.readsAs),
		),
	);
	return (
		<div className="space-y-2 text-sm">
			{waiting && <p>No run has reported yet.</p>}
			<ul className="space-y-2 text-muted-foreground">
				{readings.has("NEEDS_WORK") && (
					<li>
						Each answer that reads as needs work comes with a Finding that names its evidence.
					</li>
				)}
				{readings.has("STRENGTH") && (
					<li>An answer that reads as a strength can come with a Finding.</li>
				)}
				<li>A run can also report a Finding that explains no answer.</li>
			</ul>
		</div>
	);
}

const FINDING_KINDS = {
	STRENGTH: { label: "Strength", icon: ThumbsUpIcon, tone: "text-success" },
	PROBLEM: { label: "Problem", icon: WrenchIcon, tone: "text-warning" },
} as const;

function Findings({
	findings,
	findingLink,
}: {
	findings: readonly PictureFinding[];
	findingLink?: WorkflowPictureProps["findingLink"];
}) {
	if (findings.length === 0) {
		return <p className="text-sm text-muted-foreground">This review recorded no Finding.</p>;
	}
	return (
		<ul className="space-y-2">
			{findings.map((finding) => {
				const kind = definitionFor(FINDING_KINDS, finding.kind, undefined);
				return (
					<li key={finding.id} className="space-y-1 rounded-lg border bg-card p-3 text-sm">
						{kind && (
							<p className="flex items-center gap-1 text-xs text-muted-foreground">
								<kind.icon aria-hidden className={cn("size-3.5", kind.tone)} />
								{kind.label}
							</p>
						)}
						<p className="font-medium">
							<InlineLink tone="inherit" render={findingLink?.(finding)}>
								{finding.statement}
							</InlineLink>
						</p>
						<p className="text-xs text-muted-foreground">
							{finding.explains === 0 && "Explains no answer"}
							{finding.explains === 1 && "Explains 1 answer"}
							{finding.explains > 1 && `Explains ${formatNumber(finding.explains)} answers`}
						</p>
					</li>
				);
			})}
		</ul>
	);
}
