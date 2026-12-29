import { useInfiniteQuery, useMutation, useQuery } from "@tanstack/react-query";
import { createFileRoute, Link, notFound, redirect } from "@tanstack/react-router";
import { EllipsisIcon, SendIcon } from "lucide-react";
import { type ReactNode, useState } from "react";
import { z } from "zod";
import {
	listReviewItemsInfiniteOptions,
	getReviewResultOptions,
	listReviewResultsOptions,
} from "@/api/@tanstack/react-query.gen";
import { PracticeTestWork, workLabel } from "@/areas/practices/admin/practices/PracticeTestWork";
import {
	WorkspacePracticeWorkflow,
	WorkflowChange,
} from "@/areas/practices/admin/practices/WorkspacePracticeWorkflow";
import { WorkspaceWorkflowTest } from "@/areas/practices/admin/practices/WorkspaceWorkflowTest";
import { ResultEvidence } from "@/areas/reviews/admin/practice-reviews/ResultEvidence";
import { resultLevel } from "@/areas/reviews/admin/practice-reviews/review-levels";
import { ReviewResultDetails } from "@/areas/reviews/profile/ReviewResultRow";
import { detailStackKey } from "@/components/patterns/details/drawer/detail-stack";
import { FilterToggle } from "@/components/patterns/results/FilterToggle";
import { WrittenByHephaestusNote } from "@/components/practice-vocabulary/WrittenByHephaestusNote";
import { InlineLink } from "@/components/ui/inline-link";
import { useWorkflowTest } from "./admin/practices/-use-workflow-test";
import { workflowPreview } from "./admin/practices/-workflow-preview";
import { workflowRefusal } from "./admin/practices/-workflow-refusal";

