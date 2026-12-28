import { HttpResponse, http } from "msw";

import { daysAgo, orbitCourse, seminarCourse, story, studioCourse } from "#screenshot-story";
import type {
	AdminAccountView,
	AdminLlmUsageReport,
	AdminWorkspaceDetails,
	AdminWorkspaceLlmUsage,
	ConsentStatus,
	FailedEvent,
	FeedbackItem,
	GitHubInstallation,
	LlmConnection,
	LlmModel,
	LoginProviderView,
	PersonDataRequest,
	PracticeItemTypeOption,
	ProductFeedbackDestinations,
	ProviderResourceCleanup,
	WorkspaceMembership,
} from "@/api/types.gen";
import { usageReport } from "@/areas/ai-models/admin/usage/fixtures";
import {
	catalogGroup,
	catalogPractice,
	catalogPracticeDefinition,
} from "@/areas/practices/admin/catalog/fixtures";
import { ITEM_KIND, itemKindLabel } from "@/lib/item-kinds";
import { mockPracticeDefinitionOptions, MOCK_SOURCE_CONTRACT } from "@/mocks/fixtures/practice";
import {
	courseLedger,
	courseModel,
	orbitAudit,
	orbitDetails,
	pilotServer,
	pilotWorkspaces,
	serverHealth,
	silentModeOff,
	workspaceIntegrations,
} from "@/stories/server-fixtures";
import { catalog } from "../workspace";

const coursePractices = [...studioCourse.practices, ...seminarCourse.practices];
const courseGroups = [
	...new Map(coursePractices.map(({ group }) => [group.slug, group])).values(),
].filter(({ slug }) => !catalog.groups.some((group) => group.slug === slug));
const studioKind = {
	kind: ITEM_KIND.teamBoard,
	label: itemKindLabel(ITEM_KIND.teamBoard, 1),
	events: [],
	aboutRoles: [],
	readSources: [
		{
			source: "team.work.elements",
			label: "Submitted board",
			needs: ["REQUIRED", "COMPLETE", "OPTIONAL"],
			citation: { side: "FORBIDDEN", commit: "FORBIDDEN" },
		},
	],
	reviewOnStateDimensions: [],
	scanSupported: false,
	feedbackOnWork: false,
	scanItemKinds: [],
	applicabilityClauses: [],
	applicabilitySources: [],
} satisfies PracticeItemTypeOption;

const extendedCatalog = {
	groups: [
		...catalog.groups,
		...courseGroups.map(({ slug, name }, index) =>
			catalogGroup({
				slug,
				name,
				position: catalog.groups.length + index,
				description: null,
				icon: null,
				color: null,
			}),
		),
	],
	practices: [
		...catalog.practices,
		...coursePractices.map((practice, position) => {
			const isTeamBoard = practice.itemKind === studioKind.kind;
			return catalogPractice({
				slug: practice.slug,
				kind: practice.itemKind,
				groupSlug: practice.group.slug,
				position,
				definition: catalogPracticeDefinition({
					name: practice.name,
					criteria: practice.name,
					guidance: {
						whyItMatters: null,
						whatGoodLooksLike: null,
						goingWell: null,
						guide: null,
						visual: null,
					},
					about: isTeamBoard ? null : "AUTHOR",
					reviewOn: { events: isTeamBoard ? [] : ["docs.document.updated"], state: {} },
					reads: {
						contract: MOCK_SOURCE_CONTRACT,
						sources: [
							{
								source: isTeamBoard ? "team.work.elements" : "docs.document.core",
								need: "REQUIRED",
							},
						],
					},
					reviewedBy: { by: "HEPHAESTUS", humanReason: null, limits: [] },
					lineNotes: false,
				}),
			});
		}),
	],
};

const workspaces: AdminWorkspaceDetails[] = pilotWorkspaces.map((workspace) => {
	if (workspace.id === orbitDetails.workspace.id) {
		return orbitDetails;
	}
	const noBudget = serverHealth.unchosenBudgetWorkspaceIds.includes(workspace.id);
	return {
		workspace,
		month: orbitDetails.month,
		usage: {
			...orbitDetails.usage,
			workspaceSlug: workspace.workspaceSlug,
			displayName: workspace.displayName,
			instanceBudgetChoice: noBudget ? "NOT_CHOSEN" : "NO_LIMIT",
			instanceMonthlyBudgetUsd: undefined,
			instanceTotalCostUsd: 0,
			events: 0,
		},
		sharedModels: [],
		integrations: workspaceIntegrations(workspace.workspaceSlug),
	};
});

