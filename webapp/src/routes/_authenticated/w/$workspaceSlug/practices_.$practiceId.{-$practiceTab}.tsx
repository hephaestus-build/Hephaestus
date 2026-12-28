import { useMutation } from "@tanstack/react-query";
import { createFileRoute, Link, notFound } from "@tanstack/react-router";
import { ClipboardCheckIcon, SendIcon } from "lucide-react";
import { type ReactNode, useState } from "react";
import { z } from "zod";

import {
	dismissPracticeProposal,
	downloadPracticeFiles,
	publishPracticeVersions,
	putPracticeVersionsInUse,
	savePracticeDraft,
	setPracticeFeedbackMode,
	setPracticeState,
} from "@/api/sdk.gen";
import type { FeedbackMode, Practice, PracticeVersion } from "@/api/types.gen";
import { usePracticePageFeedback } from "@/areas/mentor/hooks/use-practice-page-feedback";
import { WorkspacePracticeFiles } from "@/areas/practices/admin/practices/WorkspacePracticeFiles";
import { WorkspacePracticeForm } from "@/areas/practices/admin/practices/WorkspacePracticeForm";
import { WorkspacePracticeInstructions } from "@/areas/practices/admin/practices/WorkspacePracticeInstructions";
import { TrialResult } from "@/areas/practices/admin/practices/WorkspacePracticeProposals";
import { WorkspacePracticeTests } from "@/areas/practices/admin/practices/WorkspacePracticeTests";
import { PracticeGuidance } from "@/areas/practices/practice-guidance/PracticeGuidance";
import { PracticePage } from "@/areas/practices/practice-guidance/PracticePage";
import {
	SplitLegend,
	WorkspaceSplitBar,
} from "@/areas/reviews/practices-across-the-workspace/WorkspaceSplitBar";
import { LineTabsLink, LineTabsRail } from "@/components/patterns/details/LineTabsRail";
import { PageBack } from "@/components/patterns/details/PageBack";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { Section } from "@/components/patterns/page/Section";
import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { PracticeFeedbackCard } from "@/components/practice-vocabulary/PracticeFeedbackCard";
import { REVIEWED_BY_LABELS } from "@/components/practice-vocabulary/reviewed-by-defs";
import { Button } from "@/components/ui/button";
import { Checkbox } from "@/components/ui/checkbox";
import { Field, FieldLabel } from "@/components/ui/field";
import {
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemGroup,
	ItemTitle,
} from "@/components/ui/item";
import { Skeleton } from "@/components/ui/skeleton";
import { Textarea } from "@/components/ui/textarea";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { saveBlobFile } from "@/lib/download";
import { formatDate } from "@/lib/dates";
import { itemKindLabel } from "@/lib/item-kinds";
import { pageTitle } from "@/lib/page-title";
import { type LoadState, panelState, queryLoadState } from "@/lib/panel-state";
import { FEEDBACK_MODE_LABELS } from "@/lib/practice-feedback-mode";
import { isProblemType, problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { InlineAdminPasskey } from "@/routes/-InlineAdminPasskey";
import { inlinePasskey } from "@/runtime/auth/passkey-challenge";

import { PracticeCatalogUpdate } from "./-PracticeCatalogUpdate";
import { usePracticeEditorReads, usePracticePageReads } from "./-workspace-practices-reads";
import { Calibration } from "./admin/practices/-Calibration";
import { useRefreshPractices } from "./admin/practices/-refresh-practices";

const TABS = [
	{ key: "guide", label: "Guide" },
	{ key: "feedback", label: "Your feedback" },
	{ key: "workflow", label: "Workflow" },
	{ key: "tests", label: "Tests" },
	{ key: "versions", label: "Versions" },
] as const;
type Tab = (typeof TABS)[number]["key"];

const paramsSchema = z.object({
	workspaceSlug: z.string(),
	practiceId: z.string().regex(/^[1-9][0-9]{0,18}$/u),
	practiceTab: z.enum(["feedback", "workflow", "tests", "versions"]).optional(),
});

const practiceSearch = z.object({
	returnTo: z.string().max(2000).optional().catch(undefined),
	version: z
		.string()
		.regex(/^[1-9][0-9]{0,18}$/u)
		.optional()
		.catch(undefined),
	startTest: z.boolean().optional().catch(undefined),
	testPage: z.number().int().min(0).optional().catch(undefined),
	trial: z.uuid().optional().catch(undefined),
});
type TabSearch = Omit<z.infer<typeof practiceSearch>, "returnTo">;
type GoToTab = (next: Tab, search?: TabSearch) => Promise<void>;

export const Route = createFileRoute(
	"/_authenticated/w/$workspaceSlug/practices_/$practiceId/{-$practiceTab}",
)({
	params: {
		parse: (params) => {
			const verdict = paramsSchema.safeParse(params);
			if (!verdict.success) {
				throw notFound();
			}
			return verdict.data;
		},
		stringify: (params) => params,
	},
	validateSearch: practiceSearch,
	staticData: { workspaceAccess: { role: "MEMBER", instanceAdmin: false } },
	remountDeps: ({ params }) => [params.workspaceSlug, params.practiceId],
	head: () => ({ meta: [{ title: pageTitle("Practice") }] }),
	component: PracticeRoute,
});

type PracticeReads = ReturnType<typeof usePracticePageReads>;
type MemberPracticePage = NonNullable<PracticeReads["member"]["data"]>;

function PracticeRoute() {
	const { workspaceSlug, practiceId, practiceTab } = Route.useParams();
	const search = Route.useSearch();
	const tab = practiceTab ?? "guide";
	const navigate = Route.useNavigate();
	const { isAdmin } = useWorkspaceAccess();
	const reads = usePracticePageReads(
		workspaceSlug,
		practiceId,
		isAdmin,
		tab,
		search.testPage ?? 0,
		search.trial,
	);
	const member = reads.member.isError ? undefined : reads.member.data;
	const admin = isAdmin && !reads.admin.isError ? reads.admin.data : undefined;
	const name = admin?.currentVersion.name ?? member?.practice.name;
	const passkey =
		isAdmin && reads.admin.isError && isProblemType(reads.admin.error, "passkey-required");
	const prompt = passkey ? (
		<InlineAdminPasskey
			onVerified={async () => {
				await reads.admin.refetch();
			}}
		/>
	) : null;
	const back = (
		<PageBack
			parent={{ path: `/w/${encodeURIComponent(workspaceSlug)}/practices`, name: "Practices" }}
		/>
	);
	const go: GoToTab = async (next, fields) => {
		await navigate({
			params: (previous) => ({ ...previous, practiceTab: next === "guide" ? undefined : next }),
			search: { returnTo: search.returnTo, ...fields },
			replace: true,
			resetScroll: true,
		});
	};

	if (name == null) {
		const state = queryLoadState(isAdmin ? reads.admin : reads.member);
		return (
			<PracticePage
				back={back}
				state={
					prompt
						? { status: "ready", name: "Practice", tabs: null, content: prompt }
						: state.status === "ready"
							? { status: "loading" }
							: state
				}
			/>
		);
	}
	const tabs = (
		<LineTabsRail render={<nav aria-label="Practice" />}>
			<div className="flex flex-wrap gap-x-5 gap-y-1">
				{TABS.filter(({ key }) => key === "guide" || key === "feedback" || isAdmin).map(
					({ key, label }) => (
						<LineTabsLink
							key={key}
							render={
								<Link
									to="/w/$workspaceSlug/practices/$practiceId/{-$practiceTab}"
									params={{
										workspaceSlug,
										practiceId,
										practiceTab: key === "guide" ? undefined : key,
									}}
									search={{ returnTo: search.returnTo }}
									activeOptions={{ exact: true }}
									replace
								/>
							}
						>
							{label}
						</LineTabsLink>
					),
				)}
			</div>
		</LineTabsRail>
	);

	let content: ReactNode = prompt;
	if (tab === "guide") {
		content = <>
				<PracticeGuidePanel admin={admin} member={member} standings={reads.standings.data} />
				{admin && <PracticeGuideEditor admin={admin} workspaceSlug={workspaceSlug} workflow={reads.workflow.data} go={go} />}
			</>;
	} else if (tab === "feedback" && (admin || member)) {
		content = (
			<PracticeFeedbackPanel
				workspaceSlug={workspaceSlug}
				practiceSlug={admin?.slug ?? member?.practice.slug ?? ""}
				member={member}
			/>
		);
	} else if (admin !== undefined) {
		content = (
			<PracticeAdminPanel
				admin={admin}
				tab={tab}
				reads={reads}
				workspaceSlug={workspaceSlug}
				name={name}
				search={search}
				go={go}
			/>
		);
	}
	const workflow = reads.workflow.isError ? undefined : reads.workflow.data;
	return (
		<PracticePage
			back={back}
			state={{
				status: "ready",
				name,
				tabs,
				content,
				adminFacts: admin && (
					<PracticeSending
						admin={admin}
						name={name}
						workspaceSlug={workspaceSlug}
						tab={tab}
						reads={reads}
						candidate={workflow?.candidate}
						go={go}
					/>
				),
			}}
		/>
	);
}

function PracticeGuidePanel({
	admin,
	member,
	standings,
}: {
	admin: Practice | undefined;
	member: MemberPracticePage | undefined;
	standings: PracticeReads["standings"]["data"];
}) {
	const definition = admin?.currentVersion.definition;
	const guidance = definition?.guidance ?? member?.guidance;
	const practiceSlug = admin?.slug ?? member?.practice.slug;
	const reviewedBy = definition?.reviewedBy.by ?? member?.practice.reviewedBy;
	const kind = admin?.kind ?? member?.practice.kind;
	const split = standings?.groups
		.flatMap((group) => group.practices)
		.find((practice) => practice.practiceSlug === practiceSlug)?.split;

	return (
		<>
			{admin === undefined && member?.practice.sendsFeedback === false && (
				<p className="text-sm text-muted-foreground">
					Hephaestus does not send feedback on this practice.
				</p>
			)}
			{guidance && practiceSlug !== undefined && (
				<PracticeGuidance
					words={guidance}
					guidance={{
						status: "ready",
						practiceSlug,
						guide: guidance.guide,
						visual: guidance.visual,
					}}
				/>
			)}
			<Section title="How it is checked">
				<dl className="grid gap-x-4 gap-y-2 text-sm sm:grid-cols-[auto_1fr]">
					{kind !== undefined && (
						<>
							<dt className="text-muted-foreground">Work</dt>
							<dd>{itemKindLabel(kind)}</dd>
						</>
					)}
					{reviewedBy !== undefined && (
						<>
							<dt className="text-muted-foreground">Reviewed by</dt>
							<dd>{REVIEWED_BY_LABELS[reviewedBy]}</dd>
						</>
					)}
				</dl>
			</Section>
			{split && (split.people ?? 0) >= 5 && (
				<Section title="In this workspace">
					<div className="max-w-sm">
						<WorkspaceSplitBar split={split} />
					</div>
					<SplitLegend scope="practice" />
				</Section>
			)}
		</>
	);
}

function PracticeGuideEditor({ admin, workspaceSlug, workflow, go }: {
	admin: Practice;
	workspaceSlug: string;
	workflow: PracticeReads["workflow"]["data"];
	go: GoToTab;
}) {
	const [editing, setEditing] = useState(false);
	const reads = usePracticeEditorReads(workspaceSlug, editing);
	const change = usePracticeChange(workspaceSlug);
	if (!editing) {
		return <Button variant="outline" className="self-start" onClick={() => setEditing(true)}>Edit guide and details</Button>;
	}
	const { definition, groups } = reads;
	const failure = [definition, groups].find((query) => query.isError);
	if (failure) {
		return <PracticePartState state={queryLoadState(failure)} title="We could not load the editor" />;
	}
	if (definition.data === undefined || groups.data === undefined || workflow === undefined) {
		return <Skeleton className="h-28 w-full" />;
	}
	const candidate = workflow.candidate;
	const initialData = candidate === undefined ? admin : { ...admin, currentVersion: candidate };
	const path = { workspaceSlug, practiceSlug: admin.slug };
	return (
		<Section title="Edit guide and details">
			<WorkspacePracticeForm
				mode="edit"
				lockGroup
				workspaceSlug={workspaceSlug}
				initialData={initialData}
				groups={groups.data}
				definitionOptions={definition.data}
				pending={change.isPending}
				cancel={<Button variant="ghost" onClick={() => setEditing(false)}>Cancel</Button>}
				onSubmit={async (request) => {
					await change.mutateAsync(async () => {
						await savePracticeDraft({
							path,
							...inlinePasskey,
							body: {
								definition: request.definition,
								baseVersionId: candidate?.id,
								expectedVersionId: workflow.expectedVersionId,
							},
							throwOnError: true,
						});
					});
					setEditing(false);
					await go("versions");
				}}
			/>
		</Section>
	);
}

function PracticeFeedbackPanel({
	workspaceSlug,
	practiceSlug,
	member,
}: {
	workspaceSlug: string;
	practiceSlug: string;
	member: MemberPracticePage | undefined;
}) {
	const feedback = usePracticePageFeedback({
		workspaceSlug,
		groups: member?.practice.group ? [member.practice.group] : [],
	});
	const cards = feedback.cards.filter((card) => card.practiceSlug === practiceSlug);
	let body: ReactNode = <EmptyState icon={<ClipboardCheckIcon />} title="No feedback yet" />;
	if (feedback.state.status !== "ready") {
		body = <PracticePartState state={feedback.state} title="We could not load your feedback" />;
	} else if (cards.length > 0) {
		body = cards.map((card) => (
			<PracticeFeedbackCard
				key={card.feedbackId}
				card={card}
				{...feedback.ratingProps(card.feedbackId)}
			/>
		));
	}
	return (
		<Section title="Your feedback" description="Only you">
			{body}
		</Section>
	);
}

function usePracticeChange(workspaceSlug: string) {
	const refresh = useRefreshPractices(workspaceSlug);
	return useMutation({
		mutationFn: async (operation: () => Promise<unknown>) => operation(),
		onSuccess: refresh,
		onError: (error) =>
			toast.error("We could not save the practice", { description: problemDetailOf(error) }),
	});
}

function PracticeSending({
	admin,
	workspaceSlug,
	name,
	tab,
	reads,
	candidate,
	go,
}: {
	admin: Practice;
	workspaceSlug: string;
	name: string;
	tab: Tab;
	reads: PracticeReads;
	candidate: PracticeVersion | undefined;
	go: GoToTab;
}) {
	const [sending, setSending] = useState(false);
	const [stop, setStop] = useState(false);
	const change = usePracticeChange(workspaceSlug);
	const path = { workspaceSlug, practiceSlug: admin.slug };
	const setMode = (mode: FeedbackMode | null) =>
		change.mutate(async () =>
			setPracticeFeedbackMode({
				path,
				...inlinePasskey,
				body: { feedbackMode: mode },
				throwOnError: true,
			}),
		);
	const setState = (state: "STOPPED" | "ACTIVE") =>
		change.mutate(async () =>
			setPracticeState({
				path,
				...inlinePasskey,
				body: { state },
				throwOnError: true,
			}),
		);
	const follows = admin.feedbackMode.override === null;
	let sendingLabel = follows
		? "As the workspace"
		: FEEDBACK_MODE_LABELS[admin.feedbackMode.effective];
	if (!admin.sendingDecided) {
		sendingLabel = "Not sending yet";
	}
	const workspaceSends = reads.feedbackMode.data?.defaultMode === "AUTOMATIC";
	let actions: ReactNode = null;
	if (candidate?.status && candidate.status.state !== "IN_USE" && tab !== "versions") {
		actions = <Button onClick={() => go("versions")}>Compare version {candidate.number}</Button>;
	} else if (admin.state === "STOPPED") {
		actions = (
			<Button pending={change.isPending} onClick={() => setState("ACTIVE")}>
				Resume practice
			</Button>
		);
	} else if (admin.state === "ACTIVE" && admin.feedbackMode.effective === "AUTOMATIC") {
		actions = (
			<Button variant="outline" pending={change.isPending} onClick={() => setMode("OFF")}>
				Stop sending
			</Button>
		);
	} else if (admin.state === "ACTIVE" && tab !== "versions") {
		actions = (
			<>
				<Button pending={change.isPending} onClick={() => setSending(true)}>
					<SendIcon aria-hidden />
					Start sending
				</Button>
				{!admin.sendingDecided && (
					<Button variant="ghost" disabled={change.isPending} onClick={() => setMode("OFF")}>
						Keep it so
					</Button>
				)}
			</>
		);
	}
	return (
		<div className="flex flex-wrap items-center gap-x-4 gap-y-2 text-sm text-muted-foreground">
			<span>
				{admin.state === "DRAFT" ? "Draft" : `In use · Version ${admin.currentVersion.number}`}
			</span>
			<span>
				Sending <strong className="text-foreground">{sendingLabel}</strong>
			</span>
			{actions}
			{admin.state === "ACTIVE" && (
				<Button size="sm" variant="ghost" onClick={() => setStop(true)}>
					Stop practice
				</Button>
			)}
			<ConfirmDialog
				subject={sending ? name : null}
				title={(practice) => `Start sending for ${practice}?`}
				description={
					workspaceSends
						? "New reviews can send feedback after this change."
						: "This practice will send feedback after new reviews."
				}
				details={() => (
					<Button
						variant="outline"
						onClick={async () => {
							setSending(false);
							await go("tests");
						}}
					>
						Preview in Tests
					</Button>
				)}
				confirmLabel="Start sending"
				confirmVariant="default"
				onConfirm={() => setMode(workspaceSends ? null : "AUTOMATIC")}
				onClose={() => setSending(false)}
			/>
			<ConfirmDialog
				subject={stop ? name : null}
				title={(practice) => `Stop ${practice}?`}
				description="New reviews skip this practice until you resume it."
				confirmLabel="Stop practice"
				onConfirm={() => setState("STOPPED")}
				onClose={() => setStop(false)}
			/>
		</div>
	);
}

function PracticeAdminPanel({
	admin,
	tab,
	reads,
	workspaceSlug,
	name,
	search,
	go,
}: {
	admin: Practice;
	tab: Tab;
	reads: PracticeReads;
	workspaceSlug: string;
	name: string;
	search: TabSearch;
	go: GoToTab;
}) {
	const path = { workspaceSlug, practiceSlug: admin.slug };
	const workflow = reads.workflow.isError ? undefined : reads.workflow.data;
	const change = usePracticeChange(workspaceSlug);
	const current = admin.currentVersion;
	const candidate = workflow?.candidate ?? (admin.state === "DRAFT" ? current : undefined);
	const target =
		reads.versions.data?.find(({ id }) => id === search.version) ?? candidate ?? current;

	if (tab === "tests") {
		return (
			<PracticeTestsPanel
				workspaceSlug={workspaceSlug}
				name={name}
				slug={admin.slug}
				reads={reads}
				search={search}
				target={target}
				go={go}
			/>
		);
	}
	if (workflow === undefined) {
		return (
			<PracticePartState
				state={queryLoadState(reads.workflow)}
				title={tab === "versions" ? "We could not load versions" : "We could not load the workflow"}
			/>
		);
	}
	if (tab === "workflow") {
		const instructions = workflow.standardInstructions;
		return (
			<>
				{instructions !== undefined && (
					<WorkspacePracticeInstructions
						key={candidate?.id ?? workflow.expectedVersionId}
						instructions={instructions}
						pending={change.isPending}
						onSave={async (text) => {
							try {
								await change.mutateAsync(async () =>
									savePracticeDraft({
										path,
										...inlinePasskey,
										body: {
											instructions: text,
											baseVersionId: candidate?.id,
											expectedVersionId: workflow.expectedVersionId,
										},
										throwOnError: true,
									}),
								);
								await go("versions");
								return true;
							} catch {
								return false;
							}
						}}
					/>
				)}
				{reads.files.isSuccess ? (
					<WorkspacePracticeFiles
						files={reads.files.data}
						pending={change.isPending}
						onSave={candidate === undefined ? async (filename, source) => {
							try {
								await change.mutateAsync(async () => savePracticeDraft({
									path,
									...inlinePasskey,
									body: { expectedVersionId: workflow.expectedVersionId, files: { ...reads.files.data, [filename]: source } },
									throwOnError: true,
								}));
								await go("versions");
								return true;
							} catch {
								return false;
							}
						} : undefined}
						onDownload={admin.state === "DRAFT" ? undefined : () => {
							change.mutate(async () => {
								const { data } = await downloadPracticeFiles({ path, ...inlinePasskey, parseAs: "blob", throwOnError: true });
								if (!(data instanceof Blob)) { throw new Error("The download did not return a ZIP archive."); }
								saveBlobFile(data, `${admin.slug}.zip`);
							});
						}}
					/>
				) : (
					<PracticePartState
						state={queryLoadState(reads.files)}
						title="We could not load workflow files"
					/>
				)}
				{workflow.targets.length > 1 && (
					<Section title="Shared workflow">
						<ul className="list-inside list-disc text-sm">
							{workflow.targets
								.filter((row) => row.practiceSlug !== admin.slug)
								.map((row) => (
									<li key={row.practiceSlug}>{row.name}</li>
								))}
						</ul>
					</Section>
				)}
			</>
		);
	}
	return (
		<>
			<PracticeVersionsPanel
				key={candidate?.id ?? current.id}
				admin={admin}
				workspaceSlug={workspaceSlug}
				candidate={candidate}
				workflow={workflow}
				history={reads.versions}
				go={go}
			/>
			<PracticeCatalogUpdate workspaceSlug={workspaceSlug} practiceSlug={admin.slug} />
		</>
	);
}

function PracticeTestsPanel({
	workspaceSlug,
	slug,
	name,
	target,
	reads,
	search,
	go,
}: {
	workspaceSlug: string;
	slug: string;
	name: string;
	target: PracticeVersion;
	reads: PracticeReads;
	search: TabSearch;
	go: GoToTab;
}) {
	const page = search.testPage ?? 0;
	if (search.startTest === true) {
		return (
			<>
				<Button variant="ghost" onClick={() => go("tests")}>
					Back to tests
				</Button>
				<Calibration
					workspaceSlug={workspaceSlug}
					versions={[
						{ title: `Version ${target.number}`, versionId: target.id, practiceSlug: slug, name },
					]}
				/>
			</>
		);
	}
	return (
		<WorkspacePracticeTests
			state={panelState(reads.tests, (answer) => ({
				status: "ready" as const,
				tests: answer.content ?? [],
				hasNext: answer.hasNext === true,
			}))}
			page={page}
			onPageChange={(nextPage) => go("tests", { testPage: nextPage })}
			onStart={() => go("tests", { version: target.id, startTest: true })}
			onOpen={(trial) => go("tests", { testPage: page, trial })}
			outcome={
				search.trial === undefined ? undefined : (
					<Section level={3} title="Test outcome" description="Only you">
						<TrialResult
							result={panelState(reads.trial, (trial) => ({ status: "ready" as const, trial }))}
							title="Your test"
						/>
					</Section>
				)
			}
		/>
	);
}

function PracticeVersionsPanel({
	admin,
	workspaceSlug,
	candidate,
	history,
	workflow,
	go,
}: {
	admin: Practice;
	workspaceSlug: string;
	candidate: PracticeVersion | undefined;
	history: PracticeReads["versions"];
	workflow: NonNullable<PracticeReads["workflow"]["data"]>;
	go: GoToTab;
}) {
	const [reason, setReason] = useState("");
	const [newExpectation, setNewExpectation] = useState(false);
	const [confirmNotTested, setConfirmNotTested] = useState(false);
	const change = usePracticeChange(workspaceSlug);
	const path = { workspaceSlug, practiceSlug: admin.slug };
	const current = admin.currentVersion;
	const target = (version: PracticeVersion) => ({
		practiceSlug: admin.slug,
		versionId: version.id,
		expectedVersionId: current.id,
	});
	const putInUse = (version: PracticeVersion) =>
		change.mutate(async () =>
			putPracticeVersionsInUse({
				path,
				...inlinePasskey,
				body: { targets: [target(version)] },
				throwOnError: true,
			}),
		);
	const status = candidate?.status;
	const publish = (version: PracticeVersion) =>
		change.mutate(async () =>
			publishPracticeVersions({
				path,
				...inlinePasskey,
				body: {
					confirmNotTested,
					targets: [
						{
							...target(version),
							expectation: newExpectation ? "NEW" : "SAME",
							reason: reason.trim() || undefined,
						},
					],
				},
				throwOnError: true,
			}),
		);
	return (
		<>
			{candidate && status && status.state !== "IN_USE" && (
				<Section
					title={`Version ${candidate.number}`}
					description={status.state === "DRAFT" ? "Draft" : "Waits to be used"}
				>
					{workflow.changedFields.map(({ field, before, after }) => (
						<div key={field} className="grid gap-3 text-sm sm:grid-cols-2">
							<div className="min-w-0 wrap-anywhere">
								<p className="font-medium">In use</p>
								{before ?? "—"}
							</div>
							<div className="min-w-0 wrap-anywhere">
								<p className="font-medium">Proposed</p>
								{after ?? "—"}
							</div>
						</div>
					))}
					{status.needsExpectation && status.state === "DRAFT" && (
						<div className="space-y-2">
							<Field orientation="horizontal">
								<Checkbox checked={newExpectation} onCheckedChange={setNewExpectation} />
								<FieldLabel>Changes the expectation</FieldLabel>
							</Field>
							<Textarea
								aria-label="Reason for the expectation"
								placeholder="Reason for the expectation"
								value={reason}
								onChange={(event) => setReason(event.currentTarget.value)}
								maxLength={1000}
							/>
						</div>
					)}
					{status.testState === "NOT_TESTED" && status.state === "DRAFT" && (
						<Field orientation="horizontal">
							<Checkbox checked={confirmNotTested} onCheckedChange={setConfirmNotTested} />
							<FieldLabel>Publish without a test</FieldLabel>
						</Field>
					)}
					{status.blockedReason !== undefined && (
						<p className="text-sm text-muted-foreground">{status.blockedReason}</p>
					)}
					<div className="flex flex-wrap gap-2">
						{status.state === "DRAFT" ? (
							<Button
								pending={change.isPending}
								disabled={
									status.blockedReason !== undefined ||
									(status.needsExpectation && reason.trim() === "") ||
									(status.testState === "NOT_TESTED" && !confirmNotTested)
								}
								onClick={() => publish(candidate)}
							>
								Publish version
							</Button>
						) : (
							<Button
								pending={change.isPending}
								disabled={status.blockedReason !== undefined}
								onClick={() => putInUse(candidate)}
							>
								Use this version
							</Button>
						)}
						<Button
							variant="outline"
							onClick={() => go("tests", { version: candidate.id, startTest: true })}
						>
							Test version
						</Button>
						{admin.state !== "DRAFT" && (
							<Button
								variant="ghost"
								pending={change.isPending}
								onClick={() =>
									change.mutate(async () =>
										dismissPracticeProposal({
											path: { workspaceSlug, versionId: candidate.id },
											...inlinePasskey,
											throwOnError: true,
										}),
									)
								}
							>
								Dismiss version
							</Button>
						)}
					</div>
				</Section>
			)}
			<Section title="Version history">
				{history.isSuccess ? (
					<ItemGroup variant="outline" aria-label="Versions">
						{history.data.map((entry) => (
							<Item key={entry.id} variant="row" role="listitem">
								<ItemContent>
									<ItemTitle>
										{`Version ${entry.number}`}
										{entry.id === current.id && admin.state !== "DRAFT" ? " · In use" : ""}
									</ItemTitle>
									<ItemDescription>{`Saved ${formatDate(entry.createdAt)}`}</ItemDescription>
								</ItemContent>
								{entry.id !== current.id &&
									entry.status?.state === "IN_USE" &&
									!entry.status.removed && (
										<ItemActions>
											<Button
												variant="outline"
												size="sm"
												pending={change.isPending}
												onClick={() => putInUse(entry)}
											>
												Use again
											</Button>
										</ItemActions>
									)}
							</Item>
						))}
					</ItemGroup>
				) : (
					<PracticePartState state={queryLoadState(history)} title="We could not load versions" />
				)}
			</Section>
		</>
	);
}

function PracticePartState({ state, title }: { state: LoadState; title: string }) {
	if (state.status === "loading") {
		return <Skeleton className="h-24 w-full" />;
	}
	if (state.status === "error") {
		return (
			<QueryErrorAlert
				title={title}
				error={state.error}
				pending={state.pending}
				onRetry={state.onRetry}
			/>
		);
	}
	return null;
}
