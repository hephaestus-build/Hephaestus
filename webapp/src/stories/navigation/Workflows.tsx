import { type ReactNode, useRef, useState } from "react";
import type { SavedCase, ResultOutcome } from "@/api/types.gen";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { Section } from "@/components/patterns/page/Section";
import { OUTCOME_DEFS } from "@/components/practice-vocabulary/outcome-defs";
import { Button } from "@/components/ui/button";
import { Checkbox } from "@/components/ui/checkbox";
import { Collapsible, CollapsibleContent, CollapsibleSummary } from "@/components/ui/collapsible";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { daysAfter, daysBefore, minutesBefore } from "@/stories/story-clock";
import type { Comparison, VersionTest } from "./calibration";
import { SavedWork } from "./CalibrationWork";
import { Jump, practices, reviewQuote, useJourney, type Visit } from "./journey";
import { PracticeTestMatrix } from "./PracticeTestMatrix";
import { examples } from "./review-examples";
import { WorkspacePracticeFiles } from "./WorkspacePracticeFiles";
import { WorkspaceSavedCases } from "./WorkspaceSavedCases";

const original = `export default async function review(work, practice) {
  const change = await work.description()
  return practice.check(change)
}`;
const candidate = original.replace("work.description()", "work.descriptionAndDiff()");
const initialCases: SavedCase[] = ["PR 40", "PR 41"].map((itemId, index) => ({
	itemId,
	itemVersion: index === 0 ? "a" : "b",
	caseRef: String(index + 7),
	capturedAt: daysBefore(2),
	expiresAt: daysAfter(12),
	limitations: [],
	note: index === 0 ? "The retry can create duplicates." : "The update names the risk.",
}));
export function useWorkflow() {
	const nextCase = useRef(10);
	const [cases, setCases] = useState(initialCases);
	const [expected, setExpected] = useState<Record<string, ResultOutcome | undefined>>({
		"7": "NOT_MET",
		"8": "MET",
	});
	const [production, setProduction] = useState<string>();
	const [active, setActive] = useState<string[]>([]);
	const [draft, setDraft] = useState<string>();
	const [tested, setTested] = useState<string[]>([]);
	const [selected, setSelected] = useState(practices.slice(0, 2));
	return {
		cases,
		setCases,
		nextCase,
		active,
		setActive,
		production,
		setProduction,
		expected,
		setExpected,
		draft,
		setDraft,
		tested,
		setTested,
		selected,
		setSelected,
	};
}
type WorkflowState = ReturnType<typeof useWorkflow>;

function expectedLabel(outcome?: ResultOutcome) {
	return outcome === undefined ? "Not set" : OUTCOME_DEFS[outcome].label;
}
const quotes = new Map([
	["PR 42", reviewQuote],
	["PR 41", "A retry can duplicate an import."],
	["PR 40", "Retry a failed import."],
]);

function reportFor(saved: SavedCase, workflow: WorkflowState): Comparison {
	const risk = saved.caseRef === "8";
	const quote = quotes.get(saved.itemId);
	const version = (next: boolean): VersionTest => {
		if (quote === undefined) {
			return {
				title: next ? "v4 · Candidate" : "v3 · In use",
				name: "Name the risk",
				state: "blocked",
				reason: "This preview can only read the sample pull requests.",
			};
		}
		const met = !next || risk;
		const explanation = next
			? "The diff retries a write. The description doesn’t say it can run twice."
			: "The earlier check accepted a retry as a risk.";
		return {
			title: next ? "v4 · Candidate" : "v3 · In use",
			name: "Name the risk",
			state: "finished",
			reviewId: saved.caseRef + (next ? "-4" : "-3"),
			model: "Spruce",
			cost: next ? 0.03 : 0.02,
			elapsedSeconds: next ? 12 : 9,
			outcome: {
				outcome: met ? "MET" : "NOT_MET",
				summary: met
					? "The check accepted the description."
					: "The description leaves out the risk.",
				explanation: risk ? "It names the risk of a duplicate." : explanation,
				problems: [],
				citations: [
					{
						source: "Pull request",
						path: "Description",
						startLine: 1,
						endLine: 1,
						quote,
					},
				],
			},
			steps: (
				<Collapsible>
					<CollapsibleSummary>View steps</CollapsibleSummary>
					<CollapsibleContent>
						Read the description{next ? " and the diff" : ""}. Checked the risk. Saved the test
						result.
					</CollapsibleContent>
				</Collapsible>
			),
		};
	};
	return {
		saved,
		workTitle: saved.itemId,
		expected: workflow.expected[saved.caseRef],
		onExpect: (value) => workflow.setExpected({ ...workflow.expected, [saved.caseRef]: value }),
		tests: [version(false), version(true)],
	};
}