function usageForMonth(details: AdminWorkspaceDetails, month: string): AdminWorkspaceLlmUsage {
	const { instanceTotalCostUsd, events, unpricedEventCount } = courseLedger(
		details.workspace.workspaceSlug,
		month,
	);
	return {
		...details.usage,
		instanceTotalCostUsd,
		events,
		instanceBudgetVerdict: unpricedEventCount > 0 ? "UNVERIFIABLE" : "WITHIN",
	};
}

const findWorkspace = (id: string | readonly string[] | undefined) =>
	workspaces.find(({ workspace }) => String(workspace.id) === id);

const createdAt = new Date(daysAgo(60));
const pendingInstallation = {
	installationId: 321,
	accountLogin: "harbour-lab-tools",
	accountType: "ORGANIZATION",
	joinsWorkspace: false,
	receivedAt: new Date(daysAgo(1)),
	status: "PENDING",
	waitsFor: "APPROVAL",
} satisfies GitHubInstallation;
const failedEvent = {
	id: 4821,
	provider: "GITHUB",
	errorClass: "ProviderTimeout",
	receivedAt: new Date(daysAgo(2)),
	failedAt: new Date(daysAgo(2)),
} satisfies FailedEvent;
const resourceCleanup = {
	id: "17",
	createdAt: new Date(daysAgo(4)),
	kind: "GITLAB",
	resourceType: "GROUP_HOOK",
	state: "CONFIRMATION_REQUIRED",
	release: "AVAILABLE",
	origin: "https://gitlab.example",
	identityHash: "demo-group-hook",
	parentId: "orbit-archive",
	owners: [],
	replacementInUse: false,
} satisfies ProviderResourceCleanup;
const modelConnection: LlmConnection = {
	id: 1,
	slug: "orbit-lab",
	displayName: "Orbit Lab provider",
	baseUrl: "https://models.orbit.example/v1",
	apiProtocol: "openai-completions",
	authMode: "BEARER",
	enabled: true,
	hasApiKey: true,
	purposes: ["PRACTICE_REVIEW", "CONVERSATION"],
	createdAt,
};
const model: LlmModel = {
	id: courseModel.id,
	slug: "course-model",
	displayName: courseModel.name,
	connectionDisplayName: modelConnection.displayName,
	connectionId: modelConnection.id,
	createdAt,
	dataHandlingTier: "CLOUD",
	limits: { contextWindow: 128_000, maxOutputTokens: 16_384, bounded: true },
	enabled: true,
	readiness: "READY",
	grantedWorkspaceIds: [orbitDetails.workspace.id],
	upstreamModelId: "course-model",
	visibility: "GRANTED",
};
const signIn: LoginProviderView = {
	registrationId: "orbit",
	displayName: "Orbit sign-in",
	type: "oidc",
	baseUrl: "https://signin.orbit.example",
	redirectUri: "https://app.orbit.example/login/oauth2/code/orbit",
	scopes: "openid profile",
	enabled: true,
	createdAt,
	updatedAt: createdAt,
};
const people = [...orbitCourse.people, story.people.ines].map(
	({ id, name, login }): AdminAccountView => ({
		id,
		displayName: name,
		primaryEmail: `${login}@orbit.example`,
		appRole: id === story.people.ines.id ? "APP_ADMIN" : "USER",
		status: "ACTIVE",
	}),
);
const feedbackDestinations: ProductFeedbackDestinations = {
	publicRepository: "orbit-labs/course-support",
	dailyDraftLimit: 50,
	paused: false,
	noticeVersion: 1,
	publicCheck: "INSTALLED",
	privateCheck: "UNSET",
	draftsToday: 0,
	reportsToMove: 0,
	reportIdsToMove: [],
	needsAction: 0,
};
const openReports: FeedbackItem[] = [
	{
		person: story.people.alex,
		kind: "IDEA" as const,
		message: "Could the course overview show which practice changed since last week?",
	},
	{
		person: story.people.theo,
		kind: "BUG" as const,
		message: "The help link for the shared budget opens the sign-in page.",
	},
	{
		person: story.people.lea,
		kind: "FEEDBACK" as const,
		message: "The practice feedback is easier to use when it links to the original work.",
	},
].map(({ person, kind, message }, index) => ({
	id: `10000000-0000-4000-8000-00000000000${index}`,
	account: { id: person.id, displayName: person.name },
	allowPublic: false,
	canFile: false,
	canTriage: true,
	createdAt: new Date(daysAgo(index + 1)),
	heldBySilentMode: false,
	kind,
	message,
	route: "ADMINS",
	savedBeforeDisclosure: false,
	state: "SAVED_FOR_ADMINS",
	visibility: "PRIVATE",
	waitingForModel: false,
}));
const emptyPage = { content: [], page: 0, size: 25, totalElements: 0, totalPages: 0 };
const restoreRequest: PersonDataRequest = {
	id: "11111111-1111-4111-8111-111111111111",
	state: "PREVIEW",
	expiresAt: new Date("2026-10-28T09:30:00Z"),
	dataFound: true,
	stores: [{ name: "feedback", state: "NOT_DONE" }],
	externalDeliveries: [],
	scope: { accountId: story.people.alex.id, identities: [] },
};
const configAuditRows = (request: Request) => {
	const workspaceId = new URL(request.url).searchParams.get("workspaceId");
	return workspaceId === null || Number(workspaceId) === orbitAudit.workspaceId ? [orbitAudit] : [];
};
const authAuditRows = (pilotServer.recentActivity ?? []).map((activity) => ({
	...activity,
	elevatedViaInstanceAdmin: false,
}));