import {
	deletePractice,
	deletePracticeDraft,
	dismissPracticeProposal,
	downloadPracticeFiles,
	publishPracticeVersions,
	putPracticeVersionsInUse,
	savePracticeDraft,
	setPracticeFeedbackMode,
	setPracticeState,
} from "@/api/sdk.gen";
import type { FeedbackMode, Practice, PracticeVersion, PracticeWorkflow } from "@/api/types.gen";
import {
	PRACTICE_FEEDBACK_VIEWS,
	type PracticeFeedbackView,
} from "@/areas/mentor/feedback/feedback-search";
import { OwnFeedbackCopy } from "@/areas/mentor/feedback/OwnFeedbackCopy";
import {
	feedbackCardsOf,
	PracticeFeedbackSection,
	withinTimeframe,
} from "@/areas/mentor/feedback/PracticeDetailLevel";
import { usePracticePageFeedback } from "@/areas/mentor/hooks/use-practice-page-feedback";
import { PracticeChange } from "@/areas/practices/admin/practices/PracticeChange";
import { TrialResult } from "@/areas/practices/admin/practices/TrialResult";
import { testStatus, versionStatus } from "@/areas/practices/admin/practices/workflow-status";
import {
	canResetToCatalog,
	CatalogOriginNote,
} from "@/areas/practices/admin/practices/WorkspaceCatalogOriginBadge";
import {
	WorkspaceExpectation,
	type Answer,
} from "@/areas/practices/admin/practices/WorkspaceExpectation";
import { WorkspacePracticeDefinitionPreview } from "@/areas/practices/admin/practices/WorkspacePracticeDefinitionPreview";
import { WorkspacePracticeFiles } from "@/areas/practices/admin/practices/WorkspacePracticeFiles";
import { WorkspacePracticeForm } from "@/areas/practices/admin/practices/WorkspacePracticeForm";
import { WorkspacePracticeTests } from "@/areas/practices/admin/practices/WorkspacePracticeTests";
import { WorkspaceResetToCatalogDialog } from "@/areas/practices/admin/practices/WorkspaceResetToCatalogDialog";
import { usePracticeCatalogMutations } from "@/areas/practices/hooks/use-practice-catalog-mutations";
import { usePracticeCatalogReset } from "@/areas/practices/hooks/use-practice-catalog-reset";
import { PracticeGuidance } from "@/areas/practices/practice-guidance/PracticeGuidance";
import { PracticePage } from "@/areas/practices/practice-guidance/PracticePage";
import {
	PracticeReviewPeriods,
	practiceReviewPeriod,
} from "@/areas/reviews/admin/practice-reviews/PracticeReviewPeriods";
import { practiceTimeframe } from "@/areas/reviews/practice-profile/practice-level-slots";
import { REVIEW_TIMEFRAMES } from "@/areas/reviews/practice-profile/practice-profile-search";
import { PracticeWorkReviewHistory } from "@/areas/reviews/practice-profile/PracticeWorkReviewHistory";
import {
	SplitLegend,
	WorkspaceSplitBar,
} from "@/areas/reviews/practices-across-the-workspace/WorkspaceSplitBar";
import { PRACTICE_GROUP_STANDING_DEFS } from "@/areas/reviews/vocabulary/practice-group-standing-defs";
import { StandingBasisNote } from "@/areas/reviews/vocabulary/StandingBasisNote";
import { LineTabsLink, LineTabsRail } from "@/components/patterns/details/LineTabsRail";
import { PageBack } from "@/components/patterns/details/PageBack";
import { ConfirmDialog } from "@/components/patterns/forms/ConfirmDialog";
import { ManagePage, ManageButton } from "@/components/patterns/page/ManagePage";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { definitionFor } from "@/components/patterns/status/status-def";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { FeedbackSendingStatus } from "@/components/practice-vocabulary/FeedbackSendingStatus";
import { REVIEWED_BY_LABELS } from "@/components/practice-vocabulary/reviewed-by-defs";
import { Alert, AlertAction, AlertDescription, AlertTitle } from "@/components/ui/alert";
import { Button } from "@/components/ui/button";
import { Checkbox } from "@/components/ui/checkbox";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuItem,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";
import { Field, FieldLabel } from "@/components/ui/field";
import {
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemGroup,
	ItemTitle,
} from "@/components/ui/item";
import { RadioGroup, RadioGroupCard } from "@/components/ui/radio-group";
import { Skeleton } from "@/components/ui/skeleton";
import { useNow } from "@/hooks/use-now";
import { useWorkspaceAccess } from "@/hooks/use-workspace-access";
import { formatDate } from "@/lib/dates";
import { saveBlobFile } from "@/lib/download";
import { ITEM_KIND, itemKindIcon, itemKindLabel } from "@/lib/item-kinds";
import { pageTitle } from "@/lib/page-title";
import { combinePanelStates, type LoadState, panelState, queryLoadState } from "@/lib/panel-state";
import { PRACTICE_DEFINITION_FIELDS } from "@/lib/practice-definition";
import { FEEDBACK_MODE_LABELS } from "@/lib/practice-feedback-mode";
import { isProblemType, problemDetailOf, problemStatusOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";
import { hasMinimumWorkspaceRole } from "@/lib/workspace-roles";
import { InlineAdminPasskey } from "@/routes/-InlineAdminPasskey";
import { resolveWorkspaceMembership } from "@/runtime/auth/guard";
import { inlinePasskey } from "@/runtime/auth/passkey-challenge";

import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { loadedPages, pageContents, offsetPageParams } from "@/runtime/tanstack-query/list-pages";
import { PersonalPracticeHistory, SelectedPracticeResults } from "./-PersonalPracticeHistory";
import { PracticeCatalogUpdate } from "./-PracticeCatalogUpdate";
import {
	usePracticeTest,
	usePracticeEditorReads,
	usePracticePageReads,
	usePracticeReviewPeriods,
	useOwnPracticeResults,
	useOwnPracticeResult,
	useOwnPracticeStanding,
} from "./-workspace-practices-reads";
import { Calibration, SavedComparisons } from "./admin/practices/-Calibration";
import { useRefreshPractices } from "./admin/practices/-refresh-practices";

const TABS = [
	{ key: "guide", label: "Guide" },
	{ key: "feedback", label: "Your feedback" },
	{ key: "workflow", label: "Workflow" },
	{ key: "tests", label: "Tests" },
	{ key: "versions", label: "Versions" },
] as const;
type Tab = (typeof TABS)[number]["key"] | "manage";

const paramsSchema = z.object({
	workspaceSlug: z.string(),
	practiceId: z.string().regex(/^[1-9][0-9]{0,18}$/u),
	practiceTab: z.enum(["feedback", "workflow", "tests", "versions", "manage"]).optional(),
});

// The router decodes unquoted query values as numbers. A bad ID must not select the latest draft.
const versionParam = z
	.union([z.int().positive().transform(String), z.string().regex(/^[1-9][0-9]{0,18}$/u)])
	.optional();

const practiceSearch = z.object({
	manageFrom: z.enum(["feedback", "workflow", "tests", "versions"]).optional().catch(undefined),
	returnTo: z.string().max(2000).optional().catch(undefined),
	version: versionParam,
	feedbackSince: z.enum(REVIEW_TIMEFRAMES).optional().catch(undefined),
	feedbackCard: z.uuid().optional().catch(undefined),
	feedbackView: z.enum(PRACTICE_FEEDBACK_VIEWS).optional().catch(undefined),
	historyResult: z.uuid().optional().catch(undefined),
	historyAgainst: z.uuid().optional().catch(undefined),
	editGuide: z.boolean().optional().catch(undefined),
	compare: z.boolean().optional().catch(undefined),
	matrix: z.boolean().optional().catch(undefined),
	comparisonId: z.uuid().optional().catch(undefined),
	baseline: versionParam,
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
	beforeLoad: async ({ context, params }) => {
		const tab = params.practiceTab;
		if (tab === undefined) {
			return;
		}
		const instanceAdmin = context.administrationWorkspace !== undefined;
		let allowed = !instanceAdmin;
		if (tab !== "feedback") {
			const membership = instanceAdmin
				? undefined
				: await resolveWorkspaceMembership(context.queryClient, params.workspaceSlug);
			allowed = instanceAdmin || hasMinimumWorkspaceRole(membership?.role, "ADMIN");
		}
		if (!allowed) {
			throw redirect({
				to: "/w/$workspaceSlug/practices/$practiceId/{-$practiceTab}",
				params: { workspaceSlug: params.workspaceSlug, practiceId: params.practiceId },
				replace: true,
			});
		}
	},
	staticData: { workspaceAccess: { role: "MEMBER", instanceAdmin: true } },
	remountDeps: ({ params }) => [params.workspaceSlug, params.practiceId],
	head: () => ({ meta: [{ title: pageTitle("Practice") }] }),
	component: PracticeRoute,
});

type PracticeReads = ReturnType<typeof usePracticePageReads>;
type MemberPracticePage = NonNullable<PracticeReads["member"]["data"]>;

function loadPracticePage(state: ReturnType<typeof queryLoadState>) {
	return state.status === "ready" ? { status: "loading" as const } : state;
}

function PracticeRoute() {
	const { workspaceSlug, practiceId, practiceTab } = Route.useParams();
	const search = Route.useSearch();
	const tab = practiceTab ?? "guide";
	const navigate = Route.useNavigate();
	const { isAdmin } = useWorkspaceAccess();
	const canReadOwn = Route.useRouteContext({
		select: (context) => context.workspace !== undefined,
	});
	const reads = usePracticePageReads(
		workspaceSlug,
		practiceId,
		isAdmin,
		canReadOwn,
		tab,
		search.testPage ?? 0,
		search.trial,
		search.version,
	);
	const member = reads.member.isError ? undefined : reads.member.data;
	const admin = isAdmin && !reads.admin.isError ? reads.admin.data : undefined;
	const name = admin?.currentVersion.name ?? member?.practice.name;
	const passkey =
		isAdmin && reads.admin.isError && isProblemType(reads.admin.error, "passkey-required");
	const prompt = passkey ? (
		<InlineAdminPasskey
			onVerified={() => {
				void reads.admin.refetch();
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
						: loadPracticePage(state)
				}
			/>
		);
	}
	if (tab === "manage" && admin) {
		const { manageFrom, ...prior } = search;
		return (
			<ManagePage
				title={`Manage ${name}`}
				width="focused"
				backTo={{
					name,
					render: (
						<Link
							to="/w/$workspaceSlug/practices/$practiceId/{-$practiceTab}"
							params={{ workspaceSlug, practiceId, practiceTab: manageFrom }}
							search={prior}
						/>
					),
				}}
			>
				<PracticeSending
					admin={admin}
					name={name}
					workspaceSlug={workspaceSlug}
					reads={reads}
					go={go}
				/>
			</ManagePage>
		);
	}
	const tabs = (
		<LineTabsRail render={<nav aria-label="Practice" />}>
			<div className="flex flex-wrap gap-x-5 gap-y-1">
				{TABS.filter(
					({ key }) => key === "guide" || (key === "feedback" ? canReadOwn : isAdmin),
				).map(({ key, label }) => (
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
				))}
			</div>
		</LineTabsRail>
	);

	let content: ReactNode = prompt;
	if (tab === "guide") {
		content = (
			<>
				<PracticeGuidePanel
					admin={admin}
					member={member}
					standings={reads.standings.data}
					options={reads.guideOptions.data}
					afterIntro={
						canReadOwn &&
						member && (
							<PrivateGuideHistory
								workspaceSlug={workspaceSlug}
								practiceSlug={member.practice.slug}
								go={go}
							/>
						)
					}
				/>
				{admin && canReadOwn && admin.state !== "DRAFT" && (
					<PracticeReviewHistory workspaceSlug={workspaceSlug} practiceSlug={admin.slug} />
				)}
				{admin && (
					<PracticeGuideEditor
						admin={admin}
						workspaceSlug={workspaceSlug}
						workflowRead={reads.workflow}
						startEditing={search.editGuide === true}
						go={go}
					/>
				)}
			</>
		);
	} else if (tab === "feedback" && canReadOwn && (admin || member)) {
		content = (
			<PracticeFeedbackPanel
				workspaceSlug={workspaceSlug}
				practiceId={practiceId}
				practiceSlug={admin?.slug ?? member?.practice.slug ?? ""}
				member={member}
			/>
		);
	} else if (tab !== "feedback" && admin !== undefined) {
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
				actions:
					admin && tab !== "manage" ? (
						<ManageButton
							render={
								<Link
									to="/w/$workspaceSlug/practices/$practiceId/{-$practiceTab}"
									params={{ workspaceSlug, practiceId, practiceTab: "manage" }}
									search={{ ...search, manageFrom: tab === "guide" ? undefined : tab }}
								/>
							}
						/>
					) : undefined,
				adminFacts: admin && (
					<PracticeFacts
						admin={admin}
						workspaceSlug={workspaceSlug}
						practiceId={practiceId}
						workflow={workflow}
						tab={tab}
						go={go}
					/>
				),
			}}
		/>
	);
}

