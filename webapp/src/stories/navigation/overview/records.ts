// The Overview proposal needs facts that the released client does not read.
import type {
	ReviewHealthCode,
	ReviewJobStatus,
	IntegrationKind,
	ItemRef,
	ReviewOverviewFeedbackCounts,
	ReviewOverviewResultCounts,
	ReviewPerson,
	ReviewPracticeCounts,
	ReviewProgress,
	ReviewQueueState,
	ReviewStatusCounts,
	ReviewTimeShares,
	ReviewTimeSharesUnavailable,
	ReviewTimingStage,
	TimeBucketSize,
	WorkspaceNotice,
} from "@/api/types.gen";

export type {
	IntegrationKind,
	ItemRef,
	ReasonCount,
	ReviewOverviewFeedbackCounts,
	ReviewOverviewResultCounts,
	ReviewPerson,
	ReviewPracticeCounts,
	ReviewProgress,
	ReviewQueueState,
	ReviewStatusCounts,
	ReviewSummary,
	ReviewTimeShares,
	ReviewTimeSharesUnavailable,
	ReviewTimingStage,
	TimeBucketSize,
	WorkspaceNotice,
} from "@/api/types.gen";
export interface ActiveComparison {
	comparisonId: string;
	running: boolean;
	startedAt: Date;
	tests: ComparisonRun[];
}
export interface ComparisonRun {
	attempt?: number;
	completedAt?: Date;
	hold?: string;
	models?: string;
	startedAt: Date;
	state: string;
	tokens?: number;
}
export interface MentoringActivity {
	active: ActiveMentoring[];
	asOf: Date;
	calibration?: WorkspacePracticeTests;
	days: WorkspaceRunDay[];
	knownParticipants: number;
	testDays: WorkspaceTestDay[];
	turnLimit?: number;
	turns: number;
}
export interface ActiveMentoring {
	attempt: number;
	cost?: number;
	hold?: string;
	models?: string;
	operation: string;
	participant?: string;
	since: Date;
	state: string;
	tokens?: number;
}
export interface WorkspacePracticeTests {
	cancelled: number;
	comparisons: number;
	complete: number;
	failed: number;
	partial: number;
	practices: number;
	queued: number;
	running: number;
	savedCases: number;
	versions: number;
}
export interface WorkspaceRunDay {
	amount: number;
	completionSeconds?: number;
	day: Date;
	elapsed?: number;
	operation: string;
	outcome?: string;
	retried: number;
	state: string;
	waiting?: number;
}
export interface WorkspaceTestDay {
	amount: number;
	cancelled: number;
	complete: number;
	day: Date;
	failed: number;
	partial: number;
	queued: number;
	running: number;
}
export interface ReviewFlowRun {
	item: ReviewQueueItem;
	since: Date;
	stage: string;
}
export interface ReviewQueueItem {
	attempt: null | number;
	delayReason: string | null;
	heldForBudget: boolean;
	item: ItemRef;
	jobId: string;
	models: string | null;
	operation: WorkspaceRunOperation | null;
	people: null | ReviewPerson[];
	progress: ReviewProgress | null;
	reviewId: string;
	since: Date;
	status: ReviewJobStatus;
	tokens: null | number;
}
export type WorkspaceRunOperation = "REVIEW" | "MENTORING" | "CALIBRATION";
export interface ReviewQueue {
	asOf: Date;
	finishedLastDay: number;
	finishedLastHour: number;
	finishedPerHourLastDay: number;
	head: ReviewQueueItem[];
	heldForBudget: number;
	oldestWaitingSince: Date | null;
	profile: ReviewQueueProfile | null;
	running: number;
	waiting: number;
}
export interface ReviewQueueProfile {
	arrived: number;
	finished: number;
	flow: ReviewFlow;
	groups: ReviewQueueGroup[];
	next: ReviewQueueItem[];
}
export interface ReviewFlow {
	active: ReviewFlowRun[];
	drainSeconds?: number;
	growingSince?: Date;
	holds: ReviewFlowHold[];
	pace: ReviewFlowHour[];
	stages: ReviewFlowStage[];
	verdict: ReviewPaceVerdict;
}
export interface ReviewFlowHold {
	amount: number;
	hourly: number[];
	oldest: Date;
	reason: string;
}
export interface ReviewFlowHour {
	arrived: number;
	failed: number;
	failedTimeouts: number;
	finished: number;
	open: number;
	other: number;
	start: Date;
	timeouts: number;
}
export interface ReviewFlowStage {
	aboveUsual?: number;
	amount: number;
	delayed: boolean;
	median?: number;
	name: string;
	oldest?: Date;
	p90?: number;
}
export interface ReviewQueueGroup {
	amount: number;
	fiveOrMore: number;
	oneToFive: number;
	operation: WorkspaceRunOperation;
	state: ReviewQueueState;
	underMinute: number;
}
export interface PeriodUsage {
	from: Date;
	models: PeriodModelUsage[];
	partialHistory: boolean;
	to: Date;
	totals: PeriodFundingTotal[];
}
export interface PeriodModelUsage {
	cacheReadTokens: number;
	cacheWriteTokens: number;
	confirmedUsd: number;
	day: Date;
	funding: string;
	inputTokens: number;
	model?: string;
	operation: string;
	outputTokens: number;
	reasoningTokens: number;
	unmeasured: number;
}
export interface PeriodFundingTotal {
	confirmedUsd: number;
	funding: string;
	unmeasured: number;
}
export interface ReviewBucket {
	breakdown: ReviewBucketBreakdown | null;
	feedback: null | number;
	results: null | number;
	reviews: null | number;
	start: Date;
}
export interface ReviewBucketBreakdown {
	feedback?: Record<string, number>;
	results?: Record<string, number>;
	resultsByPractice?: Record<string, Record<string, number>>;
	reviews?: Record<string, number>;
	workKinds?: Record<string, number>;
}
export interface ReviewOverview {
	bucket: TimeBucketSize;
	buckets: ReviewBucket[];
	failedFeedback: Record<string, number>;
	failedReviews: Record<string, number>;
	feedback: ReviewOverviewFeedbackCounts | null;
	from: Date;
	practices: ReviewPracticeCounts[];
	results: ReviewOverviewResultCounts | null;
	resultsMarkedIncorrect: null | number;
	reviews: ReviewStatusCounts;
	to: Date;
	withheldFeedback: Record<string, number>;
	workKinds: Record<string, number>;
}
export interface ReviewTiming {
	asked: ReviewTimingStage;
	feedbackWithheldAsMerged: null | number;
	finished: ReviewTimingStage;
	finishedAfterMerge: null | number;
	finishedAfterMergeStartedByMerge: null | number;
	finishedShares: ReviewTimeShares | null;
	finishedSharesUnavailable: ReviewTimeSharesUnavailable | null;
	from: Date;
	model: ReviewTimingStage;
	posted: ReviewTimingStage;
	preparation: ReviewTimingStage;
	queue: ReviewTimingStage;
	read: ReviewTimingStage;
	to: Date;
	total: ReviewTimingStage;
	totalShares: ReviewTimeShares | null;
	totalSharesUnavailable: ReviewTimeSharesUnavailable | null;
	waitingLong: number;
}
export interface WorkspaceOverview {
	checkedAt: Date;
	commentDelivery?: OverviewCommentDelivery;
	feedback?: OverviewFeedbackState;
	firstReviewAvailable?: boolean;
	hasRuns?: boolean;
	integrations?: OverviewIntegrationState;
	models?: OverviewModelState;
	practiceUpdates?: OverviewPracticeUpdates;
	practicesChosen?: boolean;
	reviews?: OverviewReviewState;
	silentMode?: boolean;
}
export interface OverviewCommentDelivery {
	failed?: boolean;
	unconfirmed?: boolean;
}
export interface OverviewFeedbackState {
	automatic?: boolean;
	onRequest?: boolean;
	pause?: OverviewFeedbackPause;
	paused?: boolean;
	workCopyEnabled?: boolean;
}
export interface OverviewFeedbackPause {
	at: Date;
	by?: string;
}
export interface OverviewIntegrationState {
	connected: IntegrationKind[];
	faults: WorkspaceNotice[];
}
export interface OverviewModelState {
	budget?: MeasuredSpend;
	budgetReached?: boolean;
	chatReady?: boolean;
	chatUnavailable?: boolean;
	reviewModel?: string;
	reviewNeedsBudget?: boolean;
	reviewReady?: boolean;
	reviewUnavailable?: boolean;
	unpricedUsage?: boolean;
}
export interface MeasuredSpend {
	budgetUsd?: number;
	spentUsd?: number;
}
export interface OverviewPracticeUpdates {
	name?: string;
	total?: number;
}
export interface OverviewReviewState {
	automatic?: boolean;
	faults: ReviewHealthCode[];
	onRequest?: boolean;
	sourceReady?: boolean;
}
export type ReviewPaceVerdict =
	| "IDLE"
	| "ACTIVE"
	| "KEEPING_UP"
	| "RECOVERING"
	| "FALLING_BEHIND"
	| "STALLED"
	| "BLOCKED";