export function Workflows({
	visit,
	workflow,
	first,
}: {
	visit: Visit;
	workflow: WorkflowState;
	first: boolean;
}) {
	const { page, selection } = visit;
	const { backLink, admin, go, workflowName } = useJourney();
	const { active, tested, draft, setDraft } = workflow;

	const example = examples.find(({ item }) => item.id === selection);
	if (page === "Workflow version" && example) {
		return (
			<PageLayout width="reading">
				<PageHeader
					title={example.workflow}
					description={`${example.item.label} · v1`}
					back={backLink}
				/>
				<Section title="Active practices">
					<ul className="divide-y">
						{example.practices.map((practice) => (
							<li className="py-2" key={practice}>
								{practice}
							</li>
						))}
					</ul>
				</Section>
				<Section title="Recent run">
					<Jump to="Review run" selection={example.item.id}>
						{example.item.title}
					</Jump>
				</Section>
			</PageLayout>
		);
	}
	const versionTabs = (
		<nav aria-label="Pull request review" className="flex flex-wrap gap-4 border-b pb-3 text-sm">
			<Jump to="Workflow version">Definition</Jump>
			<Jump to="Versions">Versions</Jump>
			<Jump to="Tests">Tests</Jump>
			<Jump to="Used by">Used by</Jump>
		</nav>
	);
	const assignments = (
		<DescriptionList>
			{practices.map((practice) => (
				<DescriptionListRow key={practice} label={practice}>
					<span className="me-3">Active · v{active.includes(practice) ? 4 : 3}</span>
					<Jump to="Workflow version">Pull request review v4</Jump>
				</DescriptionListRow>
			))}
		</DescriptionList>
	);
	if (page === "Practices" || page === "Guide") {
		return (
			<PageLayout width="reading">
				<PageHeader
					title={page}
					back={backLink}
					actions={
						admin ? (
							<Button variant="outline" onClick={() => go("Practice setup")}>
								Practice setup
							</Button>
						) : undefined
					}
				/>
				{page === "Practices" ? (
					<>
						<Section title="Yours">
							{first ? (
								<p>No results yet.</p>
							) : (
								<>
									<p>In your last update you named the decision.</p>
									<Jump to="Review result">Open the review result</Jump>
								</>
							)}
						</Section>
						<Section title="Practice Set · Pull requests">
							<Jump to="Guide">Read the guide</Jump>
						</Section>
					</>
				) : (
					<Section title="Pull requests">
						<DescriptionList>
							{practices.map((practice, index) => (
								<DescriptionListRow key={practice} label={practice}>
									{
										[
											"Say what changed and why.",
											"Name a way the change could fail.",
											"Give steps and an expected result.",
										][index]
									}
								</DescriptionListRow>
							))}
						</DescriptionList>
					</Section>
				)}
			</PageLayout>
		);
	}
	if (page === "Practice setup" || page === "Used by") {
		return (
			<PageLayout width="focused">
				<PageHeader
					title={page}
					back={backLink}
					description="One workflow serves three practices. Each practice keeps its own instructions."
					tabs={page === "Used by" ? versionTabs : undefined}
				/>
				<Section title="Pull request review" description="v4 also reads the diff.">
					{assignments}
				</Section>
				<div className="flex flex-wrap items-center gap-4">
					<Button onClick={() => go("Workflow version")}>Open version 4</Button>
					<Jump to="Tests">Tests</Jump>
					{tested.length > 0 && <Jump to="Activate">Choose practices</Jump>}
					{active.length > 0 && <Jump to="Production runs">Runs · v4</Jump>}
				</div>
			</PageLayout>
		);
	}
	if (page === "Workflows") {
		return (
			<PageLayout width="focused">
				<PageHeader
					title={workflowName}
					back={backLink}
					tabs={
						<nav className="flex gap-4 border-b pb-3 text-sm">
							<strong>{workflowName}</strong>
							<Jump to="Saved cases">Saved cases</Jump>
						</nav>
					}
				/>
				<Section title="Pull request review" description={practices.join(" · ")}>
					<div className="flex flex-wrap gap-4 text-sm">
						<Jump to="Workflow version">Pull request review v4</Jump>
						<Jump to="Versions">Versions</Jump>
						<Jump to="Tests">Tests</Jump>
						<Jump to="Used by">Used by</Jump>
					</div>
				</Section>
				{examples.map(({ item, workflow: title, practices: checks }) => (
					<Section key={item.id} title={title} description={checks.join(" · ")}>
						<div className="text-sm">
							<Jump to="Workflow version" selection={item.id}>
								{title} v1
							</Jump>{" "}
							· {item.label}
						</div>
					</Section>
				))}
			</PageLayout>
		);
	}
	if (page === "Versions") {
		return (
			<PageLayout width="focused">
				<PageHeader title="Versions" back={backLink} tabs={versionTabs} />
				<Section title="Pull request review">
					<div className="flex flex-wrap gap-4">
						<Jump to="Workflow version">v4 · Description and diff</Jump>
						<Jump to="Source" selection="3">
							v3 · Description only
						</Jump>
					</div>
				</Section>
			</PageLayout>
		);
	}
	if (page === "Workflow version" || page === "Source") {
		return (
			<PageLayout width="focused">
				<PageHeader
					title={`Pull request review · v${selection ?? "4"}`}
					description={
						page === "Source"
							? "Source at execution"
							: "Shared by three practices · Practice instructions stay separate."
					}
					back={backLink}
					tabs={page === "Source" ? undefined : versionTabs}
					actions={
						page === "Source" ? undefined : <Button onClick={() => go("Tests")}>Open tests</Button>
					}
				/>
				<WorkspacePracticeFiles
					files={{ "workflow.ts": selection === "3" ? original : candidate }}
					onSave={
						page === "Source"
							? undefined
							: async (_, text) => {
									setDraft(text);
									return true;
								}
					}
				/>
				{page !== "Source" && draft !== undefined && (
					<Section title="Local draft" description="This draft leaves v4 and its tests unchanged.">
						<WorkspacePracticeFiles files={{ "workflow.ts": draft }} />
						<Button variant="outline" onClick={() => setDraft(undefined)}>
							Discard draft
						</Button>
					</Section>
				)}
				{page !== "Source" && <Jump to="Practice setup">Practice setup</Jump>}
			</PageLayout>
		);
	}
	if (page === "Activate") {
		return <Activation workflow={workflow} />;
	}
	if (page === "Production runs" || page === "Production review") {
		return (
			<PageLayout width="reading">
				<PageHeader
					title={page === "Production runs" ? "Runs" : "Review · PR 48"}
					back={backLink}
					description="History · Production · Pull request review v4"
				/>
				{page === "Production runs" ? (
					<Jump to="Production review" selection={workflow.production}>
						Review · PR 48 · Prevent duplicate imports
					</Jump>
				) : (
					<Section title="Completed" description={selection}>
						<p>2 min running · 3,250 tokens · $0.014</p>
						<Jump to="Source" selection="4">
							Open source at execution
						</Jump>
					</Section>
				)}
			</PageLayout>
		);
	}
	return <Tests visit={visit} workflow={workflow} tabs={versionTabs} />;
}