export function handlers(_role: WorkspaceMembership["role"], instanceAdmin: boolean) {
	if (!instanceAdmin) {
		return [];
	}
	return [
		http.get("http://api.test/api/workspaces/providers", () =>
			HttpResponse.json({
				creationPolicy: "ADMIN_ONLY",
				available: [{ kind: "GITHUB", setupUrl: "https://app.orbit.example/github/install" }],
			}),
		),
		http.get("*/admin/overview", () => HttpResponse.json(pilotServer)),
		http.get("*/admin/practice-catalog", () => HttpResponse.json(extendedCatalog)),
		http.get("*/admin/practice-catalog/definition-options", () =>
			HttpResponse.json({
				...mockPracticeDefinitionOptions,
				itemTypes: [...mockPracticeDefinitionOptions.itemTypes, studioKind],
			}),
		),
		http.get("*/admin/workspaces/health", () => HttpResponse.json(serverHealth)),
		http.get("*/admin/workspaces", () => HttpResponse.json(pilotWorkspaces)),
		http.get("*/admin/workspaces/:id", ({ params }) => {
			const details = findWorkspace(params.id);
			return details === undefined
				? new HttpResponse(null, { status: 404 })
				: HttpResponse.json({ ...details, usage: usageForMonth(details, details.month) });
		}),
		http.get("*/admin/workspaces/:id/usage", ({ params, request }) => {
			const details = findWorkspace(params.id);
			if (details === undefined) {
				return new HttpResponse(null, { status: 404 });
			}
			const month = new URL(request.url).searchParams.get("month") ?? details.month;
			const totals = usageForMonth(details, month);
			const { instanceTotalCostUsd, byDay, byJobType, unpricedEventCount } = courseLedger(
				details.workspace.workspaceSlug,
				month,
			);
			return HttpResponse.json({
				...usageReport(month),
				instanceMonthlyBudgetUsd: totals.instanceMonthlyBudgetUsd,
				instanceBudgetChoice: totals.instanceBudgetChoice,
				instanceBudgetVerdict: totals.instanceBudgetVerdict,
				instanceTotalCostUsd,
				unpricedEventCount,
				byDay,
				byJobType,
			});
		}),
		http.get("*/admin/llm/usage", ({ request }) => {
			const month = new URL(request.url).searchParams.get("month") ?? orbitDetails.month;
			return HttpResponse.json({
				month,
				workspaces: workspaces.map((details) => usageForMonth(details, month)),
				installation: {
					choice: "NOT_CHOSEN",
					confirmedCostUsd: 0,
					unmeasured: { calls: 0, upperBoundUsd: 0 },
					unknown: false,
				},
			} satisfies AdminLlmUsageReport);
		}),
		http.get("*/admin/workspaces/:id/owner-candidates", () => HttpResponse.json(emptyPage)),
		http.get("*/admin/users", ({ request }) => {
			const search = new URL(request.url).searchParams;
			const q = (search.get("q") ?? "").toLowerCase();
			const records = people.filter((person) =>
				[person.displayName, person.primaryEmail].some(
					(value) => value?.toLowerCase().includes(q) === true,
				),
			);
			const page = Number(search.get("page") ?? 0);
			const size = Number(search.get("size") ?? 25);
			return HttpResponse.json({
				content: records.slice(page * size, (page + 1) * size),
				page,
				size,
				totalElements: records.length,
				totalPages: Math.ceil(records.length / size),
			});
		}),
		http.get("*/admin/person-data/providers", () => HttpResponse.json([])),
		http.get(`*/admin/person-data/${restoreRequest.id}`, () => HttpResponse.json(restoreRequest)),
		http.get("*/admin/failed-events", () => HttpResponse.json({ content: [failedEvent] })),
		http.get("*/admin/provider-resource-cleanup", () =>
			HttpResponse.json({
				...emptyPage,
				content: [resourceCleanup],
				totalElements: 1,
				totalPages: 1,
			}),
		),
		http.get("*/admin/audit", () => HttpResponse.json({ content: authAuditRows })),
		http.get("*/admin/audit/count", () => HttpResponse.json({ total: authAuditRows.length })),
		http.get("*/admin/config-audit", ({ request }) =>
			HttpResponse.json({ content: configAuditRows(request) }),
		),
		http.get("*/admin/config-audit/count", ({ request }) =>
			HttpResponse.json({ total: configAuditRows(request).length }),
		),
		http.get("*/admin/configuration-readiness", () => HttpResponse.json(pilotServer.configuration)),
		http.get("*/admin/release", () => HttpResponse.json(pilotServer.release)),
		http.post("*/admin/release/checks", () => HttpResponse.json(pilotServer.release)),
		http.get("*/admin/email/status", () => HttpResponse.json(pilotServer.email)),
		http.get("*/admin/login-providers", () => HttpResponse.json([signIn])),
		http.get("*/admin/llm/connections", () => HttpResponse.json([modelConnection])),
		http.get("*/admin/llm/models", () => HttpResponse.json([model])),
		http.get("*/admin/llm/settings", () =>
			HttpResponse.json({ allowWorkspaceConnections: true, allowedEgressHosts: "" }),
		),
		http.get("*/admin/llm/personal", () => HttpResponse.json({ models: [], etag: '"1"' })),
		http.get("*/admin/llm/new-workspace-budget", () =>
			HttpResponse.json({ choice: "LIMIT", monthlyBudgetUsd: 50 }),
		),
		http.get("*/admin/product-feedback", ({ request }) => {
			const search = new URL(request.url).searchParams;
			const status = search.get("status") ?? "OPEN";
			const reports = status === "OPEN" || status === "ALL" ? openReports : [];
			const page = Number(search.get("page") ?? 0);
			const size = Number(search.get("size") ?? 25);
			return HttpResponse.json({
				content: reports.slice(page * size, (page + 1) * size),
				page,
				size,
				totalElements: reports.length,
				totalPages: Math.ceil(reports.length / size),
			});
		}),
		http.get("*/admin/product-feedback/needs-action", () =>
			HttpResponse.json({ items: [], cleanups: [] }),
		),
		http.get("*/admin/product-feedback/destinations", () =>
			HttpResponse.json(feedbackDestinations),
		),
		http.get("*/admin/settings/operator", () =>
			HttpResponse.json({ name: "Orbit Teaching Lab", notEmployer: true, etag: '"1"' }),
		),
		http.get("*/admin/settings/public-address", () =>
			HttpResponse.json({
				configuredAddress: "https://app.orbit.example",
				storedAddress: "https://app.orbit.example",
				state: "ALLOWED",
				etag: '"1"',
			}),
		),
		http.get("*/admin/settings/public-activity", () =>
			HttpResponse.json({ allowed: true, etag: '"1"' }),
		),
		http.get("*/admin/settings/public-usage", () =>
			HttpResponse.json({ allowed: false, withdrawals: [] }),
		),
		http.get("*/admin/settings/silent-mode", () => HttpResponse.json(silentModeOff)),
		http.get("*/admin/restore-barrier", () =>
			HttpResponse.json({
				state: "NONE",
				sends: { content: [] },
				counts: [],
				someNotListed: false,
			}),
		),
		http.get("*/admin/research-disclosures/availability", () => HttpResponse.json(true)),
		http.get("*/user/consent", () =>
			HttpResponse.json({
				completed: true,
				noticeVersion: "1",
				participateInResearch: false,
				researchOrganization: "Orbit Teaching Lab",
			} satisfies ConsentStatus),
		),
		http.get("*/admin/github-installations", () => HttpResponse.json([pendingInstallation])),
	];
}
