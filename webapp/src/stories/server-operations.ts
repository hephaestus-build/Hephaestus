import { NOW, orbitCourse } from "#screenshot-story";
import type {
	AdminWorkspaceView,
	ServerOperations,
	ServerReviewDay,
	ServerRun,
	ServerStage,
	ServerWorkspaceFlow,
} from "@/api/types.gen";
import { itemName } from "@/lib/item-kinds";
import {
	courseMonth,
	reviewLedger,
	serverHealth,
	courses,
	pilotWorkspaces,
	orbitDetails,
} from "./server-fixtures";

const hour = 3_600_000;
const day = 24 * hour;
const now = NOW.getTime();
const midnight = new Date(now).setUTCHours(0, 0, 0, 0);
const ago = (minutes: number) => new Date(now - minutes * 60_000);
type Example = Pick<
	(typeof orbitCourse.reviews)[number],
	"createdAt" | "completedAt" | "status" | "costCents"
>;

function middle(values: number[]) {
	const sorted = [...values].sort((a, b) => a - b);
	const left = sorted[Math.floor((values.length - 1) / 2)];
	const right = sorted[Math.floor(values.length / 2)];
	return left === undefined || right === undefined ? undefined : (left + right) / 2;
}

function daily(reviews: Example[]): ServerReviewDay[] {
	return Array.from({ length: 31 }, (_, i) => {
		const start = midnight - (30 - i) * day;
		const inDay = (time: string) => Date.parse(time) >= start && Date.parse(time) < start + day;
		const ended = reviews.filter((r) => r.completedAt !== null && inDay(r.completedAt));
		const completed = ended.filter((r) => r.status === "COMPLETE" || r.status === "PARTIAL");
		return {
			start: new Date(start),
			requested: reviews.filter((r) => inDay(r.createdAt)).length,
			completed: completed.length,
			failed: ended.filter((r) => r.status === "FAILED").length,
			medianSeconds: middle(
				completed.flatMap((r) =>
					r.completedAt === null
						? []
						: [(Date.parse(r.completedAt) - Date.parse(r.createdAt)) / 1000],
				),
			),
			confirmedUsd: ended.reduce((total, r) => total + r.costCents, 0) / 100,
			calls: ended.filter((r) => r.costCents > 0).length,
			unmeasured: 0,
		};
	}).filter((d) => d.requested + d.completed + d.failed + d.calls > 0);
}

function stages(runs: ServerRun[], samples: number): ServerStage[] {
	return ["WAITING", "PREPARING", "REVIEW", "FEEDBACK"].map((stage, index) => {
		const active = runs.filter((r) => r.stage === stage);
		return {
			stage,
			active: active.length,
			delayed: active.some((run) => run.delayed),
			since:
				active.length > 0 ? new Date(Math.min(...active.map((r) => r.since.getTime()))) : undefined,
			typical: samples >= 10 ? [75, 30, 270, 50][index] : undefined,
			slow: samples >= 10 ? [230, 90, 760, 190][index] : undefined,
		};
	});
}

const latest = (times: string[]) =>
	times.length > 0 ? new Date(Math.max(...times.map((time) => Date.parse(time)))) : undefined;