function Tests({
	visit,
	workflow,
	tabs,
}: {
	visit: Visit;
	workflow: WorkflowState;
	tabs: ReactNode;
}) {
	const { page, selection } = visit;
	const { backLink, go, workflowName, testCancelled: cancelled, cancelTest } = useJourney();
	const { cases, setCases, tested, setTested } = workflow;

	if (page === "Attempt") {
		const failed = selection === "7";
		const state = cancelled ? "Cancelled" : "Running";
		return (
			<PageLayout width="focused">
				<PageHeader
					title={`Case ${selection ?? ""} · ${failed ? "Failed" : state}`}
					description="Pull request review · v4 · Spruce"
					back={backLink}
					tabs={tabs}
				/>
				<Section title="Name the risk">
					{failed ? (
						<>
							<p>Attempt 2 timed out while reading the diff. No result was saved.</p>
							<p>4 min · 4,820 tokens · $0.021</p>
							{cases.some((item) => item.caseRef === "7") && (
								<Jump to="Test plan" selection="7">
									Repeat tests
								</Jump>
							)}
						</>
					) : (
						<>
							<p>
								{cancelled
									? "You cancelled this test. No result was saved."
									: "Reading the description and diff. No answer yet."}
							</p>
							{!cancelled && (
								<Button variant="outline" onClick={cancelTest}>
									Cancel test
								</Button>
							)}
						</>
					)}
					<Jump to="Tests">All tests</Jump>
				</Section>
			</PageLayout>
		);
	}
	const capture = page === "Save as test case";
	const selectedCases = cases.filter(
		(row) =>
			visit.records?.includes(row.caseRef) ??
			(selection === undefined || row.caseRef === selection),
	);
	const priced = selectedCases.filter((row) => quotes.has(row.itemId)).length;
	const action = (
		<Button disabled={selectedCases.length === 0} onClick={() => go("Test plan", selection)}>
			Compare v3 and v4
		</Button>
	);
	if (page === "Saved cases" || capture) {
		return (
			<PageLayout width="focused">
				<PageHeader
					title={page}
					back={backLink}
					tabs={
						<nav className="flex gap-4 border-b pb-3 text-sm">
							<Jump to="Workflows">{workflowName}</Jump>
							<strong>Saved cases</strong>
						</nav>
					}
				/>
				<Section title="Pull request review" actions={action}>
					<WorkspaceSavedCases
						versions={[
							{ title: "Version 3", practiceSlug: "risk", versionId: "3", name: "Name the risk" },
							{ title: "Version 4", practiceSlug: "risk", versionId: "4", name: "Name the risk" },
						]}
						expected={(id) => expectedLabel(workflow.expected[id])}
						cases={cases}
						work={
							capture
								? {
										itemId: "PR 42",
										versionId: "b",
										label: "PR 42 · Retry failed imports · Revision b",
									}
								: undefined
						}
						onSave={({ trial, note }, done) => {
							const caseRef = String(workflow.nextCase.current);
							workflow.nextCase.current += 1;
							setCases([
								{
									caseRef,
									itemId: trial.itemId ?? trial.itemUrl ?? "PR 42",
									itemVersion: "b",
									note,
									capturedAt: minutesBefore(1),
									expiresAt: daysAfter(14),
									limitations: [],
								},
								...cases,
							]);
							done(caseRef);
						}}
						onEditNote={(id, note, done) => {
							setCases(
								cases.map((row) =>
									row.caseRef === id ? { ...row, note, noteEditedAt: minutesBefore(0) } : row,
								),
							);
							done();
						}}
						onDelete={(id) => setCases(cases.filter((row) => row.caseRef !== id))}
						onPlan={(id) => go("Test plan", id)}
					/>
				</Section>
			</PageLayout>
		);
	}
	const plan = page === "Test plan";
	const compared = page === "Comparison";
	const heading = compared ? "Test results" : "Tests";
	return (
		<PageLayout width="focused">
			<PageHeader
				title={plan ? "Test plan" : heading}
				back={backLink}
				tabs={tabs}
				description="Pull request review · Tests use saved copies. They don’t post feedback or change standing."
			/>
			<Section
				title="Name the risk"
				description="Compare v3 and v4 on the same work."
				actions={!plan && !compared ? action : undefined}
			>
				{selectedCases.length === 0 && <p>No saved work available.</p>}{" "}
				{compared && selectedCases.length > 0 && (
					<>
						<div className="flex flex-wrap items-center gap-4">
							{priced > 0 && (
								<Button onClick={() => go("Activate")}>Choose practices to activate</Button>
							)}
							<Jump to="Test plan" selection={selection} records={visit.records}>
								Repeat tests
							</Jump>
						</div>
						{priced > 0 && (
							<p className="text-sm">
								Explain the change · Both versions returned Met on the sample work.
							</p>
						)}
						<PracticeTestMatrix
							reports={selectedCases.map((row) => reportFor(row, workflow))}
							totals={[
								{ cost: 0.02 * priced, seconds: 9 * priced },
								{ cost: 0.03 * priced, seconds: 12 * priced },
							]}
						/>
					</>
				)}
				{!compared && (
					<>
						<DescriptionList>
							{selectedCases.map((row) => (
								<DescriptionListRow key={row.caseRef} label={`Case ${row.caseRef} · ${row.itemId}`}>
									{plan && <SavedWork saved={row} limitations={row.limitations} inline />}
									<p>Expected · {expectedLabel(workflow.expected[row.caseRef])}</p>
									{!plan && (
										<Jump to="Test plan" selection={row.caseRef}>
											Plan this test
										</Jump>
									)}
								</DescriptionListRow>
							))}
						</DescriptionList>
						{plan && (
							<>
								<p>
									Both versions check Explain the change and Name the risk. Spruce reads the
									description in v3 and the description and diff in v4.
								</p>
								<p>
									Estimated cost · ${(0.05 * selectedCases.length).toFixed(2)} from the Atlas
									budget. Tests stop if the budget runs out.
								</p>
								<div>
									<Button
										disabled={selectedCases.length === 0}
										onClick={() => {
											const refs = selectedCases.map((row) => row.caseRef);
											if (priced > 0) {
												setTested(refs);
											}
											go("Comparison", selection, refs);
										}}
									>
										Start tests
									</Button>{" "}
									<Jump to="Saved cases">Change work</Jump>
								</div>
							</>
						)}
						<div className="flex flex-wrap gap-4 text-sm">
							{!plan && <Jump to="Saved cases">Saved cases</Jump>}
							{tested.length > 0 && (
								<Jump to="Comparison" records={tested}>
									Latest results
								</Jump>
							)}
							<Jump to="Test run">Case 7 · Failed attempt</Jump>
						</div>
					</>
				)}
			</Section>
		</PageLayout>
	);
}

