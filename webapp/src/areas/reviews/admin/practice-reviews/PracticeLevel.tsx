import { Link } from "@tanstack/react-router";
import { definitionFor } from "@/components/patterns/status/status-def";

import type { ReactElement } from "react";
import type { Practice, PracticeVersion } from "@/api/types.gen";
import { detailStackKey } from "@/components/patterns/details/drawer/detail-stack";
import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { SectionStack } from "@/components/patterns/page/SectionStack";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { StatusBadge } from "@/components/patterns/status/StatusBadge";
import { FEEDBACK_MODE_DEFS } from "@/components/practice-vocabulary/feedback-mode-defs";
import { FeedbackModeSourceNote } from "@/components/practice-vocabulary/FeedbackModeSourceNote";
import { practiceFormLevel } from "@/components/practice-vocabulary/practice-setup-address";
import { PracticeDefinitionSkeleton } from "@/components/practice-vocabulary/PracticeDefinitionSkeleton";
import { PracticePackageChanges } from "@/components/practice-vocabulary/PracticePackageChanges";
import { DrawerBody } from "@/components/ui/drawer";
import { InlineLink } from "@/components/ui/inline-link";
import type { PanelState } from "@/lib/panel-state";
import { PRACTICE_DEFINITION_FIELDS } from "@/lib/practice-definition";
import { feedbackModeSourceOf } from "@/lib/practice-feedback-mode";
import { hasText } from "@/lib/text";

import { levelFoldKey } from "./level-folds";
import {
	type SheetEvent,
	SheetHistory,
	SheetSection,
	SheetStatusLine,
	SheetTechnical,
} from "./RecordSheet";
import { ReviewLevelHeader } from "./ReviewLevelHeader";

export interface PracticeLevelProps {
	workspaceSlug: string;
	nested?: boolean;
	path: LevelPath;
	practice:
		| PanelState<{
				practice: Practice;
				/** Practice setup supplies the definition under this sheet's level-three heading. */
				definition: ReactElement;
				groupName?: string;
		  }>
		| { status: "missing" };
	/** Every stored version of its definition, newest first, with what changed in each. */
	versions?: PanelState<{ versions: PracticeVersion[] }>;
}

export function PracticeLevel({
	workspaceSlug,
	nested,
	path,
	practice: state,
	versions,
}: PracticeLevelProps) {
	const record = state.status === "ready" ? state.practice : undefined;
	const groupName = state.status === "ready" ? state.groupName : undefined;
	const header = (
		<ReviewLevelHeader
			nested={nested}
			path={path}
			kind="practice"
			loading={state.status === "loading"}
			chips={
				record && (
					<SheetStatusLine
						status={
							<StatusBadge def={definitionFor(FEEDBACK_MODE_DEFS, record.feedbackMode.effective)} />
						}
						flag={
							<FeedbackModeSourceNote
								source={feedbackModeSourceOf(record.feedbackMode, "PRACTICE", groupName ?? null)}
								className="text-muted-foreground"
							/>
						}
						at={
							record.updatedAt === null
								? { label: "created", date: record.createdAt }
								: { label: "changed", date: record.updatedAt }
						}
					/>
				)
			}
			title={record && (record.currentVersion.name ?? record.slug)}
			description={
				record && (
					<InlineLink
						render={
							<Link
								to="/w/$workspaceSlug/admin/practices"
								params={{ workspaceSlug }}
								search={{ detail: [detailStackKey(practiceFormLevel(record.slug))] }}
							/>
						}
					>
						Edit in Practice setup
					</InlineLink>
				)
			}
		/>
	);
	if (state.status === "loading" || state.status === "error") {
		return (
			<>
				{header}
				<DrawerBody className="pt-2">
					{state.status === "error" ? (
						<QueryErrorAlert
							error={state.error}
							title="We could not load this practice"
							pending={state.pending}
							onRetry={state.onRetry}
						/>
					) : (
						<PracticeDefinitionSkeleton />
					)}
				</DrawerBody>
			</>
		);
	}
	if (state.status === "missing") {
		return (
			<>
				{header}
				<DrawerBody className="pt-2">
					<p className="text-sm text-muted-foreground">
						This workspace no longer has this practice.
					</p>
				</DrawerBody>
			</>
		);
	}
	const { practice } = state;
	return (
		<>
			{header}
			<DrawerBody className="pt-2">
				<SectionStack>
					<SheetSection part="what" foldKey={levelFoldKey("practice", "what")}>
						{state.definition}
					</SheetSection>
					<SheetSection
						part="state"
						foldKey={versions?.status === "error" ? undefined : levelFoldKey("practice", "state")}
					>
						<SheetHistory
							events={[
								...practiceHistory(practice),
								...(versions?.status === "ready" ? versions.versions.map(versionEvent) : []),
							]}
						/>
						{versions?.status === "error" && (
							<QueryErrorAlert
								error={versions.error}
								title="We could not load the versions of this practice"
								pending={versions.pending}
								onRetry={versions.onRetry}
							/>
						)}
					</SheetSection>
					<SheetTechnical
						foldKey={levelFoldKey("practice", "technical")}
						facts={[
							{ label: "Identifier", value: <code>{practice.slug}</code>, copy: practice.slug },
							{ label: "Practice ID", value: practice.id, copy: practice.id },
							{
								label: "Group",
								value: hasText(practice.groupSlug) ? (
									<code>{practice.groupSlug}</code>
								) : (
									"Unassigned"
								),
							},
							{ label: "Current version", value: String(practice.currentVersion.number) },
							{
								label: "Practice script",
								value: hasText(practice.currentVersion.definition?.script)
									? "Written for this practice"
									: "Built-in",
							},
						]}
					/>
				</SectionStack>
			</DrawerBody>
		</>
	);
}

function practiceHistory(practice: Practice): SheetEvent[] {
	const events: SheetEvent[] = [
		{
			key: "created",
			at: practice.createdAt,
			title: "Created",
			detail:
				practice.catalogOrigin.catalogSlug === null
					? "Written in this workspace."
					: `Adopted from the catalog (${practice.catalogOrigin.catalogSlug}).`,
		},
	];
	if (
		practice.updatedAt !== null &&
		practice.updatedAt.getTime() !== practice.createdAt.getTime()
	) {
		events.push({ key: "changed", at: practice.updatedAt, title: "Last changed" });
	}
	return events;
}

/** One version of the definition: what changed in it, and whether what a review checks changed. */
function versionEvent(version: PracticeVersion): SheetEvent {
	const changed = version.changed.map((field) => PRACTICE_DEFINITION_FIELDS[field].label);
	let detail: string | undefined;
	if (version.number === 1) {
		detail = "The first version of the definition.";
	} else if (changed.length === 0 && version.packageChanges) {
		detail = "The workflow package changed.";
	} else if (changed.length === 0) {
		detail = "Recorded again without a change to the definition.";
	} else {
		detail = `Changed: ${changed.join(", ")}.`;
	}
	return {
		key: `version-${version.id}`,
		at: version.createdAt,
		title: `Version ${version.number}`,
		detail: (
			<>
				<span className="block">{detail}</span>
				{version.packageChanges && <PracticePackageChanges changes={version.packageChanges} />}
				{version.reviewChanged && (
					<span className="block">
						What a review checks changed, so earlier observations no longer reflect it.
					</span>
				)}
				{version.sourceCommit !== null && (
					<span className="block">
						Read from a repository at commit <code>{version.sourceCommit.slice(0, 7)}</code>.
					</span>
				)}
			</>
		),
	};
}