function example(workspace: AdminWorkspaceView, reviews: Example[], busy: boolean) {
	const work =
		courses.find((c) => c.slug === workspace.workspaceSlug)?.reviews ?? orbitCourse.reviews;
	const runs: ServerRun[] = reviews.flatMap((review, index) => {
		if (review.completedAt !== null) {
			return [];
		}
		let stage = "REVIEW";
		if (review.status === "QUEUED") {
			stage = "WAITING";
		} else if (index % 5 === 1) {
			stage = "PREPARING";
		} else if (index % 5 === 2) {
			stage = "FEEDBACK";
		}
		const requestedAt = new Date(review.createdAt);
		const since = stage === "WAITING" ? requestedAt : new Date(requestedAt.getTime() + 60_000);
		const item = work[busy ? (index + workspace.id) % work.length : index];
		return [
			{
				kind: "ITEM",
				queueEntry: item ? { workspaceSlug: workspace.workspaceSlug, jobId: item.id } : undefined,
				stage,
				requestedAt,
				since,
				delayed:
					busy &&
					((stage === "WAITING" && since <= ago(14)) ||
						(stage === "PREPARING" && since <= ago(12))),
				attempt: stage === "WAITING" ? 0 : 1,
			},
		];
	});
	const hours = Array.from({ length: 6 }, (_, i) => {
		const start = now - (6 - i) * hour;
		const end = start + hour;
		const during = (time: string) => Date.parse(time) > start && Date.parse(time) <= end;
		const ended = reviews.filter((r) => r.completedAt !== null && during(r.completedAt));
		return {
			start: new Date(start),
			arrived: reviews.filter((r) => during(r.createdAt)).length,
			finished: ended.filter((r) => r.status === "COMPLETE" || r.status === "PARTIAL").length,
			failed: ended.filter((r) => r.status === "FAILED").length,
			other: ended.filter((r) => r.status === "CANCELLED").length,
			open: reviews.filter(
				(r) =>
					Date.parse(r.createdAt) <= end &&
					(r.completedAt === null || Date.parse(r.completedAt) > end),
			).length,
		};
	});
	const lastCompletedAt = latest(
		reviews.flatMap((r) =>
			(r.status === "COMPLETE" || r.status === "PARTIAL") && r.completedAt !== null
				? [r.completedAt]
				: [],
		),
	);
	const lastFeedbackAt =
		workspace.workspaceSlug === orbitCourse.slug && !busy
			? latest(
					orbitCourse.feedback.flatMap((f) =>
						f.destination === "ON_WORK" && f.state === "DELIVERED" && f.deliveredAt !== null
							? [f.deliveredAt]
							: [],
					),
				)
			: undefined;
	const days = daily(reviews);
	const flow: ServerWorkspaceFlow = {
		workspaceId: workspace.id,
		reviewModelAssigned: !(busy && workspace.id === 3),
		name: workspace.displayName,
		hours,
		days,
		lastRequestAt: latest(reviews.map((r) => r.createdAt)),
		lastCompletedAt,
		lastFeedbackAt,
		stages: stages(
			runs,
			days.reduce((n, d) => n + d.completed, 0),
		),
		holds: [],
		longest: [...runs].sort((a, b) => a.since.getTime() - b.since.getTime()),
	};
	if (busy && workspace.id === 3) {
		flow.holds.push({ cause: "REVIEW_MODEL_UNBOUND", amount: 16, oldest: ago(170) });
	}
	if (busy && workspace.id === 5) {
		flow.holds.push({ cause: "BUDGET_EXHAUSTED", amount: 4, oldest: ago(40) });
	}
	return { flow, runs, reviews };
}

function operations(examples: ReturnType<typeof example>[], busy: boolean): ServerOperations {
	const reviews = examples.flatMap((e) => e.reviews);
	const runs = examples.flatMap((e) => e.runs);
	const days = daily(reviews);
	const calls = reviews.filter(
		(r) => r.completedAt !== null && r.costCents > 0 && Date.parse(r.createdAt) > now - 6 * hour,
	);
	return {
		asOf: NOW,
		days,
		workspaces: examples.map((e) => e.flow),
		stages: stages(
			runs,
			days.reduce((n, d) => n + d.completed, 0),
		),
		sandboxes: { used: runs.filter((r) => r.stage !== "WAITING").length, limit: busy ? 64 : 12 },
		models:
			calls.length > 0
				? [
						{
							modelId: 21,
							name: orbitCourse.models.review,
							calls: calls.length,
							failed: 0,
							medianSeconds: 18,
						},
					]
				: [],
		pools: busy ? [{ name: "Shared models", waiting: 8, active: 32, oldest: ago(4) }] : [],
		inboxes: [
			{
				workspaceId: 1,
				provider: "GITHUB",
				received: busy ? 310 : 14,
				failed: 0,
				pending: 0,
				medianSeconds: 2,
				lastEventAt: ago(8),
				syncedAt: orbitDetails.lastSuccessfulSyncAt,
			},
			{
				workspaceId: 1,
				provider: "SLACK",
				received: 0,
				failed: 0,
				pending: 0,
				lastEventAt: ago(1480),
				syncedAt: ago(1530),
			},
		],
		databaseBytes: 11_024_351_232,
		volumeBytes: 42_949_672_960,
		lastBackupAt: ago(340),
	};
}