function Activation({ workflow }: { workflow: WorkflowState }) {
	const { active, setActive, selected, setSelected } = workflow;
	const { backLink, go } = useJourney();
	const [mode, setMode] = useState<"apply" | "restore">("apply");
	const [saved, setSaved] = useState(false);
	const targets =
		mode === "restore" ? active : selected.filter((practice) => !active.includes(practice));
	return (
		<PageLayout width="reading">
			<PageHeader
				title="Practice setup"
				back={backLink}
				description="Pull request review · Practice instructions stay the same."
			/>
			<Section
				title="Activate for selected practices"
				description="New reviews use the selected version. Existing reviews keep their original version."
			>
				{practices.map((practice, index) => (
					<label className="flex items-start gap-3 border-b py-3 text-sm" key={practice}>
						<Checkbox
							checked={active.includes(practice) || targets.includes(practice)}
							disabled={mode === "restore" || active.includes(practice)}
							onCheckedChange={(checked) => {
								setSaved(false);
								setSelected(
									checked
										? [...selected, practice]
										: selected.filter((value) => value !== practice),
								);
							}}
						/>
						<span className="flex-1">
							{practice}
							<span className="block text-xs text-muted-foreground">
								{
									[
										"Met in both versions.",
										"See the change in the comparison.",
										"No test for this practice.",
									][index]
								}
							</span>
						</span>
						<span>
							v{active.includes(practice) ? 4 : 3}
							{targets.includes(practice) &&
								!saved &&
								(mode === "restore" || !active.includes(practice)) &&
								` → v${mode === "apply" ? 4 : 3}`}
						</span>
					</label>
				))}
				<div className="flex flex-wrap items-center gap-4">
					{!saved && (
						<Button
							disabled={targets.length === 0}
							onClick={() => {
								const assigned = [...active, ...targets];
								if (mode === "apply" && workflow.production === undefined) {
									workflow.setProduction(assigned.join(", "));
								}
								setActive(mode === "restore" ? [] : assigned);
								setSaved(true);
							}}
						>
							{mode === "restore" ? "Restore v3" : `Activate v4 for ${targets.length}`}
						</Button>
					)}
					{active.length > 0 && (
						<>
							<Button onClick={() => go("Production runs")}>View runs</Button>
							<Button
								variant="outline"
								onClick={() => {
									setSaved(false);
									setMode("restore");
								}}
							>
								Choose v3
							</Button>
						</>
					)}
					{saved && <Jump to="Practice setup">Review assignments</Jump>}
				</div>
			</Section>
		</PageLayout>
	);
}
