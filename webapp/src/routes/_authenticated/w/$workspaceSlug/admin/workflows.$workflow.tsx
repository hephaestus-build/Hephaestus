import { useMutation } from "@tanstack/react-query";
import { createFileRoute, useRouter } from "@tanstack/react-router";
import { useState } from "react";
import { z } from "zod";
import type { WorkflowView } from "@/api/types.gen";
import {
	detailStackSchema,
	parseDetailStack,
} from "@/components/patterns/details/drawer/detail-stack";
import { Alert, AlertAction, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Textarea } from "@/components/ui/textarea";
import { formatDate } from "@/lib/dates";
import { problemDetailOf } from "@/lib/problem-detail";
import {
	readWorkflow,
	turnOffAutomaticAdoption,
	saveWorkflowDraft,
	adoptWorkflow,
	workflowGuidance,
} from "@/modules/evaluation/runs/calibration/workflow-requests-cache";
import { TEST_LEVEL_KIND } from "@/modules/evaluation/runs/calibration/workflow-tests";
import { workspaceAdminHead } from "@/modules/platform/navigation/shared/page-title";
import { workflowGraph } from "@/modules/reviews/workflows/shared/workflow-graph";
import { WorkflowPage } from "@/modules/reviews/workflows/WorkflowPage";

import { useWorkflowTests } from "./-use-workflow-tests";

const LEVEL_KINDS = [TEST_LEVEL_KIND] as const;

export const Route = createFileRoute("/_authenticated/w/$workspaceSlug/admin/workflows/$workflow")({
	validateSearch: z
		.object({
			line: z.int().positive().optional(),
			guidance: z.boolean().optional(),
			version: z
				.string()
				.regex(/^[1-9][0-9]{0,17}$/u)
				.optional(),
		})
		.extend(detailStackSchema(LEVEL_KINDS).shape),
	codeSplitGroupings: [["loader"], ["component"], ["errorComponent"], ["notFoundComponent"]],
	loaderDeps: ({ search }) => ({ version: search.version }),
	loader: async ({ params: { workspaceSlug, workflow }, deps: { version }, abortController }) =>
		readWorkflow(workspaceSlug, workflow, version, abortController.signal),
	gcTime: 0,
	head: workspaceAdminHead("Workflow"),
	component: WorkflowRoute,
});
function WorkflowRoute() {
	const { view, original } = Route.useLoaderData();
	const { workspaceSlug, workflow } = Route.useParams();
	return (
		<WorkspaceWorkflow
			key={JSON.stringify([workspaceSlug, workflow])}
			workspaceSlug={workspaceSlug}
			view={view}
			original={original}
		/>
	);
}