export function exampleReview(
	{ workspaceSlug, jobId }: NonNullable<ServerRun["queueEntry"]>,
	fallback: string,
) {
	const work = courses.find((c) => c.slug === workspaceSlug)?.reviews ?? orbitCourse.reviews;
	const review = work.find((r) => r.id === jobId);
	return review ? itemName(review.item) : fallback;
}

export const pilotOperations = operations(
	pilotWorkspaces.map((w) =>
		example(w, courses.find((c) => c.slug === w.workspaceSlug)?.reviews ?? [], false),
	),
	false,
);
export const busyWorkspaces: AdminWorkspaceView[] = Array.from(
	{ length: 40 },
	(_, i) =>
		pilotWorkspaces[i] ?? {
			id: i + 1,
			displayName: `Software Lab ${i + 1}`,
			workspaceSlug: `lab-${i + 1}`,
			accountLogin: `lab-${i + 1}`,
			status: "ACTIVE",
			hasOwner: true,
			ownerLogin: "Theo",
			createdAt: ago(120_000),
			memberCount: 7,
		},
);
const busyExamples = busyWorkspaces.map((w, index) => {
	const reviews = Array.from({ length: 50 }, (_, i): Example => {
		const running = i === 0 || (i === 1 && index < 20);
		const waiting = i === 2 || (i === 3 && index < 4);
		let status: Example["status"] = (i + index) % 13 === 0 ? "FAILED" : "COMPLETE";
		let age = i < 15 ? 23 + ((i * 19 + index) % 330) : 500 + ((i * 793 + index * 337) % 42_600);
		if (running) {
			status = "RUNNING";
			age = 4 + ((index * 7 + i) % 24);
		}
		if (waiting) {
			status = "QUEUED";
			age = 6 + ((index * 3 + i) % 65);
		}
		return {
			createdAt: ago(age).toISOString(),
			completedAt: running || waiting ? null : ago(age - 3 - ((index + i) % 16)).toISOString(),
			status,
			costCents: running || waiting ? 0 : 12 + ((index + i) % 90),
		};
	});
	return example(w, reviews, true);
});
export const busyOperations = operations(busyExamples, true);
export const busyOrbitLedger = reviewLedger(
	busyExamples.flatMap(({ flow, reviews }) =>
		flow.workspaceId === orbitDetails.workspace.id ? reviews : [],
	),
	courseMonth,
);

function monthlyBudgets(snapshot: ServerOperations, workspaces: AdminWorkspaceView[]) {
	return workspaces.map(({ id, workspaceSlug }, index) => {
		const flow = snapshot.workspaces.find((w) => w.workspaceId === id);
		const spendUsd =
			flow?.days
				.filter((entry) => entry.start.toISOString().startsWith(courseMonth))
				.reduce((n, entry) => n + entry.confirmedUsd, 0) ?? 0;
		const unchosen = serverHealth.unchosenBudgetWorkspaceIds.includes(id);
		const exhausted = flow?.holds.some((h) => h.cause === "BUDGET_EXHAUSTED") === true;
		const capUsd =
			id === orbitDetails.workspace.id ? orbitDetails.usage.instanceMonthlyBudgetUsd : undefined;
		return {
			workspaceSlug,
			spendUsd,
			unchosen,
			capUsd: exhausted ? Math.floor(spendUsd) : (capUsd ?? (index >= 5 ? 50 : undefined)),
			verdict: exhausted ? ("EXHAUSTED" as const) : ("WITHIN" as const),
		};
	});
}
export const pilotBudgets = monthlyBudgets(pilotOperations, pilotWorkspaces);
export const busyBudgets = monthlyBudgets(busyOperations, busyWorkspaces);
