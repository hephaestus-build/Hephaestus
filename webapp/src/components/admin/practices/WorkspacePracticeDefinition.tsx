import type { ReactNode } from "react";
import { currentDefinition } from "@/components/admin/practices/practice-definition-fields";

import type {
	Practice,
	PracticeDefinitionOptions,
} from "@tumaet/hephaestus-sdk/generated/types.gen";
import { CatalogOriginNote } from "@/components/admin/practices/WorkspaceCatalogOriginBadge";
import { WorkspacePracticeDefinitionPreview } from "@/components/admin/practices/WorkspacePracticeDefinitionPreview";
import { FeedbackModeBadge } from "@/components/practice-vocabulary/FeedbackModeBadge";
import { FeedbackModeSourceNote } from "@/components/practice-vocabulary/FeedbackModeSourceNote";
import { Item, ItemContent, ItemDescription, ItemGroup, ItemTitle } from "@/components/ui/item";
import { Separator } from "@/components/ui/separator";
import { FEEDBACK_MODE_DESCRIPTIONS, feedbackModeSourceOf } from "@/lib/practice-feedback-mode";

export interface WorkspacePracticeDefinitionProps {
	practice: Practice;
	definitionOptions: PracticeDefinitionOptions;
	/** The group's display name, for the inheritance sentence. Absent when unassigned. */
	groupName?: string;
	/**
	 * Where it came from and its feedback mode, above the definition. Off where a header already
	 * says the feedback mode, so it is said once.
	 */
	showStanding?: boolean;
	/** What the reader can do about where it came from, such as reset it to the catalog. */
	originActions?: ReactNode;
	/** `4` under a record sheet's `h3` section; see `WorkspacePracticeDefinitionPreview`. */
	headingLevel?: 4;
}

export function WorkspacePracticeDefinition({
	practice,
	definitionOptions,
	groupName,
	showStanding = true,
	originActions,
	headingLevel,
}: WorkspacePracticeDefinitionProps) {
	const { feedbackMode, currentVersion } = practice;
	return (
		<div className="space-y-6">
			{showStanding && (
				<>
					<ItemGroup className="gap-2">
						<CatalogOriginNote
							origin={practice.catalogOrigin}
							kind="practice"
							action={originActions}
						/>
						<Item variant="muted" size="sm" role="listitem">
							<ItemContent>
								<ItemTitle className="flex flex-wrap items-center gap-2">
									<FeedbackModeBadge feedbackMode={feedbackMode.effective} />
									<FeedbackModeSourceNote
										source={feedbackModeSourceOf(feedbackMode, "PRACTICE", groupName ?? null)}
										className="text-xs font-normal text-muted-foreground"
									/>
								</ItemTitle>
								<ItemDescription className="line-clamp-none">
									{FEEDBACK_MODE_DESCRIPTIONS[feedbackMode.effective]}
								</ItemDescription>
							</ItemContent>
						</Item>
					</ItemGroup>
					<Separator />
				</>
			)}
			<WorkspacePracticeDefinitionPreview
				slug={practice.slug}
				kind={practice.kind}
				definition={currentDefinition(practice)}
				version={currentVersion.number}
				options={definitionOptions}
				headingLevel={headingLevel}
			/>
		</div>
	);
}
