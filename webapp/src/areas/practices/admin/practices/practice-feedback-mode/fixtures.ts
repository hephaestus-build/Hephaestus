import type {
	FeedbackModeAssignment,
	FeedbackModeRollup,
	FeedbackSettings,
	Practice,
	PracticeDefinition,
	PracticeGroup,
	PracticeSettings,
} from "@/api/types.gen";
import {
	feedbackSettings,
	practiceSettings,
} from "@/areas/practices/admin/practices/review/fixtures";
import type { FeedbackMode } from "@/lib/practice-feedback-mode";
import { mockPullRequestReviewedBy, mockPullRequestReviewFields } from "@/mocks/fixtures/practice";

export interface PracticeSpec {
	name: string;
	override?: FeedbackMode;
	/** The override turned posting on the work off. Absent leaves it on. */
	workCopy?: boolean;
	reviewedBy?: PracticeDefinition["reviewedBy"]["by"];
	whyItMatters?: string;
	kind?: string;
}

export interface GroupSpec {
	slug: string | null;
	name: string | null;
	override?: FeedbackMode;
	workCopy?: boolean;
	practices: PracticeSpec[];
}

export interface FeedbackModeFixture {
	practiceSettings: PracticeSettings;
	feedbackSettings: FeedbackSettings;
	rollup: FeedbackModeRollup;
	groups: PracticeGroup[];
	practices: Practice[];
}

function assignment(
	override: FeedbackMode | undefined,
	effective: FeedbackMode,
	source: FeedbackModeAssignment["source"],
	workCopyEnabled = true,
	workCopyInEffect = workCopyEnabled,
): FeedbackModeAssignment {
	return { effective, override: override ?? null, source, workCopyEnabled, workCopyInEffect };
}

const CATALOG_ORIGIN = {
	catalogSlug: null,
	localEdits: [],
	offeredDigest: null,
	state: "YOURS",
} satisfies Practice["catalogOrigin"];

function reviewedByOf(
	by: PracticeDefinition["reviewedBy"]["by"],
): PracticeDefinition["reviewedBy"] {
	if (by === "PEOPLE") {
		return {
			by,
			humanReason: {
				code: "NEEDS_TEAM_CONTEXT",
				description: "Only the team knows which incidents this alert should page for.",
			},
			limits: [],
		};
	}
	return by === "NOBODY" ? { by, humanReason: null, limits: [] } : mockPullRequestReviewedBy;
}

function practiceOf(spec: PracticeSpec, slug: string, groupSlug: string | null, position: number) {
	const definition: PracticeDefinition = {
		name: spec.name,
		...mockPullRequestReviewFields,
		reviewedBy: reviewedByOf(spec.reviewedBy ?? "HEPHAESTUS"),
		criteria: `## ${spec.name}\n\nWhat a review looks for.`,
		script: null,
		scan: null,
		lineNotes: true,
		questions: null,
		guidance: {
			whyItMatters: spec.whyItMatters ?? null,
			whatGoodLooksLike: null,
			goingWell: null,
			visual: null,
			guide: null,
		},
	};
	return {
		id: String(position + 1),
		etag: `"${slug}"`,
		slug,
		kind: spec.kind ?? "scm.pull_request",
		state: "ACTIVE" as const,
		groupSlug,
		position,
		catalogOrigin: CATALOG_ORIGIN,
		identity: { key: `local/1/${position + 1}`, comparabilityClass: `digest-${position + 1}` },
		portable: false,
		createdAt: new Date("2026-01-01T00:00:00Z"),
		updatedAt: new Date("2026-01-02T00:00:00Z"),
		currentVersion: {
			id: `version-${position + 1}`,
			number: 1,
			name: spec.name,
			definition,
			reviewDigest: `digest-${position + 1}`,
			createdAt: new Date("2026-01-01T00:00:00Z"),
			createdBy: null,
			changed: [],
			reviewChanged: false,
			sourceCommit: null,
		},
	};
}

