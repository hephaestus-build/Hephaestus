import { FlaskConical, Clock, MessageSquare, SearchCheck } from "lucide-react";
import { useState } from "react";
import { ResultEvidence } from "@/areas/reviews/admin/practice-reviews/ResultEvidence";
import { reviewedWorkIcon } from "@/components/icons/reviewed-work-icon";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { Button } from "@/components/ui/button";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { SegmentedControl, SegmentedControlItem } from "@/components/ui/segmented-control";
import { formatNumber } from "@/lib/numbers";
import { Jump, useJourney, reviewQuote, type Page, type Visit } from "./journey";
import { stageTime } from "./overview/review-flow";
import { examples } from "./review-examples";
import { ReviewCaseFacts } from "./ReviewCaseFacts";
import { MENTORING_RUN_STATUS } from "./run-status";

const status = {
	...MENTORING_RUN_STATUS,
	HELD: { label: "Held", icon: Clock, badgeVariant: "warning", description: "Waiting for budget." },
} as const;
interface Run {
	example?: (typeof examples)[number];
	id?: string;
	page: Page;
	kind: "Review" | "Mentoring" | "Test";
	name: string;
	state: keyof typeof status;
	time: string;
	usage?: string;
	cost?: string;
	reason?: string;
}
const waiting: Run = {
	page: "Review run",
	kind: "Review",
	name: "PR 42 · Retry failed imports",
	state: "QUEUED",
	time: "8 min waiting",
	reason: "No reason recorded.",
};
const review: Run = {
	...waiting,
	state: "COMPLETED",
	time: "12 min waiting · 2 min running",
	usage: "2 calls · 3,412 tokens",
	cost: "$0.014 confirmed · 1 call has no price",
	reason: undefined,
};
const mentor: Run = {
	page: "Mentor turn",
	kind: "Mentoring",
	name: "Feedback on PR 42",
	state: "COMPLETED",
	time: "3 s waiting · 18 s running",
	usage: "1 call · 1,283 tokens",
	cost: "$0.006",
};
const live: Run[] = [
	...examples.map((example): Run => ({
		page: "Review run",
		id: example.item.id,
		example,
		kind: "Review",
		name: `${example.item.label} · ${example.item.title}`,
		state: "RUNNING",
		time: `${stageTime(example.seconds)} running`,
	})),
	{
		page: "Active turn",
		kind: "Mentoring",
		name: "Private message",
		state: "RUNNING",
		time: "34 s running",
		usage: "1 call · 1,467 tokens",
		cost: "$0.005",
	},
	{
		page: "Active test",
		kind: "Test",
		name: "Saved case 9",
		state: "RUNNING",
		time: "1 min 21 s running",
	},
	{
		page: "Held",
		kind: "Mentoring",
		name: "Private message",
		state: "HELD",
		time: "16 min on hold",
		reason: "Atlas used its budget for shared models.",
	},
];
const cancelledTest: Run = {
	page: "Active test",
	kind: "Test",
	name: "Saved case 9",
	state: "CANCELLED",
	time: "1 min 21 s running",
	reason: "You cancelled the test.",
};
const past: Run[] = [
	...examples.map((example): Run => ({
		page: "Review run",
		id: `${example.item.id}-previous`,
		example,
		kind: "Review",
		name: `${example.item.label} · ${example.item.title}`,
		state: "COMPLETED",
		...example.previous,
		time: `Earlier revision · ${example.previous.time}`,
	})),
	{
		page: "Private turn",
		kind: "Mentoring",
		name: "Private message",
		state: "COMPLETED",
		time: "7 s waiting · 38 s running",
		usage: "1 call · 3,552 tokens",
		cost: "Price unavailable",
	},
	{
		page: "Test run",
		kind: "Test",
		name: "Saved case 7",
		state: "FAILED",
		time: "12 s waiting · 4 min running",
		reason: "The test exceeded its time limit on the second attempt.",
		usage: "2 calls · 4,820 tokens",
		cost: "$0.021",
	},
	{
		page: "Cancelled",
		kind: "Review",
		name: "PR 37 · Restore drafts",
		state: "CANCELLED",
		time: "2 min waiting",
		reason: "The author closed the pull request.",
	},
];
const icons = { Review: SearchCheck, Mentoring: MessageSquare, Test: FlaskConical };
export function RunList({ page }: { page: Page }) {
	const { backLink, finished, outcome, testCancelled, production } = useJourney();
	const filtered = page === "Waiting" || page === "Running";
	const [filter, setFilter] = useState(filtered ? "Review" : "All");
	const [state, setState] = useState(filtered ? page : undefined);
	const history = page === "History";
	const delivery = page === "Delivery actions";
	const [snapshot] = useState(finished && page !== "Waiting");
	const pending = live.filter((row) => !testCancelled || row.page !== "Active test");
	const queue = snapshot ? pending : [waiting, ...pending];
	const pastRuns = finished ? [mentor, review, ...past] : past;
	const completed = testCancelled ? [cancelledTest, ...pastRuns] : pastRuns;
	const checked = snapshot ? "Checked at 09:14 UTC" : "Checked at 09:08 UTC · Oldest wait 8 min";
	const launched: Run = {
		page: "Production review",
		kind: "Review",
		name: "PR 48 · Prevent duplicate imports",
		time: "2 min running",
		state: "COMPLETED",
		cost: "$0.014",
	};
	const recorded = production === undefined ? completed : [launched, ...completed];
	const rows = (history ? recorded : queue).filter(
		(run) =>
			(filter === "All" || filter === run.kind) &&
			(state === undefined || run.state === (state === "Waiting" ? "QUEUED" : "RUNNING")),
	);
	return (
		<PageLayout width="focused">
			<PageHeader
				title="Runs"
				back={backLink}
				tabs={
					<nav aria-label="Run views" className="flex flex-wrap gap-5 border-b text-sm">
						{(["Runs", "History", "Delivery actions"] as const).map((tab) => (
							<span
								className={
									tab === (filtered ? "Runs" : page)
										? "border-b-2 border-primary pb-2 font-semibold"
										: "pb-2"
								}
								key={tab}
							>
								<Jump to={tab}>{tab === "Runs" ? "Queue" : tab}</Jump>
							</span>
						))}
					</nav>
				}
			/>
			{delivery ? (
				<Section
					title="Delivery actions"
					description="Sends have their own receipts. They don’t count as runs."
				>
					{!finished && <p>No delivery actions yet.</p>}
					{finished && outcome === "Withheld" && (
						<p className="text-sm">
							No send for PR 42. <Jump to="Delivery">See why the Mentor withheld feedback</Jump>
						</p>
					)}{" "}
					{finished && outcome !== "Withheld" && (
						<div className="flex flex-wrap justify-between gap-2 text-sm">
							<Jump to="Delivery">GitHub comment · PR 42</Jump>
							{outcome}
						</div>
					)}
				</Section>
			) : (
				<>
					<div className="flex flex-wrap items-center gap-3">
						<SegmentedControl
							aria-label="Operation"
							value={filter}
							onValueChange={(value) => {
								if (value !== null) {
									setFilter(value);
								}
							}}
						>
							{["All", "Review", "Mentoring", "Test"].map((kind) => (
								<SegmentedControlItem value={kind} key={kind}>
									{kind === "Test" ? "Tests" : kind}
								</SegmentedControlItem>
							))}
						</SegmentedControl>
						{state && (
							<Button variant="outline" size="sm" onClick={() => setState(undefined)}>
								{state} ×
							</Button>
						)}
					</div>
					<Section
						title={`${history ? "History" : "Queue"} · ${formatNumber(rows.length)}`}
						description={history ? "Recent attempts in Atlas" : checked}
					>
						{!history && !snapshot && finished && (
							<p className="text-sm">
								PR 42 finished. <Jump to="History">Open History</Jump>
							</p>
						)}
						{rows.length === 0 && <p>No runs match this filter.</p>}
						<ul className="divide-y text-sm">
							{rows.map((run) => {
								const Icon = run.example
									? reviewedWorkIcon(run.example.item.kind, run.example.item.provider)
									: icons[run.kind];
								return (
									<li
										key={run.id ?? run.page}
										className="flex flex-wrap items-start justify-between gap-2 py-4"
									>
										<div className="flex min-w-0 items-start gap-3">
											<Icon aria-hidden className="mt-1 size-4 shrink-0 text-muted-foreground" />
											<div className="space-y-1">
												<Jump
													to={run.page}
													selection={run.page === "Production review" ? production : run.id}
												>
													{run.kind} · {run.name}
												</Jump>
												<p className="text-xs text-muted-foreground">
													{run.time}
													{run.cost !== undefined && ` · ${run.cost}`}
												</p>
											</div>
										</div>
										<StatusBadge def={status[run.state]} />
									</li>
								);
							})}
						</ul>
					</Section>
				</>
			)}
		</PageLayout>
	);
}
export function RunDetail({ page, selection }: Visit) {
	const { backLink, finished, finish, go, outcome, testCancelled } = useJourney();
	const current = finished ? review : waiting;
	const run =
		page === "Review run" && selection === undefined
			? current
			: [...(testCancelled ? [cancelledTest] : []), ...live, ...past, mentor].find(
					(row) => row.page === page && row.id === selection,
				);
	if (!run) {
		return null;
	}
	const source = run.example
		? `${run.example.workflow} · ${run.example.item.label}`
		: "GitHub · atlas/imports";
	const description =
		run.kind === "Test" ? "Test only · No live feedback or standing changes." : source;
	const privateTurn = run.kind === "Mentoring" && page !== "Mentor turn";
	return (
		<PageLayout width="reading">
			<PageHeader
				title={`${run.kind} · ${run.name}`}
				status={<StatusBadge def={status[run.state]} />}
				back={backLink}
				description={
					privateTurn ? "Private conversation · Only usage and timing are visible." : description
				}
			/>
			<DescriptionList>
				{run === current && (
					<DescriptionListRow label="Times">
						{run === waiting
							? "Queued at 09:00 · Checked at 09:08 UTC"
							: "Queued at 09:00 · Started at 09:12 · Finished at 09:14 UTC"}
					</DescriptionListRow>
				)}
				<DescriptionListRow label="Duration">{run.time}</DescriptionListRow>
				{run.reason !== undefined && (
					<DescriptionListRow label="Reason">{run.reason}</DescriptionListRow>
				)}
				{run.usage !== undefined && (
					<>
						<DescriptionListRow label="Model">
							{run.kind === "Mentoring" ? "Spruce Mini" : "Spruce"}
						</DescriptionListRow>
						<DescriptionListRow label="Usage">{run.usage}</DescriptionListRow>
						<DescriptionListRow label="Cost">{run.cost}</DescriptionListRow>
					</>
				)}
				{run.kind === "Review" && (
					<DescriptionListRow label="Workflow">
						{run.example ? (
							<Jump to="Workflow version" selection={run.example.item.id}>
								{run.example.workflow} v1
							</Jump>
						) : (
							<Jump to="Source" selection="3">
								Pull request review v3
							</Jump>
						)}
					</DescriptionListRow>
				)}
			</DescriptionList>
			{run === waiting && (
				<div>
					<Button onClick={finish}>Refresh run</Button>
				</div>
			)}
			{run === review && (
				<div className="flex flex-wrap items-center gap-4">
					<Button onClick={() => go("Saved results")}>Saved results</Button>
					<Jump to="Save as test case">Save as test case</Jump>
				</div>
			)}
			{run === mentor && (
				<Section title="Evidence and delivery">
					<DescriptionList>
						<DescriptionListRow label="Received">
							<Jump to="Saved results">R7 · Name the risk</Jump>
						</DescriptionListRow>
						<DescriptionListRow label="Cited">Feedback F2 cites R7.</DescriptionListRow>
						<DescriptionListRow label="Delivery">GitHub comment · {outcome}</DescriptionListRow>
					</DescriptionList>
					<div>
						<Button onClick={() => go("Delivery")}>Inspect delivery</Button>
					</div>
				</Section>
			)}
			{page === "Test run" && (
				<Jump to="Attempt" selection="7">
					Open comparison for case 7
				</Jump>
			)}
			{page === "Active test" && (
				<Jump to="Attempt" selection="9">
					Inspect test
				</Jump>
			)}
			{page === "Held" && <Jump to="AI models">Usage and budget</Jump>}
		</PageLayout>
	);
}
export function Results({ page, selection }: Visit) {
	const { backLink, admin, outcome, go } = useJourney();
	const [retried, setRetried] = useState(false);
	const [disagree, setDisagree] = useState(false);
	const own = page === "Review result";
	const example = examples.find(({ item }) => item.id === selection);
	if (own && example) {
		return (
			<PageLayout width="reading">
				<PageHeader
					title={example.item.title}
					description={`${example.item.label} · Earlier revision`}
					back={backLink}
				/>
				<Section title={example.practices[0]}>
					<p>{example.result}</p>
					{admin && (
						<Jump to="Review run" selection={`${example.item.id}-previous`}>
							Open review run
						</Jump>
					)}
				</Section>
			</PageLayout>
		);
	}
	if (page === "Failure details") {
		return (
			<PageLayout width="reading">
				<PageHeader title="Explain the change" back={backLink} />
				<Section title="Step 2 · Read the diff">
					The source stopped responding. The review saved no result for this practice.
				</Section>
			</PageLayout>
		);
	}
	if (page === "Delivery") {
		return (
			<PageLayout width="reading">
				<PageHeader title="Delivery" back={backLink} description="F2 · GitHub comment on PR 42" />
				<Section title={outcome}>
					{outcome === "Sent" && (
						<>
							<p>GitHub confirmed the comment at 09:15 UTC.</p>
							<DescriptionList>
								<DescriptionListRow label="Receipt">
									atlas/imports · PR 42 · Comment 108
								</DescriptionListRow>
								<DescriptionListRow label="Posted copy">
									Could two attempts import the same row twice?
								</DescriptionListRow>
							</DescriptionList>
						</>
					)}
					{outcome === "Withheld" && (
						<p>
							Atlas allows feedback only on request. Nobody requested a comment. No send was
							attempted.
						</p>
					)}
					{outcome === "Failed" && (
						<>
							<p>GitHub refused the comment. The app needs permission to write on pull requests.</p>
							{retried ? (
								<p>Retry queued · Attempt 2</p>
							) : (
								<div className="flex flex-wrap gap-3">
									<Button variant="outline" onClick={() => go("Integrations")}>
										Check permissions
									</Button>
									<Button onClick={() => setRetried(true)}>Retry delivery</Button>
								</div>
							)}
						</>
					)}
				</Section>
				<div className="flex flex-wrap gap-4 text-sm">
					<Jump to="Saved results">Saved results</Jump>
					<Jump to="Delivery actions">Delivery actions</Jump>
				</div>
			</PageLayout>
		);
	}
	return (
		<PageLayout width="reading">
			<PageHeader
				title={own ? "PR 38 · Document the release decision" : "Saved results"}
				back={backLink}
				description={
					own
						? "Review · Atlas"
						: "PR 42 · Retry failed imports · Revision b · Pull request review v3"
				}
			/>
			<Section
				title={own ? "Explain the change" : "Name the risk"}
				actions={<StatusBadge def={own ? OUTCOME_DEFS.MET : OUTCOME_DEFS.NOT_MET} />}
			>
				<p>
					{own
						? "The update names the decision."
						: "The description leaves out what happens if two attempts import the same row."}
				</p>
				<ResultEvidence
					citations={[
						{
							sourceKind: "scm.pull-request.core",
							quote: own ? "We decided to release on Friday." : reviewQuote,
							sourcePath: null,
							path: "Pull request description",
							startLine: null,
							endLine: null,
							side: null,
							commit: null,
							verification: null,
						},
					]}
				/>
				{own ? (
					<div className="flex items-center gap-4">
						<Jump to="Guide">Read the guide</Jump>
						<Button variant="outline" onClick={() => setDisagree(!disagree)}>
							{disagree ? "Undo disagreement" : "Disagree privately"}
						</Button>
					</div>
				) : (
					<>
						<ReviewCaseFacts
							facts={{
								model: "Spruce",
								agents: { asked: 1, failed: 0 },
								notCaptured: [],
								read: [{ source: "scm.pull-request.diff", of: 3, read: 3 }],
							}}
						/>
						<div>
							<Button onClick={() => go("Mentor turn")}>See what the Mentor used</Button>
							<div className="mt-3">
								<Jump to="Save as test case">Save as test case</Jump>
							</div>
						</div>
					</>
				)}
			</Section>
			{!own && (
				<Section title="Explain the change">
					<p>The check failed. No result was saved.</p>
					<Jump to="Failure details">Open failed step</Jump>
				</Section>
			)}
		</PageLayout>
	);
}