function PracticeFacts({
	admin,
	workspaceSlug,
	practiceId,
	workflow,
	tab,
	go,
}: {
	admin: Practice;
	workspaceSlug: string;
	practiceId: string;
	workflow: PracticeReads["workflow"]["data"];
	tab: Tab;
	go: GoToTab;
}) {
	return (
		<div className="flex flex-wrap items-center gap-x-4 gap-y-2 text-sm text-muted-foreground">
			<span>
				{admin.state === "DRAFT" ? "Draft" : `Version ${admin.currentVersion.number} · In use`}
			</span>
			<span>
				Sending <strong className="text-foreground">{practiceSendingLabel(admin)}</strong>
			</span>
			<InlineLink
				render={
					<Link
						to="/w/$workspaceSlug/practices/calibration"
						params={{ workspaceSlug }}
						search={{ practiceId }}
					/>
				}
			>
				Calibration
			</InlineLink>
			{workflow?.candidate?.status &&
				workflow.candidate.status.state !== "IN_USE" &&
				tab !== "versions" && (
					<Button
						variant="outline"
						size="sm"
						onClick={() => {
							void go("versions");
						}}
					>
						Compare version {workflow.candidate.number}
					</Button>
				)}
		</div>
	);
}
function PracticeGuidePanel({
	admin,
	member,
	standings,
	options,
	afterIntro,
}: {
	afterIntro: ReactNode;
	admin: Practice | undefined;
	member: MemberPracticePage | undefined;
	standings: PracticeReads["standings"]["data"];
	options: PracticeReads["guideOptions"]["data"];
}) {
	const definition = admin?.currentVersion.definition;
	const guidance = definition?.guidance ?? member?.guidance;
	const practiceSlug = admin?.slug ?? member?.practice.slug;
	const reviewedBy = definition?.reviewedBy.by ?? member?.practice.reviewedBy;
	const kind = admin?.kind ?? member?.practice.kind;
	const WorkIcon = itemKindIcon(kind);
	const standing = standings?.groups
		.flatMap((group) => group.practices)
		.find((practice) => practice.practiceSlug === practiceSlug);
	const split = standing?.split;

	const useFullDefinition = definition != null && options !== undefined && admin !== undefined;
	const basicGuide = guidance && practiceSlug !== undefined && (
		<PracticeGuidance
			headingLevel={2}
			afterIntro={afterIntro}
			words={guidance}
			guidance={{ status: "ready", practiceSlug, guide: guidance.guide, visual: guidance.visual }}
		/>
	);
	return (
		<>
			{admin === undefined && member?.practice.sendsFeedback === false && (
				<p className="text-sm text-muted-foreground">
					Automatic feedback is off for this practice.
				</p>
			)}
			{useFullDefinition ? (
				<WorkspacePracticeDefinitionPreview
					slug={admin.slug}
					afterIntro={afterIntro}
					version={admin.currentVersion.number}
					kind={admin.kind}
					definition={definition}
					options={options}
				/>
			) : (
				basicGuide
			)}
			{!useFullDefinition && (
				<Section title="Review method">
					<dl className="grid gap-x-4 gap-y-2 text-sm sm:grid-cols-[auto_1fr]">
						{kind !== undefined && (
							<>
								<dt className="text-muted-foreground">Work</dt>
								<dd className="inline-flex items-center gap-2">
									<WorkIcon aria-hidden className="size-4" />
									{itemKindLabel(kind)}
								</dd>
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
			)}
			{split && split.people > 0 && (
				<Section title="In this workspace">
					<SplitLegend scope="practice" />
					<div className="max-w-sm">
						<WorkspaceSplitBar split={split} yourStanding={standing.yourStanding ?? undefined} />
					</div>
					{standing.yourBasis && <StandingBasisNote basis={standing.yourBasis} />}
				</Section>
			)}
		</>
	);
}

function PrivateGuideHistory({
	workspaceSlug,
	practiceSlug,
	go,
}: {
	workspaceSlug: string;
	practiceSlug: string;
	go: GoToTab;
}) {
	const history = useOwnPracticeResults(workspaceSlug, practiceSlug);
	const latest = pageContents(loadedPages(history.data)).slice(0, 3);
	const newest = useOwnPracticeResult(workspaceSlug, latest[0]?.id);
	if (latest.length === 0) {
		return null;
	}
	return (
		<>
			{newest.isSuccess && newest.data.id === latest[0]?.id && (
				<Section
					title="Your latest work"
					description={newest.data.item.title ?? newest.data.item.label}
				>
					<ReviewResultDetails result={newest.data} />
				</Section>
			)}
			<PracticeWorkReviewHistory
				state={{ status: "ready", results: latest }}
				feedback={[]}
				onSelect={(id) => {
					void go("feedback", { historyResult: id });
				}}
				more={
					<Button
						variant="outline"
						onClick={() => {
							void go("feedback");
						}}
					>
						See your full history
					</Button>
				}
			/>
		</>
	);
}

function PracticeReviewHistory({
	workspaceSlug,
	practiceSlug,
}: {
	workspaceSlug: string;
	practiceSlug: string;
}) {
	const { previous, current } = usePracticeReviewPeriods(workspaceSlug);
	const load = combinePanelStates([queryLoadState(previous), queryLoadState(current)]);
	return (
		<>
			<PracticeReviewPeriods
				workspaceSlug={workspaceSlug}
				practiceSlug={practiceSlug}
				state={
					load.status === "ready" && previous.data && current.data
						? {
								status: "ready",
								previous: practiceReviewPeriod(previous.data, practiceSlug),
								current: practiceReviewPeriod(current.data, practiceSlug),
							}
						: loadPracticePage(load)
				}
			/>
			<TeachingCases workspaceSlug={workspaceSlug} practiceSlug={practiceSlug} />
		</>
	);
}

function TeachingCases({
	workspaceSlug,
	practiceSlug,
}: {
	workspaceSlug: string;
	practiceSlug: string;
}) {
	const params = { workspaceSlug };
	const recent = useQuery(
		listReviewResultsOptions({
			path: params,
			query: {
				practiceSlug,
				outcome: ["NOT_MET"],
				markedIncorrect: false,
				sort: "NEWEST",
				size: 3,
			},
		}),
	);
	const first = recent.data?.content[0];
	const detail = useQuery({
		...getReviewResultOptions({ path: { workspaceSlug, resultId: first?.id ?? "" } }),
		enabled: first !== undefined,
	});
	const latest =
		detail.isSuccess && detail.data.id === first?.id && detail.data.markedIncorrectAt === null
			? detail.data
			: undefined;
	const problem = latest?.problems[0];
	return (
		<Section
			title="Recent work that did not meet the practice"
			actions={
				<div className="flex flex-wrap gap-3">
					<InlineLink
						render={
							<Link
								to="/w/$workspaceSlug/admin/practices/reviews/results"
								params={params}
								search={{ practiceSlug }}
							/>
						}
					>
						All results
					</InlineLink>
					<InlineLink
						render={
							<Link
								to="/w/$workspaceSlug/admin/practices/reviews/problems"
								params={params}
								search={{ practiceSlug }}
							/>
						}
					>
						Problems
					</InlineLink>
				</div>
			}
		>
			{recent.isError && (
				<QueryErrorAlert
					title="We could not load recent results"
					error={recent.error}
					pending={recent.isFetching}
					onRetry={() => {
						void recent.refetch();
					}}
				/>
			)}
			{recent.isPending && <Skeleton className="h-16 w-full" />}
			{recent.isSuccess && recent.data.content.length === 0 && (
				<p className="text-sm text-muted-foreground">No matching results</p>
			)}
			{recent.isSuccess &&
				recent.data.content.map((item) => (
					<div key={item.id} className="space-y-2 text-sm">
						<InlineLink
							render={
								<Link
									to="/w/$workspaceSlug/admin/practices/reviews/results"
									params={params}
									search={{ practiceSlug, detail: [detailStackKey(resultLevel(item.id))] }}
								/>
							}
						>
							{item.item.title ?? item.item.label}
						</InlineLink>
						{item.id === latest?.id && (
							<>
								{problem && <p>{problem.summary}</p>}
								{problem && problem.citations.length > 0 && (
									<ResultEvidence citations={problem.citations} hidden={latest.evidenceHidden} />
								)}
								{problem?.nextStep != null && <p>{problem.nextStep}</p>}
								{problem && <WrittenByHephaestusNote />}
							</>
						)}
					</div>
				))}
		</Section>
	);
}
function PracticeGuideEditor({
	admin,
	workspaceSlug,
	workflowRead,
	startEditing,
	go,
}: {
	admin: Practice;
	workspaceSlug: string;
	workflowRead: PracticeReads["workflow"];
	startEditing: boolean;
	go: GoToTab;
}) {
	const [editing, setEditing] = useState(startEditing);
	const [seed, setSeed] = useState<{
		version: PracticeVersion;
		baseVersionId: string | undefined;
		expectedVersionId: string;
	}>();
	const [reloading, setReloading] = useState(false);
	const change = usePracticeChange(workspaceSlug);
	const dismiss = () => {
		setEditing(false);
		setSeed(undefined);
		change.reset();
	};
	const reads = usePracticeEditorReads(workspaceSlug, editing);
	if (!editing) {
		return (
			<Button variant="outline" className="self-start" onClick={() => setEditing(true)}>
				Edit guide and details
			</Button>
		);
	}
	const { definition, groups } = reads;
	const failure = [definition, groups, workflowRead].find(
		(query) => query.isError && query.data === undefined,
	);
	const workflow = workflowRead.data;
	if (failure) {
		return <PracticePartState state={queryLoadState(failure)} title="Couldn’t load the editor" />;
	}
	if (definition.data === undefined || groups.data === undefined || workflow === undefined) {
		return <Skeleton className="h-28 w-full" />;
	}
	const seedFor = (read: NonNullable<PracticeReads["workflow"]["data"]>) => ({
		version: read.candidate ?? read.current ?? admin.currentVersion,
		baseVersionId: read.candidate?.id,
		expectedVersionId: read.expectedVersionId,
	});
	const draft = seed ?? seedFor(workflow);
	if (seed === undefined) {
		setSeed(draft);
	}
	const stale = isProblemType(change.error, "practice-version-changed");
	async function loadLatest() {
		setReloading(true);
		try {
			const latest = await workflowRead.refetch({ throwOnError: true });
			if (latest.data !== undefined) {
				setSeed(seedFor(latest.data));
				change.reset();
			}
		} catch (error) {
			toast.error("Couldn’t load the latest version", { description: problemDetailOf(error) });
		}
		setReloading(false);
	}
	const path = { workspaceSlug, practiceSlug: admin.slug };
	return (
		<Section title="Edit guide and details">
			<WorkspacePracticeForm
				key={`${draft.expectedVersionId}:${draft.version.id}`}
				mode="edit"
				lockGroup
				workspaceSlug={workspaceSlug}
				initialData={{ ...admin, currentVersion: draft.version }}
				groups={groups.data}
				definitionOptions={definition.data}
				pending={change.isPending || reloading}
				notice={
					stale && (
						<Alert variant="destructive">
							<AlertTitle>Someone saved a newer version</AlertTitle>
							<AlertDescription>
								Keep editing here or load the latest version and discard these edits.
							</AlertDescription>
							<AlertAction>
								<Button
									variant="outline"
									pending={reloading}
									onClick={() => {
										void loadLatest();
									}}
								>
									Load latest version
								</Button>
							</AlertAction>
						</Alert>
					)
				}
				cancel={
					<Button variant="ghost" onClick={dismiss}>
						Cancel
					</Button>
				}
				onSubmit={async (request) => {
					await change.mutateAsync(async () => {
						await savePracticeDraft({
							path,
							...inlinePasskey,
							body: {
								definition: request.definition,
								baseVersionId: draft.baseVersionId,
								expectedVersionId: draft.expectedVersionId,
							},
							throwOnError: true,
						});
					});
					dismiss();
					await go("versions");
				}}
			/>
		</Section>
	);
}

function PracticeFeedbackPanel({
	workspaceSlug,
	practiceId,
	practiceSlug,
	member,
}: {
	workspaceSlug: string;
	practiceId: string;
	practiceSlug: string;
	member: MemberPracticePage | undefined;
}) {
	const navigate = Route.useNavigate();
	const { feedbackSince, feedbackCard, feedbackView, historyResult, historyAgainst } =
		Route.useSearch();
	const view = feedbackCard === undefined ? (feedbackView ?? "history") : "feedback";
	const now = useNow();
	const group = member?.practice.group;
	const feedback = usePracticePageFeedback({
		workspaceSlug,
		practiceId,
		groups: group ? [group] : [],
	});
	const history = useOwnPracticeResults(workspaceSlug, practiceSlug);
	const ownStanding = useOwnPracticeStanding(workspaceSlug, practiceSlug);
	const setSearch = (fields: TabSearch) => {
		void navigate({
			search: (previous) => ({ ...previous, ...fields }),
			replace: true,
			resetScroll: false,
		});
	};
	const timeframe = practiceTimeframe(now, feedbackSince, (value) => {
		setSearch({ feedbackSince: value, historyResult: undefined, historyAgainst: undefined });
	});
	const shown = withinTimeframe(
		feedbackCardsOf(feedback.cards, practiceSlug),
		timeframe.since,
		feedbackCard,
	);
	const results = pageContents(loadedPages(history.data)).filter(
		(result) =>
			result.practiceSlug === practiceSlug &&
			(timeframe.since === undefined || result.recordedAt >= timeframe.since),
	);
	const select = (id: string, next: PracticeFeedbackView = view) => {
		setSearch({
			feedbackCard: undefined,
			feedbackView: next,
			historyResult: id,
			historyAgainst: undefined,
		});
	};
	return (
		<Section title="Your feedback" description="Only you">
			{ownStanding && (
				<div className="flex flex-wrap items-center gap-2 text-sm">
					<span>Your standing</span>
					<StatusBadge def={definitionFor(PRACTICE_GROUP_STANDING_DEFS, ownStanding.standing)} />
					{ownStanding.basis && <StandingBasisNote basis={ownStanding.basis} />}
				</div>
			)}
			{timeframe.control}
			<Tabs
				value={view}
				onValueChange={(next) =>
					setSearch({ feedbackCard: undefined, feedbackView: next ?? undefined })
				}
			>
				<TabsList aria-label="Your practice history">
					<TabsTrigger value="history">History</TabsTrigger>
					<TabsTrigger value="feedback">Feedback</TabsTrigger>
					<TabsTrigger value="observations">Observations</TabsTrigger>
				</TabsList>
				<TabsContent value={view}>
					<PersonalPracticeHistory
						view={view}
						state={queryLoadState(history)}
						results={results}
						feedback={feedback.historyFeedback}
						selected={historyResult}
						onSelect={select}
						more={
							history.hasNextPage && (
								<Button
									variant="outline"
									pending={history.isFetchingNextPage}
									onClick={() => {
										void history.fetchNextPage();
									}}
								>
									Load earlier reviews
								</Button>
							)
						}
					>
						{historyResult !== undefined && (
							<SelectedPracticeResults
								{...{ workspaceSlug, practiceId, practiceSlug, results }}
								firstId={historyResult}
								secondId={historyAgainst}
								onCompare={(id) => setSearch({ historyAgainst: id })}
							/>
						)}
					</PersonalPracticeHistory>
					{view === "feedback" && feedback.state.status === "ready" && (
						<PracticeFeedbackSection
							feedback={shown}
							ratingProps={feedback.ratingProps}
							renderCopy={(feedbackId) => (
								<OwnFeedbackCopy {...{ workspaceSlug, feedbackId, practiceId }} />
							)}
							markedFeedbackId={feedbackCard}
							onFeedbackArrivalShown={() =>
								setSearch({ feedbackCard: undefined, feedbackView: "feedback" })
							}
							onShowAllTime={shown.hiddenByTime ? timeframe.onShowAllTime : undefined}
							onOpenObservation={(_slug, work) => select(work.observationId, "observations")}
						/>
					)}
					{view === "feedback" && feedback.state.status !== "ready" && (
						<PracticePartState state={feedback.state} title="Couldn’t load your feedback" />
					)}
				</TabsContent>
			</Tabs>
		</Section>
	);
}

function usePracticeChange(workspaceSlug: string) {
	const refresh = useRefreshPractices(workspaceSlug);
	return useMutation({
		mutationFn: async (operation: () => Promise<unknown>) => operation(),
		onSuccess: refresh,
		onError: async (error) => {
			toast.error("Couldn’t save the practice", { description: problemDetailOf(error) });
			if (problemStatusOf(error) === 412) {
				await refresh();
			}
		},
	});
}

function latestPreviewTrial(practice: Practice, reads: PracticeReads) {
	return (
		practice.currentVersion.status?.lastTrialId ?? reads.workflow.data?.current?.status?.lastTrialId
	);
}

function practiceSendingLabel(practice: Practice) {
	if (!practice.sendingDecided) {
		return "Not sending yet";
	}
	const { override, effective } = practice.feedbackMode;
	return override === null ? "Workspace default" : FEEDBACK_MODE_LABELS[effective];
}

function PracticeSending({
	admin,
	workspaceSlug,
	name,
	reads,
	go,
}: {
	admin: Practice;
	workspaceSlug: string;
	name: string;
	reads: PracticeReads;
	go: GoToTab;
}) {
	const [sending, setSending] = useState(false);
	const [choice, setChoice] = useState<"follow" | "send">("follow");
	const [stop, setStop] = useState(false);
	const [deleting, setDeleting] = useState(false);
	const navigate = Route.useNavigate();
	const change = usePracticeChange(workspaceSlug);
	const path = { workspaceSlug, practiceSlug: admin.slug };
	const setMode = (mode: FeedbackMode | null, workCopyEnabled?: boolean) =>
		change.mutate(async () =>
			setPracticeFeedbackMode({
				path,
				...inlinePasskey,
				body: { feedbackMode: mode, workCopyEnabled },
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

	const defaults = reads.feedbackMode.data;
	const deliveryStatus = reads.settings.data?.deliveryStatus;
	const workspaceSends = defaults?.defaultMode === "AUTOMATIC";
	const latestTrialId = latestPreviewTrial(admin, reads);
	const mayStart = defaults !== undefined && deliveryStatus !== undefined;
	const preview = usePracticeTest(workspaceSlug, sending ? latestTrialId : undefined);
	const startSending = () => {
		setChoice(workspaceSends ? "follow" : "send");
		setSending(true);
	};
	const deleteSelected = () => {
		const remove = admin.state === "DRAFT" ? deletePracticeDraft : deletePractice;
		change.mutate(async () => {
			await remove({
				path,
				headers: { ...inlinePasskey.headers, "If-Match": admin.etag },
				throwOnError: true,
			});
			await navigate({
				to: "/w/$workspaceSlug/practices",
				params: { workspaceSlug },
				search: { view: "workspace" },
				replace: true,
			});
		});
	};
	let actions: ReactNode = null;
	if (admin.state === "STOPPED") {
		actions = (
			<Button
				pending={change.isPending}
				disabled={reads.workflow.data?.current?.status?.blockedReason !== undefined}
				onClick={() => setState("ACTIVE")}
			>
				Resume practice
			</Button>
		);
	} else if (admin.state === "ACTIVE" && admin.feedbackMode.effective === "AUTOMATIC") {
		actions = (
			<Button variant="outline" pending={change.isPending} onClick={() => setMode("OFF")}>
				Stop sending
			</Button>
		);
	} else if (admin.state === "ACTIVE") {
		actions = (
			<>
				<Button disabled={!mayStart} pending={change.isPending} onClick={startSending}>
					<SendIcon aria-hidden />
					Start sending
				</Button>
				{!admin.sendingDecided && (
					<Button variant="ghost" disabled={change.isPending} onClick={() => setMode("OFF")}>
						Keep feedback off
					</Button>
				)}
			</>
		);
	}
	return (
		<div className="flex flex-wrap items-center gap-x-4 gap-y-2 text-sm text-muted-foreground">
			<span>
				{admin.state === "DRAFT" ? "Draft" : `Version ${admin.currentVersion.number} · In use`}
			</span>
			<span>
				Sending <strong className="text-foreground">{practiceSendingLabel(admin)}</strong>
			</span>
			{actions}
			{admin.state === "ACTIVE" && (
				<DropdownMenu>
					<DropdownMenuTrigger
						render={<Button variant="ghost" size="icon-sm" aria-label="Practice actions" />}
					>
						<EllipsisIcon aria-hidden />
					</DropdownMenuTrigger>
					<DropdownMenuContent>
						<DropdownMenuItem onSelect={() => setStop(true)}>Stop practice</DropdownMenuItem>
					</DropdownMenuContent>
				</DropdownMenu>
			)}
			{deliveryStatus !== undefined && defaults !== undefined && admin.state === "ACTIVE" && (
				<span className="basis-full">
					<FeedbackSendingStatus
						deliveryStatus={deliveryStatus}
						settings={{
							defaultFeedbackMode: defaults.defaultMode,
							workCopyEnabled: defaults.defaultWorkCopyEnabled,
						}}
						practice={admin.feedbackMode}
						sendingDecided={admin.sendingDecided}
					/>
				</span>
			)}

			<ConfirmDialog
				subject={sending ? name : null}
				title={(practice) => `Start sending for ${practice}?`}
				description={
					deliveryStatus === "PAUSED"
						? "This practice can send feedback when the workspace resumes delivery."
						: "New reviews can send feedback."
				}

				details={() => (
					<div className="space-y-3">
						{latestTrialId === undefined ? (
							<p className="text-sm text-muted-foreground">
								No test preview available for this version
							</p>
						) : (
							<TrialResult
								title="Preview from the latest test"
								result={panelState(preview, (trial) => ({ status: "ready" as const, trial }))}
							/>
						)}
						<Button
							variant="outline"
							onClick={() => {
								setSending(false);
								void go("tests", { trial: latestTrialId });
							}}
						>
							Open tests
						</Button>
						<RadioGroup
							aria-label="Sending mode"
							value={choice}
							onValueChange={(value) => {
								setChoice(value);
							}}
						>
							<RadioGroupCard value="follow" disabled={!workspaceSends}>
								Use workspace default
							</RadioGroupCard>
							<RadioGroupCard value="send">Send after reviews of this practice</RadioGroupCard>
						</RadioGroup>
					</div>
				)}
				confirmLabel="Start sending"
				confirmVariant="default"
				onConfirm={() => setMode(choice === "follow" ? null : "AUTOMATIC")}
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
			{admin.state === "ACTIVE" &&
				admin.feedbackMode.effective === "AUTOMATIC" &&
				admin.feedbackMode.override !== null &&
				defaults?.defaultMode === "AUTOMATIC" && (
					<Button
						size="sm"
						variant="ghost"
						pending={change.isPending}
						onClick={() => setMode(null)}
					>
						Use workspace default
					</Button>
				)}
			{admin.state === "ACTIVE" &&
				admin.feedbackMode.override === "AUTOMATIC" &&
				defaults?.defaultWorkCopyEnabled === true && (
					<Button
						size="sm"
						variant="ghost"
						pending={change.isPending}
						onClick={() => setMode("AUTOMATIC", !admin.feedbackMode.workCopyEnabled)}
					>
						{admin.feedbackMode.workCopyEnabled ? "Stop posting on the work" : "Post on the work"}
					</Button>
				)}

			<Button size="sm" variant="ghost" onClick={() => setDeleting(true)}>
				{admin.state === "DRAFT" ? "Delete draft" : "Delete practice"}
			</Button>
			<ConfirmDialog
				subject={deleting ? name : null}
				title={(practice) => `Delete ${practice}?`}
				description={
					admin.state === "DRAFT"
						? "This deletes the saved draft and its tests."
						: "You can delete a practice that has no reviews or tests."
				}
				confirmLabel={admin.state === "DRAFT" ? "Delete draft" : "Delete practice"}
				onConfirm={deleteSelected}
				onClose={() => setDeleting(false)}
			/>
		</div>
	);
}

function practiceVersions(admin: Practice, workflow: PracticeWorkflow | undefined) {
	// The list omits the version status. Use the workflow’s status only for the same version.
	const current =
		[workflow?.current, workflow?.candidate].find(
			(version) => version?.id === admin.currentVersion.id,
		) ?? admin.currentVersion;
	const candidate = workflow?.candidate ?? (admin.state === "DRAFT" ? current : undefined);
	return { current, candidate };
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
	const download = useMutation({
		mutationFn: async () => {
			const { data } = await downloadPracticeFiles({
				path,
				...inlinePasskey,
				parseAs: "blob",
				throwOnError: true,
			});
			if (!(data instanceof Blob)) {
				throw new Error("The download didn’t return a ZIP archive.");
			}
			saveBlobFile(data, `${admin.slug}.zip`);
		},
		onError: () => toast.error("Couldn’t download the practice. Try again."),
	});
	const change = usePracticeChange(workspaceSlug);
	const { current, candidate } = practiceVersions(admin, workflow);
	if (tab === "tests" && search.version === undefined && workflow === undefined) {
		return (
			<PracticePartState
				state={queryLoadState(reads.workflow)}
				title="Couldn’t load the workflow"
			/>
		);
	}
	if (tab === "tests") {
		const target =
			search.version === undefined
				? (candidate ?? current)
				: [current, candidate, ...(reads.versions.data ?? [])].find(
						(version) => version?.id === search.version,
					);
		if (!target) {
			return <MissingTestVersion reads={reads} go={go} />;
		}
		return (
			<PracticeTestsPanel
				key={[target.id, search.startTest, search.compare, search.comparisonId, search.matrix].join(
					"-",
				)}
				practiceId={admin.id}
				kind={admin.kind}
				workspaceSlug={workspaceSlug}
				name={name}
				slug={admin.slug}
				reads={reads}
				search={search}
				target={target}
				current={current}
				go={go}
			/>
		);
	}
	if (workflow === undefined) {
		return (
			<PracticePartState
				state={queryLoadState(reads.workflow)}
				title={tab === "versions" ? "Couldn’t load versions" : "Couldn’t load the workflow"}
			/>
		);
	}
	if (tab === "versions" && search.version !== undefined && candidate?.id !== search.version) {
		return (
			<Section title="Version unavailable">
				<Button
					variant="outline"
					onClick={() => {
						void go("versions");
					}}
				>
					All versions
				</Button>
			</Section>
		);
	}
	const setup = workflowPreview(workflow, {
		onSave: (edit) =>
			change.mutate(async () => {
				const { expectedVersionId } = workflow;
				const body =
					"files" in edit
						? { ...edit, expectedVersionId }
						: { ...edit, expectedVersionId, baseVersionId: candidate?.id ?? workflow.current?.id };
				const { data } = await savePracticeDraft({
					path,
					body,
					...inlinePasskey,
					throwOnError: true,
				});
				const saved = data.find((row) => row.slug === admin.slug);
				if (!saved) {
					throw new Error("The updated version is unavailable.");
				}
				for (const row of data) {
					for (const warning of row.warnings) {
						if (warning.message !== undefined) {
							toast.warning(warning.message);
						}
					}
				}
				await go("versions", { version: saved.versionId });
			}),
		onPublish: (targets, confirmNotTested) =>
			change.mutate(async () =>
				publishPracticeVersions({
					path,
					...inlinePasskey,
					body: { targets, confirmNotTested },
					throwOnError: true,
				}),
			),
		onUse: (targets) =>
			change.mutate(async () => {
				await putPracticeVersionsInUse({
					path,
					...inlinePasskey,
					body: { targets },
					throwOnError: true,
				});
				await go("versions");
			}),
	});
	if (tab === "workflow") {
		const refusal = workflowRefusal(change.error, () => {
			void reads.workflow.refetch().then((result) => {
				if (result.isSuccess) {
					change.reset();
				}
			});
		});
		const customCheck =
			(candidate ?? workflow.current)?.definition?.script != null ||
			(candidate ?? workflow.current)?.status?.workflow.kind === "PACKAGE";
		return (
			<>
				<WorkspacePracticeWorkflow
					state={{
						...setup,
						status: "ready",
						pending: change.isPending || reads.workflow.isFetching,
						candidate: null,
						refusal,
					}}
				/>
				{reads.files.isSuccess ? (
					<WorkspacePracticeFiles
						files={reads.files.data}
						pending={change.isPending || download.isPending}
						onSave={
							candidate === undefined && !customCheck
								? async (filename, source) => {
										try {
											await change.mutateAsync(async () =>
												savePracticeDraft({
													path,
													...inlinePasskey,
													body: {
														expectedVersionId: workflow.expectedVersionId,
														files: { ...reads.files.data, [filename]: source },
													},
													throwOnError: true,
												}),
											);
											await go("versions");
											return true;
										} catch {
											return false;
										}
									}
								: undefined
						}
						onDownload={admin.state === "DRAFT" ? undefined : () => download.mutate()}
					/>
				) : (
					<PracticePartState
						state={queryLoadState(reads.files)}
						title="Couldn’t load workflow files"
					/>
				)}
			</>
		);
	}
	return (
		<>
			<PracticeVersionsPanel
				shared={setup.shared.length > 0 ? setup.candidate : null}
				key={candidate?.id ?? current.id}
				admin={admin}
				workspaceSlug={workspaceSlug}
				candidate={candidate}
				workflow={workflow}
				history={reads.versions}
				go={go}
			/>
			<PracticeCatalogUpdate workspaceSlug={workspaceSlug} practiceSlug={admin.slug} />
			<PracticeCatalogOrigin workspaceSlug={workspaceSlug} practice={admin} />
		</>
	);
}

function PracticeCatalogOrigin({
	workspaceSlug,
	practice,
}: {
	workspaceSlug: string;
	practice: Practice;
}) {
	const catalog = usePracticeCatalogMutations(workspaceSlug);
	const refresh = useRefreshPractices(workspaceSlug);
	const reset = usePracticeCatalogReset({
		workspaceSlug,
		groups: undefined,
		practices: [practice],
		mutations: catalog,
		onReset: refresh,
	});
	return (
		<>
			<CatalogOriginNote
				origin={practice.catalogOrigin}
				kind="practice"
				action={
					canResetToCatalog(practice.catalogOrigin) && (
						<Button
							size="sm"
							variant="outline"
							onClick={() => reset.open({ kind: "practice", slug: practice.slug })}
						>
							Reset to catalog
						</Button>
					)
				}
			/>
			<WorkspaceResetToCatalogDialog
				open={reset.target !== null}
				onOpenChange={(open) => {
					if (!open) {
						reset.close();
					}
				}}
				name={reset.name}
				state={reset.state}
				pending={catalog.resetPractice.isPending}
				stale={reset.stale}
				onConfirm={reset.confirm}
			/>
		</>
	);
}

function MissingTestVersion({ reads, go }: { reads: PracticeReads; go: GoToTab }) {
	if (!reads.versions.isSuccess) {
		return (
			<PracticePartState state={queryLoadState(reads.versions)} title="Couldn’t load versions" />
		);
	}
	return (
		<div className="space-y-3">
			<p>The selected versions are unavailable for this test.</p>
			<Button
				variant="outline"
				onClick={() => {
					void go("tests");
				}}
			>
				Back to tests
			</Button>
		</div>
	);
}

function useTestWork(workspaceSlug: string, kind: string, search: TabSearch, hasResult: boolean) {
	const allowUrl = kind === ITEM_KIND.pullRequest || kind === ITEM_KIND.issue;
	const supportsWork = allowUrl || kind === ITEM_KIND.pullRequestReview;
	const choosing =
		supportsWork &&
		search.startTest === true &&
		search.comparisonId === undefined &&
		search.matrix !== true &&
		!hasResult;

	const [selected, select] = useState<string>();
	const items = useInfiniteQuery({
		...listReviewItemsInfiniteOptions({
			path: { workspaceSlug },
			query: { itemKind: kind, size: 25 },
		}),
		...offsetPageParams,
		enabled: choosing,
	});
	const available = items.isSuccess
		? pageContents(loadedPages(items.data)).filter(
				(item) => item.removedAt === undefined && item.kind === kind,
			)
		: [];
	const chosen = available.find((item) => item.id === selected);
	const fallback = allowUrl && selected === undefined ? undefined : null;
	const work = chosen ? { itemId: chosen.id, label: workLabel(chosen) } : fallback;
	const picker = choosing && (
		<PracticeTestWork
			allowUrl={allowUrl}
			selected={selected}
			onSelect={select}
			state={panelState(items, () => ({
				status: "ready" as const,
				items: available,
				pending: items.isFetchingNextPage,
				onMore: items.hasNextPage
					? () => {
							void items.fetchNextPage();
						}
					: undefined,
			}))}
		/>
	);
	return { supportsWork, choosing, work, picker };
}
function PracticeTestsPanel({
	practiceId,
	kind,
	workspaceSlug,
	slug,
	name,
	target,
	reads,
	search,
	current,
	go,
}: {
	workspaceSlug: string;
	slug: string;
	name: string;
	kind: string;
	practiceId: string;
	target: PracticeVersion;
	current: PracticeVersion;
	reads: PracticeReads;
	search: TabSearch;
	go: GoToTab;
}) {
	const page = search.testPage ?? 0;
	const [source, chooseSource] = useState<"live" | "saved">("live");
	const test = useWorkflowTest(workspaceSlug, slug, target.id);
	const { supportsWork, choosing, work, picker } = useTestWork(
		workspaceSlug,
		kind,
		search,
		test.result !== undefined,
	);
	const live = choosing && source === "live" && search.compare !== true;
	if (search.startTest === true) {
		const selectionOf = ({ id, number, status, name: versionName }: PracticeVersion) => ({
			title: status
				? `Version ${number} · ${versionStatus[status.state].label}`
				: `Version ${number}`,
			versionId: id,
			practiceSlug: slug,
			name: versionName ?? name,
		});
		const selection = selectionOf(target);
		const baseline =
			search.baseline === undefined || search.baseline === current.id
				? current
				: reads.versions.data?.find(({ id }) => id === search.baseline);
		if (!baseline || (search.compare === true && baseline.id === target.id)) {
			return <MissingTestVersion reads={reads} go={go} />;
		}
		const pair = search.compare === true && target.id !== baseline.id;
		const decision =
			target.id === current.id ? undefined : (
				<Button
					variant="outline"
					onClick={() => {
						void go("versions", { version: target.id });
					}}
				>
					Review version {target.number}
				</Button>
			);
		if (pair && search.matrix === true) {
			return (
				<SavedComparisons
					workspaceSlug={workspaceSlug}
					practiceId={practiceId}
					versions={[selectionOf(baseline), selection]}
					actions={decision}
					onBack={() => {
						void go("tests", {
							startTest: true,
							compare: true,
							version: target.id,
							baseline: baseline.id,
						});
					}}
				/>
			);
		}
		return (
			<>
				<Button
					variant="ghost"
					onClick={() => {
						void go("tests");
					}}
				>
					Back to tests
				</Button>
				{pair && (
					<Button
						variant="outline"
						onClick={() => {
							void go("tests", {
								startTest: true,
								compare: true,
								matrix: true,
								version: target.id,
								baseline: baseline.id,
							});
						}}
					>
						Compare saved cases
					</Button>
				)}
				{!supportsWork && search.comparisonId === undefined && (
					<p className="text-sm">Tests cannot read this kind of work yet.</p>
				)}
				{choosing && search.compare !== true && !test.pending && (
					<FilterToggle
						label="Test on"
						value={source}
						options={[
							{ value: "live", label: "Current work" },
							{ value: "saved", label: "Saved case" },
						]}
						onChange={chooseSource}
					/>
				)}
				{live && !test.pending && picker}
				{test.result && <WorkspaceWorkflowTest {...test} work={work ?? undefined} />}
				{live && work !== null && (
					<Section title={selection.title} description={selection.name}>
						<WorkspaceWorkflowTest {...test} work={work} />
					</Section>
				)}
				{!live && !test.result && (
					<Calibration
						practiceId={practiceId}
						workPicker={picker}
						work={work}
						key={[slug, baseline.id, target.id, search.compare].join("-")}
						workspaceSlug={workspaceSlug}
						comparison={{
							id: search.comparisonId,
							onChange: async (comparisonId) => {
								await go("tests", {
									startTest: true,
									compare: search.compare,
									comparisonId,
									version: target.id,
									baseline: baseline.id,
								});
							},
						}}
						versions={pair ? [selectionOf(baseline), selection] : [selection]}
					/>
				)}
				{(test.result !== undefined || search.comparisonId !== undefined) && decision}
			</>
		);
	}
	return (
		<WorkspacePracticeTests
			state={panelState(reads.tests, (answer) => ({
				status: "ready" as const,
				tests: answer.content,
				hasNext: answer.page + 1 < answer.totalPages,
			}))}
			page={page}
			onPageChange={(nextPage) => {
				void go("tests", { testPage: nextPage });
			}}
			onStart={() => {
				void go("tests", { version: target.id, startTest: true });
			}}
			onOpen={(trial) => {
				void go("tests", { testPage: page, trial });
			}}
			outcome={
				search.trial === undefined ? undefined : (
					<Section level={3} title="Test outcome" description="Only you">
						<TrialResult
							result={panelState(reads.trial, (trial) => ({ status: "ready" as const, trial }))}
							title="Test result"
						/>
					</Section>
				)
			}
		/>
	);
}

function PracticeVersionsPanel({
	shared,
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
	shared: ReturnType<typeof workflowPreview>["candidate"];
	history: PracticeReads["versions"];
	workflow: NonNullable<PracticeReads["workflow"]["data"]>;
	go: GoToTab;
}) {
	const [answer, setAnswer] = useState<Answer>({ reason: "" });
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
		change.mutate(async () => {
			await putPracticeVersionsInUse({
				path,
				...inlinePasskey,
				body: { targets: [target(version)] },
				throwOnError: true,
			});
			await go("versions");
		});
	const status = candidate?.status;
	const latest =
		status?.testState === "TESTED" && status.state !== "IN_USE" ? status.lastTrialId : undefined;
	const result = usePracticeTest(workspaceSlug, latest);
	const latestResult =
		latest !== undefined &&
		(problemStatusOf(result.error) === 404 ? (
			<p>You need access to the repository to see the test result.</p>
		) : (
			<TrialResult
				title="Latest test"
				result={panelState(result, (trial) => ({ status: "ready" as const, trial }))}
			/>
		));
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
							expectation: answer.expectation,
							reason: answer.reason.trim() || undefined,
						},
					],
				},
				throwOnError: true,
			}),
		);
	return (
		<>
			{shared && candidate && (
				<Section
					title={shared.title}
					actions={
						<Button
							onClick={() => {
								void go("tests", { startTest: true, version: candidate.id });
							}}
						>
							Test workflow
						</Button>
					}
				>
					{latestResult}
					<WorkflowChange
						candidate={shared}
						practiceSlug={admin.slug}
						disabled={change.isPending}
					/>
				</Section>
			)}
			{!shared && candidate && status && status.state !== "IN_USE" && (
				<Section
					title={`Version ${candidate.number}`}
					description={
						status.state === "DRAFT"
							? "Publishing makes this version available. It doesn’t change which version reviews use."
							: "Select “Use this version” to apply it to future reviews."
					}
				>
					<div className="flex flex-wrap gap-2">
						<StatusBadge def={versionStatus[status.state]} />
						<StatusBadge def={testStatus[status.testState]} />
					</div>
					{latestResult}
					{workflow.changedFields.map(({ field, before, after }) => {
						const label =
							Object.entries(PRACTICE_DEFINITION_FIELDS).find(([key]) => key === field)?.[1]
								.label ?? "Workflow";
						return (
							<PracticeChange
								key={field}
								label={label}
								versions={[
									{ label: `Version ${current.number} · In use`, value: before ?? "—" },
									{ label: `Version ${candidate.number} · Proposed`, value: after ?? "—" },
								]}
							/>
						);
					})}
					{status.state === "DRAFT" && (
						<p className="text-sm text-muted-foreground">
							Publishing makes version {candidate.number} available.{" "}
							{admin.state === "DRAFT"
								? "Choose it after publishing to start using it."
								: `Version ${current.number} stays in use.`}
						</p>
					)}
					{status.needsExpectation && status.state === "DRAFT" && (
						<WorkspaceExpectation
							name={candidate.name ?? admin.slug}
							disabled={change.isPending}
							answer={answer}
							onChange={setAnswer}
						/>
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
						<Button
							variant={
								status.state === "DRAFT" && status.testState === "NOT_TESTED"
									? "default"
									: "outline"
							}
							onClick={() => {
								void go("tests", { version: candidate.id, startTest: true });
							}}
						>
							Test workflow
						</Button>
						{candidate.id !== current.id && admin.state !== "DRAFT" && (
							<Button
								variant="outline"
								onClick={() => {
									void go("tests", { version: candidate.id, startTest: true, compare: true });
								}}
							>
								Compare versions
							</Button>
						)}
						{status.state === "DRAFT" ? (
							<Button
								variant={status.testState === "NOT_TESTED" ? "outline" : "default"}
								pending={change.isPending}
								disabled={
									status.blockedReason !== undefined ||
									(status.needsExpectation &&
										(answer.expectation === undefined ||
											answer.reason.trim() === "" ||
											answer.reason.trim().length > 1000)) ||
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
						{admin.state !== "DRAFT" && (
							<Button
								variant="ghost"
								pending={change.isPending}
								onClick={() =>
									change.mutate(async () => {
										await dismissPracticeProposal({
											path: { workspaceSlug, versionId: candidate.id },
											...inlinePasskey,
											throwOnError: true,
										});
										await go("versions");
									})
								}
							>
								Dismiss version
							</Button>
						)}
					</div>
				</Section>
			)}
			{admin.state !== "DRAFT" && (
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
										<ItemDescription>
											Saved {formatDate(entry.createdAt)}
											{entry.createdBy?.displayName !== undefined &&
												` by ${entry.createdBy.displayName}`}
										</ItemDescription>
										{entry.id !== current.id && entry.status?.removed === false && (
											<div className="flex flex-wrap gap-2">
												<Button
													size="sm"
													variant="ghost"
													onClick={() => {
														void go("versions", { version: entry.id });
													}}
												>
													Inspect version {entry.number}
												</Button>
												<Button
													size="sm"
													variant="outline"
													onClick={() => {
														void go("tests", {
															startTest: true,
															compare: true,
															version: entry.id,
															baseline: current.id,
														});
													}}
												>
													Compare with version {entry.number}
												</Button>
											</div>
										)}
									</ItemContent>
									{entry.id !== current.id &&
										entry.id !== candidate?.id &&
										entry.status?.state === "PUBLISHED" &&
										!entry.status.removed &&
										entry.status.blockedReason === undefined && (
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
						<PracticePartState state={queryLoadState(history)} title="Couldn’t load versions" />
					)}
				</Section>
			)}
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
