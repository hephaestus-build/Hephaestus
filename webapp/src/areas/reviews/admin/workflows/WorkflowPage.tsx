import { Suspense, useState, type ReactNode } from "react";
import { PageHeader } from "@/components/patterns/page/PageHeader";
import { PageLayout } from "@/components/patterns/page/PageLayout";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { OUTCOME_DEFS, type Outcome } from "@/components/practice-vocabulary/outcome-defs";
import { Button } from "@/components/ui/button";
import {
	Table,
	TableBody,
	TableCell,
	TableHead,
	TableHeader,
	TableRow,
} from "@/components/ui/table";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { Toggle } from "@/components/ui/toggle";
import { useUnsavedChanges } from "@/hooks/use-unsaved-changes";
import { lazyComponent, useLazyComponent } from "@/lib/lazy-component";
import { stepName, type WorkflowGraph, type WorkflowNode } from "./workflow-graph";
import type { WorkflowEditorProps } from "./WorkflowEditor";

const editor = lazyComponent<WorkflowEditorProps>(async () => {
	const module = await import("./WorkflowEditor");
	return module.WorkflowEditor;
});

interface Answer {
	outcome?: Outcome;
	summary?: string;
	activity?: ReactNode;
	status?: string;
}
export interface WorkflowTest {
	id: string;
	title: string;
	expected?: Outcome;
	before?: Answer;
	after?: Answer;
	unavailable?: string;
	controls?: ReactNode;
}
export interface WorkflowPageProps {
	initialLine?: number;
	guidanceOpen?: boolean;
	name: string;
	version: string;
	active?: string;
	draft?: string;
	versions: readonly string[];
	draftRevision?: number;
	source: string;
	graph?: WorkflowGraph;
	original?: string;
	tests: readonly WorkflowTest[];
	testControls?: ReactNode;
	onTests?: (visible: boolean) => void;
	history?: ReactNode;
	labels?: ReadonlyMap<string, number>;
	testMessage?: string;
	guidance: ReactNode;
	pending: boolean;
	error?: string;
	onSave: (source: string) => Promise<void> | void;
	onSelect: (version: string) => void;
	onUse?: () => void;
	onTest: (id: string) => void;
}
export function comparison({ expected, before, after }: WorkflowTest) {
	if (expected === undefined) {
		return "No expected answer";
	}
	if (!before?.outcome || !after?.outcome) {
		return "Comparison unavailable";
	}
	if (before.outcome === expected) {
		return after.outcome === expected ? "Still right" : "Now wrong";
	}
	return after.outcome === expected ? "Now right" : "Still wrong";
}
function Result({ answer }: { answer?: Answer }) {
	if (!answer) {
		return <>Not run</>;
	}
	if (!answer.outcome) {
		return answer.status ?? "Without a result";
	}
	return <StatusBadge def={definitionFor(OUTCOME_DEFS, answer.outcome)} />;
}
function Tests({
	tests,
	onTest,
	pending,
}: Pick<WorkflowPageProps, "tests" | "onTest" | "pending">) {
	const [id, select] = useState<string>();
	const selected = tests.find((test) => test.id === id);
	if (tests.length === 0) {
		return <p>No saved cases.</p>;
	}
	return (
		<div className="space-y-5 text-sm" data-agent-hidden="">
			<p>A test uses the workspace’s AI budget and sends no feedback.</p>
			<Table aria-label="Saved cases" bordered stacked>
				<TableHeader>
					<TableRow>
						{["Saved case", "In use", "Draft", "Comparison"].map((header) => (
							<TableHead scope="col" key={header}>
								{header}
							</TableHead>
						))}
					</TableRow>
				</TableHeader>
				<TableBody>
					{tests.map((test) => (
						<TableRow key={test.id}>
							<TableHead scope="row">
								<Toggle
									pressed={test === selected}
									onPressedChange={(pressed) => select(pressed ? test.id : undefined)}
								>
									{test.title}
								</Toggle>
							</TableHead>
							<TableCell label="In use">
								<Result answer={test.before} />
							</TableCell>
							<TableCell label="Draft">
								<Result answer={test.after} />
							</TableCell>
							<TableCell label="Comparison">{comparison(test)}</TableCell>
						</TableRow>
					))}
				</TableBody>
			</Table>
			{selected && (
				<section className="space-y-3 rounded-lg border p-4">
					<h2 className="font-semibold">{selected.title}</h2>
					{selected.expected && (
						<p>
							Expected · <Result answer={{ outcome: selected.expected }} />
						</p>
					)}
					{selected.controls}
					<div className="grid gap-4 sm:grid-cols-2">
						{(["before", "after"] as const).map((key) => (
							<div key={key} className="min-w-0 space-y-2 wrap-anywhere">
								<h3>{key === "before" ? "In use" : "Draft"}</h3>
								<Result answer={selected[key]} />
								<p>{selected[key]?.summary}</p>
								{selected[key]?.activity}
							</div>
						))}
					</div>
					{selected.unavailable === undefined ? (
						<Button pending={pending} onClick={() => onTest(selected.id)}>
							Run test
						</Button>
					) : (
						<p>{selected.unavailable}</p>
					)}
				</section>
			)}
		</div>
	);
}

