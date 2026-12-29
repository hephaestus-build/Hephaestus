import type { ReactNode } from "react";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Alert, AlertRegion, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Card, CardHeader, CardTitle, CardDescription, CardContent } from "@/components/ui/card";
import { DescriptionList, DescriptionListRow } from "@/components/ui/description-list";
import { DrawerBody, DrawerFooter } from "@/components/ui/drawer";
import { Skeleton } from "@/components/ui/skeleton";
import { formatCostUsd } from "@/lib/money";
import type { PanelState } from "@/lib/panel-state";
import type { Comparison, TestPlan } from "./calibration";
import { SavedWork, SideBySide } from "./CalibrationWork";
import { useCalibrationClock } from "./use-calibration-clock";

import { PracticeTestMatrix } from "./PracticeTestMatrix";
import { WorkspaceSavedCases, type WorkspaceSavedCasesProps } from "./WorkspaceSavedCases";

type View =
	| { kind: "cases"; selection: WorkspaceSavedCasesProps }
	| {
			kind: "plan";
			plan: TestPlan;
			starting?: boolean;
			selection: WorkspaceSavedCasesProps;
			onStart: () => void;
			onEdit: () => void;
	  }
	| { kind: "report"; report: Comparison }
	| { kind: "unavailable"; onChoose: () => void };

export interface WorkspaceCalibrationLevelProps {
	path?: LevelPath;
	workPicker?: ReactNode;
	nested?: boolean;
	action: "Test workflow" | "Compare versions";
	state: PanelState<{
		view: View;
		refusal?: string;
	}>;
}

export function WorkspaceCalibrationLevel({
	workPicker,
	path,
	nested,
	action,
	state,
}: WorkspaceCalibrationLevelProps) {
	const view = state.status === "ready" ? state.view : undefined;
	const saved = savedWorkOf(view);
	const now = useCalibrationClock([saved?.expiresAt]);
	const expired = saved !== undefined && saved.expiresAt.getTime() <= now;
	const refusal = state.status === "ready" ? state.refusal : undefined;
	const selection = selectionFor(view);
	const Body = path ? DrawerBody : "div";
	const Footer = path ? DrawerFooter : "div";
	return (
		<>
			{path && (
				<LevelHeader
					current="Calibration"
					title={action}
					path={path}
					nested={nested}
					description={
						view?.kind === "cases"
							? "Tests don’t send feedback, publish or activate versions, or change live reviews."
							: undefined
					}
				/>
			)}
			{path === undefined && view?.kind !== "report" && (
				<h2 className="text-lg font-semibold">{action}</h2>
			)}
			<Body>
				<div className="space-y-5 text-sm wrap-anywhere" data-agent-hidden="">
					<AlertRegion>
						{state.status === "loading" && <span className="sr-only">Loading the test…</span>}
						{expired && <p>This saved work is unavailable. Choose work you can open.</p>}
					</AlertRegion>
					{state.status === "loading" && (
						<div className="space-y-3" aria-hidden>
							<Skeleton className="h-6 w-40" />
							<Skeleton className="h-20 w-full" />
							<Skeleton className="h-6 w-48" />
							<Skeleton className="h-20 w-full" />
						</div>
					)}
					{state.status === "error" && (
						<QueryErrorAlert title="Couldn’t load the test" {...state} />
					)}

					{view?.kind === "unavailable" && (
						<p>This saved work is unavailable. Choose work you can open.</p>
					)}
					{view?.kind === "unavailable" && (
						<Button variant="outline" onClick={view.onChoose}>
							Choose work
						</Button>
					)}
					{!expired && view?.kind !== "unavailable" && (
						<>
							{refusal !== undefined && (
								<Alert variant="destructive">
									<AlertTitle>Couldn’t complete this request</AlertTitle>
									<AlertDescription>{refusal}</AlertDescription>
								</Alert>
							)}
							{selection && (
								<div hidden={view?.kind === "plan"}>
									{workPicker}
									<WorkspaceSavedCases {...selection} />
								</div>
							)}
							{view?.kind === "plan" && <Plan plan={view.plan} />}
							{view?.kind === "report" && <PracticeTestMatrix reports={[view.report]} />}
						</>
					)}
				</div>
			</Body>
			{view?.kind === "plan" && (
				<Footer className={path ? undefined : "flex flex-wrap justify-end gap-2"}>
					<Button variant="ghost" disabled={view.starting} onClick={view.onEdit}>
						{expired ? "Choose work" : "Change plan"}
					</Button>
					{!expired && (
						<Button pending={view.starting} onClick={view.onStart}>
							{view.starting === true ? "Starting…" : startLabel(view.plan)}
						</Button>
					)}
				</Footer>
			)}
		</>
	);
}

function selectionFor(view?: View) {
	return view?.kind === "cases" || view?.kind === "plan" ? view.selection : undefined;
}

function savedWorkOf(view?: View) {
	if (view?.kind === "plan") {
		return view.plan.saved;
	}
	return view?.kind === "report" ? view.report.saved : undefined;
}

function startLabel({ versions }: TestPlan) {
	return versions.length === 1 ? "Start test" : "Start tests";
}

function Plan({ plan }: { plan: TestPlan }) {
	return (
		<>
			<SideBySide>
				{plan.versions.map(({ title, name, scope, model }) => (
					<Card key={title} size="sm">
						<CardHeader band>
							<CardTitle render={<h3>{title}</h3>} />
							<CardDescription>{name}</CardDescription>
						</CardHeader>
						<CardContent>
							<DescriptionList variant="compact">
								<DescriptionListRow label="Scope">{scope}</DescriptionListRow>
								<DescriptionListRow label="Model">{model}</DescriptionListRow>
							</DescriptionList>
						</CardContent>
					</Card>
				))}
			</SideBySide>
			<Card size="sm">
				<CardContent>
					<SavedWork saved={plan.saved} limitations={plan.limitations} />
				</CardContent>
			</Card>
			<div className="space-y-1">
				<p className="font-semibold">
					{plan.estimatedCost === undefined
						? "No cost estimate is available."
						: `Estimated total: about ${formatCostUsd(plan.estimatedCost)}.`}
				</p>
				<p className="text-muted-foreground">
					Actual costs can vary. A test stops when the budget runs out.
				</p>
				<p className="text-muted-foreground">
					Tests send no feedback. They do not publish a version, put it in use or change live
					reviews.
				</p>
			</div>
		</>
	);
}