function WorkspaceWorkflow({
	workspaceSlug,
	view,
	original,
}: {
	workspaceSlug: string;
	view: WorkflowView;
	original?: string;
}) {
	const { line, guidance, detail } = Route.useSearch();
	const stack = parseDetailStack(detail, LEVEL_KINDS);
	const { workflow } = view;
	const navigate = Route.useNavigate();
	const router = useRouter();
	// A link to one test case opens the page on its tab.
	const [testing, showTests] = useState(stack.length > 0);
	const options = Object.entries(view.practices).map(([label, value]) => ({ label, value }));
	// The conditions name the expected answers of the old form, which this page no longer edits. Until they read the
	// expected answers of the test cases, the page can only turn automatic adoption off.
	const turnOff = useMutation({
		gcTime: 0,
		mutationFn: async () => {
			await turnOffAutomaticAdoption(workspaceSlug, view);
			await router.invalidate();
		},
	});
	const labels = new Map(view.versions.map((row) => [row.id, row.version]));
	const tested = view.version ?? "";
	const tests = useWorkflowTests({
		workspaceSlug,
		workflow,
		version: tested,
		versionLabel: `Version ${labels.get(tested) ?? tested}`,
		active: view.active ?? undefined,
		runnable: view.versions.some((item) => item.id === tested && item.runnable),
		practices: options,
		stack,
		enabled: testing && view.version !== undefined,
	});
	const save = useMutation({
		gcTime: 0,
		mutationFn: async (source: string) => {
			const draft = await saveWorkflowDraft(workspaceSlug, view, source);
			await navigate({ resetScroll: false, search: { version: draft } });
			await router.invalidate();
		},
	});
	const useVersion = useMutation({
		gcTime: 0,
		mutationFn: async (version: string) => {
			await adoptWorkflow(workspaceSlug, view, version, version === tested ? tests.runs : []);
			await router.invalidate();
		},
	});
	const diagnostic = workflowDiagnostic(problemDetailOf(save.error, ""), save.variables);
	const source = view.files["workflow.ts"];
	const { version } = view;
	if (source === undefined || version === undefined) {
		return <p>Source unavailable.</p>;
	}
	const graph = workflowGraph.safeParse(view.graph).data;
	let error: string | undefined;
	if (save.isError && !diagnostic) {
		error = "We could not save the draft. Check the source and the latest version.";
	}
	if (useVersion.isError) {
		error = "We could not change the version in use. Check the current version and try again.";
	}
	if (turnOff.isError) {
		error = "We could not turn off automatic adoption. Reload the page and try again.";
	}
	return (
		<WorkflowPage
			initialLine={line}
			guidanceOpen={guidance}
			draftRevision={view.draftRevision}
			name={graph?.name ?? workflow}
			source={source}
			graph={graph}
			version={version}
			labels={labels}
			active={view.active ?? undefined}
			draft={view.draft ?? undefined}
			versions={view.versions.map((row) => row.id)}
			original={original}
			pending={save.isPending || useVersion.isPending}
			error={error}
			diagnostic={diagnostic}
			testsOpen={stack.length > 0}
			onTests={showTests}
			tests={
				<div className="space-y-6">
					{tests.content}
					{view.setting.mode === "automatic" && (
						<Alert>
							<AlertTitle>
								{view.paused == null ? "Automatic adoption is on" : "Automatic adoption is paused"}
							</AlertTitle>
							<AlertDescription>
								This workflow uses a draft automatically when it passes the selected cases within
								the cost limit. You cannot change these conditions here yet.
							</AlertDescription>
							<AlertAction>
								<Button
									variant="outline"
									pending={turnOff.isPending}
									onClick={() => turnOff.mutate()}
								>
									Turn off automatic adoption
								</Button>
							</AlertAction>
						</Alert>
					)}
				</div>
			}
			history={
				<ul>
					{options.length > 0 && <li>Used by {options.map((item) => item.label).join(", ")}</li>}
					{view.setting.mode === "automatic" && (
						<li>Choosing a version here turns off automatic adoption.</li>
					)}
					{view.history.map((item) => (
						<li key={item.at.toISOString()}>
							Version {view.versions.find((row) => row.id === item.to)?.version ?? item.to} ·{" "}
							{formatDate(item.at)}
						</li>
					))}
				</ul>
			}
			onSave={async (sourceText) => save.mutateAsync(sourceText)}
			onSelect={(id) => {
				void navigate({ resetScroll: false, search: { version: id } });
			}}
			onUse={
				view.versions.some((item) => item.id === version && item.runnable)
					? () => useVersion.mutate(version)
					: undefined
			}
			guidance={<Guidance workspaceSlug={workspaceSlug} workflow={workflow} />}
		/>
	);
}
function Guidance({ workspaceSlug, workflow }: { workspaceSlug: string; workflow: string }) {
	const [text, write] = useState("");
	const [id, setId] = useState<string>();
	const action = useMutation({
		gcTime: 0,
		mutationFn: async (kind: "open" | "stop" | "resume" | "say" | "refresh") =>
			workflowGuidance(workspaceSlug, workflow, id, kind, text),
		onSuccess: (data, kind) => {
			setId(data.conversationId);
			if (kind === "say") {
				write("");
			}
		},
	});
	return (
		<div className="space-y-3 text-sm wrap-anywhere">
			{action.isError && <p role="alert">We could not update this conversation.</p>}
			{id === undefined ? (
				<Button pending={action.isPending} onClick={() => action.mutate("open")}>
					Start conversation
				</Button>
			) : (
				<>
					{action.data?.messages.map((message) => (
						<p key={message.position}>{message.text}</p>
					))}
					<Textarea
						aria-label="Message"
						value={text}
						maxLength={16_384}
						onChange={(event) => write(event.target.value)}
					/>
					<div className="flex flex-wrap gap-2">
						<Button
							disabled={text.trim() === "" || action.isPending}
							onClick={() => action.mutate("say")}
						>
							Send
						</Button>
						<Button
							variant="outline"
							disabled={action.isPending}
							onClick={() => action.mutate("refresh")}
						>
							Refresh
						</Button>
						<Button
							variant="outline"
							disabled={action.isPending}
							onClick={() => action.mutate(action.data?.state === "stopped" ? "resume" : "stop")}
						>
							{action.data?.state === "stopped" ? "Resume" : "Stop"}
						</Button>
					</div>
				</>
			)}
		</div>
	);
}

function workflowDiagnostic(detail: string, source: string | undefined) {
	const groups = /^workflow[.]ts:(?<line>[1-9]\d{0,5}): (?<message>.+)$/u.exec(detail)?.groups;
	if (source === undefined || source.length === 0 || groups?.message === undefined) {
		return;
	}
	const line = Number(groups.line);
	if (line > source.split("\n").length) {
		return;
	}
	return { line, message: groups.message, source };
}