function Steps({
	nodes,
	current,
	onLine,
}: {
	nodes: WorkflowNode[];
	current?: number;
	onLine: (line: number) => void;
}) {
	return (
		<ol className="space-y-1 border-s ps-2">
			{nodes.map((node) => (
				<li key={node.id ?? `${node.kind}-${node.line}`}>
					<Toggle pressed={current === node.line} onPressedChange={() => onLine(node.line)}>
						<span className="text-xs text-muted-foreground tabular-nums">{node.line}</span>
						{stepName(node)}
					</Toggle>
					{node.body.length > 0 && <Steps nodes={node.body} current={current} onLine={onLine} />}
					{node.otherwise && node.otherwise.length > 0 && (
						<>
							Otherwise
							<Steps nodes={node.otherwise} current={current} onLine={onLine} />
						</>
					)}
				</li>
			))}
		</ol>
	);
}

export function WorkflowPage(props: WorkflowPageProps) {
	const { name, version, active, draft, error, guidance } = props;
	const [open, toggle] = useState(props.guidanceOpen === true);
	function label(id: string) {
		if (id === active) {
			return `Version ${props.labels?.get(id) ?? id} · In use`;
		}
		if (id === draft) {
			return `Version ${props.labels?.get(id) ?? id} · Draft`;
		}
		return `Version ${props.labels?.get(id) ?? id}`;
	}
	return (
		<PageLayout>
			<PageHeader
				title={name}
				description={label(version)}
				actions={
					<Toggle variant="outline" pressed={open} onPressedChange={toggle}>
						Guidance
					</Toggle>
				}
			/>
			{error !== undefined && (
				<p role="alert" className="text-destructive">
					{error}
				</p>
			)}
			<div className={open ? "grid gap-6 lg:grid-cols-[minmax(0,1fr)_18rem]" : "grid"}>
				<aside
					hidden={!open}
					className="space-y-4 rounded-lg border p-4 lg:col-start-2 lg:row-start-1"
					data-agent-hidden=""
				>
					<h2 className="font-semibold">Mentor of Calibration</h2>
					{guidance}
				</aside>
				<Tabs<"source" | "versions" | "tests">
					defaultValue="source"
					onValueChange={(tab) => props.onTests?.(tab === "tests")}
				>
					<VersionContent
						key={JSON.stringify([version, props.draftRevision])}
						{...props}
						label={label}
					/>
				</Tabs>
			</div>
		</PageLayout>
	);
}

function VersionContent(props: WorkflowPageProps & { label: (id: string) => string }) {
	const {
		active,
		version,
		versions,
		source,
		original,
		graph,
		pending,
		onSave,
		onSelect,
		onUse,
		label,
	} = props;
	const Editor = useLazyComponent(editor);
	const [selection, jump] = useState<{ line: number } | undefined>(
		props.initialLine === undefined ? undefined : { line: props.initialLine },
	);
	const [line, highlight] = useState(props.initialLine);
	const [edited, edit] = useState<string>();

	const editing = edited !== undefined;
	const dirty = editing && edited !== source;
	const guard = useUnsavedChanges({ isDirty: dirty });

	return (
		<>
			{guard.dialog}
			<TabsList aria-label="Workflow" variant="line">
				<TabsTrigger value="source">Source</TabsTrigger>
				<TabsTrigger value="versions" disabled={editing}>
					Versions
				</TabsTrigger>
				<TabsTrigger value="tests" disabled={editing}>
					Tests
				</TabsTrigger>
			</TabsList>
			<TabsContent value="source">
				<div className="space-y-4">
					<div className="flex flex-wrap items-center gap-2">
						<strong className="me-auto text-sm">workflow.ts</strong>
						{editing ? (
							<>
								<Button variant="outline" disabled={pending} onClick={() => edit(undefined)}>
									Cancel
								</Button>
								<Button
									disabled={!dirty || edited.trim() === ""}
									pending={pending}
									onClick={() => guard.track(onSave(edited))}
								>
									Save
								</Button>
							</>
						) : (
							<Button variant="outline" disabled={pending} onClick={() => edit(source)}>
								Edit
							</Button>
						)}
					</div>
					<div className="grid min-w-0 gap-4 md:grid-cols-[minmax(0,3fr)_minmax(0,2fr)]">
						<Suspense fallback={<p>Loading source…</p>}>
							<Editor
								source={source}
								onEdit={editing ? edit : undefined}
								onLine={highlight}
								selection={selection}
							/>
						</Suspense>
						{dirty && <p>Save the change to see its steps.</p>}
						{!dirty && graph && (
							<Steps
								nodes={graph.sequence}
								current={line}
								onLine={(next) => {
									highlight(next);
									jump({ line: next });
								}}
							/>
						)}
						{!dirty && !graph && <p>Steps are unavailable for this version.</p>}
					</div>
				</div>
			</TabsContent>
			<TabsContent value="versions">
				<div className="space-y-4">
					<div className="flex flex-wrap gap-2">
						{versions.map((id) => (
							<Button
								key={id}
								disabled={pending || id === version}
								variant={id === version ? "secondary" : "ghost"}
								onClick={() => onSelect(id)}
							>
								{label(id)}
							</Button>
						))}
					</div>
					{version !== active && original !== undefined && (
						<>
							<h2 className="font-medium">Changes from the version in use</h2>
							<Suspense fallback={<p>Loading changes…</p>}>
								<Editor original={original} source={source} />
							</Suspense>
						</>
					)}
					{props.history}
					{version !== active && onUse && (
						<Button pending={pending} onClick={onUse}>
							Use this version
						</Button>
					)}
				</div>
			</TabsContent>
			<TabsContent value="tests">
				{props.testControls}
				{props.testMessage === undefined ? (
					<Tests tests={props.tests} pending={pending} onTest={props.onTest} />
				) : (
					<p role="status">{props.testMessage}</p>
				)}
			</TabsContent>
		</>
	);
}