export function buildFeedbackModeFixture({
	workspaceDefault,
	workCopy = true,
	groups,
}: {
	/** Absent means this workspace has never chosen, so Automatic applies. */
	workspaceDefault?: FeedbackMode;
	/** Whether the workspace lets a copy appear on the work. */
	workCopy?: boolean;
	groups: GroupSpec[];
}): FeedbackModeFixture {
	const effectiveDefault: FeedbackMode = workspaceDefault ?? "AUTOMATIC";
	const practices: Practice[] = [];
	const practiceGroups: PracticeGroup[] = [];
	const counts: Record<FeedbackMode, number> = {
		OFF: 0,
		ON_REQUEST: 0,
		AUTOMATIC: 0,
	};

	for (const group of groups) {
		const groupEffective = group.override ?? effectiveDefault;
		// A level that sets no mode follows the level above, so its own switch does not count.
		const groupCopyInEffect = workCopy && (group.override ? (group.workCopy ?? true) : true);
		if (group.slug !== null) {
			practiceGroups.push({
				etag: `"${group.slug}"`,
				id: `group-${practiceGroups.length + 1}`,
				slug: group.slug,
				name: group.name ?? group.slug,
				description: null,
				icon: null,
				color: null,
				position: practiceGroups.length,
				shownToPeople: true,
				catalogOrigin: CATALOG_ORIGIN,
				feedbackMode: assignment(
					group.override,
					groupEffective,
					group.override ? "GROUP" : "WORKSPACE",
					group.workCopy ?? true,
					groupCopyInEffect,
				),
				createdAt: new Date("2026-01-01T00:00:00Z"),
				updatedAt: null,
			});
		}
		for (const spec of group.practices) {
			const effective = spec.override ?? groupEffective;
			let source: FeedbackModeAssignment["source"] = group.override ? "GROUP" : "WORKSPACE";
			if (spec.override) {
				source = "PRACTICE";
			}
			counts[effective] += 1;
			practices.push({
				...practiceOf(
					spec,
					`${group.slug ?? "unassigned"}-${slugify(spec.name)}`,
					group.slug,
					practices.length,
				),
				feedbackMode: assignment(
					spec.override,
					effective,
					source,
					spec.workCopy ?? true,
					groupCopyInEffect && (spec.override ? (spec.workCopy ?? true) : true),
				),
			});
		}
	}

	const automaticOff = practices.filter(
		(practice) =>
			practice.feedbackMode.effective === "AUTOMATIC" && !practice.feedbackMode.workCopyInEffect,
	).length;

	return {
		practiceSettings: practiceSettings({
			defaultFeedbackMode: effectiveDefault,
			defaultFeedbackModeOverride: workspaceDefault ?? null,
			workCopyEnabled: workCopy,
		}),
		feedbackSettings: feedbackSettings(),
		rollup: {
			off: counts.OFF,
			onRequest: counts.ON_REQUEST,
			automatic: counts.AUTOMATIC - automaticOff,
			automaticWorkCopyOff: automaticOff,
			defaultMode: effectiveDefault,
			defaultModeChosen: workspaceDefault !== undefined,
			defaultWorkCopyEnabled: workspaceDefault !== undefined && workCopy,
		},
		groups: practiceGroups,
		practices,
	};
}

const slugify = (name: string) =>
	name
		.toLowerCase()
		.replaceAll(/[^a-z0-9]+/gu, "-")
		.replaceAll(/^-|-$/gu, "");

const SCALE_GROUP_NAMES = [
	"Pull request hygiene",
	"Testing",
	"Documentation",
	"Error handling",
	"Security",
	"Performance",
	"Accessibility",
	"API design",
	"Data modelling",
	"Observability",
	"Dependency care",
	"Release readiness",
	"Code review conduct",
	"Issue hygiene",
	"Incident response",
	"Configuration",
	"Migrations",
	"Front-end structure",
	"Back-end structure",
	"Concurrency",
	"Caching",
	"Build and CI",
	"Naming",
	"Refactoring",
	"Onboarding docs",
];

const SCALE_PRACTICE_NAMES = [
	"states the motivation",
	"links the issue it closes",
	"lists the steps a reviewer ran",
	"keeps the change reviewable in one sitting",
];

const SCALE_GROUP_OVERRIDES: Partial<Record<number, FeedbackMode>> = {
	2: "OFF",
	7: "AUTOMATIC",
};

const SCALE_PRACTICE_OVERRIDES: Partial<Record<`${number}:${number}`, FeedbackMode>> = {
	"0:0": "AUTOMATIC",
	"4:1": "OFF",
};

export function scaleFixture(): FeedbackModeFixture {
	return buildFeedbackModeFixture({
		workspaceDefault: "AUTOMATIC",
		groups: SCALE_GROUP_NAMES.map((name, index) => ({
			slug: slugify(name),
			name,
			override: SCALE_GROUP_OVERRIDES[index],
			practices: SCALE_PRACTICE_NAMES.map((suffix, practiceIndex) => ({
				name: `${name}: ${suffix}`,
				override: SCALE_PRACTICE_OVERRIDES[`${index}:${practiceIndex}`],
				reviewedBy: index === 9 && practiceIndex === 3 ? "PEOPLE" : undefined,
			})),
		})),
	});
}
