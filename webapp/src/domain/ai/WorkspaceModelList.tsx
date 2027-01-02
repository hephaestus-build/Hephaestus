import { useId } from "react";

import type { WorkspaceOnboarding } from "@/api/types.gen";
import { AI_CONNECTION_PLATFORM_META } from "@/components/icons/ai-connection-platform-logos";
import { AI_MODEL_BRAND_META } from "@/components/icons/ai-model-brand-logos";
import { AiMark } from "@/components/icons/AiMark";
import {
	Item,
	ItemActions,
	ItemContent,
	ItemDescription,
	ItemGroup,
	ItemMedia,
	ItemTitle,
} from "@/components/ui/item";
import type { MemberAiChoice } from "@/domain/accounts/member-ai-choice";
import { DataHandlingBadge } from "@/domain/learning/DataHandlingBadge";

export interface WorkspaceModelListProps {
	setup: Pick<WorkspaceOnboarding, "workspaceName" | "aiOptions">;
	choice: MemberAiChoice;
}

/** The models that can handle a member's work under one AI choice. Nothing when there are none. */
export function WorkspaceModelList({ setup, choice }: WorkspaceModelListProps) {
	const headingId = useId();
	const models = setup.aiOptions.find((option) => option.choice === choice)?.models ?? [];
	if (models.length === 0) {
		return null;
	}
	return (
		<section aria-labelledby={headingId} className="space-y-2">
			<h2 id={headingId} className="text-sm font-medium text-foreground">
				Models in {setup.workspaceName}
			</h2>
			<ItemGroup variant="outline">
				{models.map((model) => {
					const detail = [
						model.brand ? AI_MODEL_BRAND_META[model.brand].label : undefined,
						model.connectionPlatform
							? `through ${AI_CONNECTION_PLATFORM_META[model.connectionPlatform].label}`
							: undefined,
					].filter((part) => part !== undefined);
					return (
						<Item
							key={`${model.name}-${model.brand ?? "unknown"}-${model.connectionPlatform ?? "unknown"}`}
							variant="row"
							size="sm"
							role="listitem"
						>
							<ItemMedia>
								<AiMark brand={model.brand} platform={model.connectionPlatform} />
							</ItemMedia>
							<ItemContent>
								<ItemTitle className="break-words">{model.name}</ItemTitle>
								{detail.length > 0 && <ItemDescription>{detail.join(" · ")}</ItemDescription>}
							</ItemContent>
							<ItemActions>
								<DataHandlingBadge tier={model.dataHandlingTier} />
							</ItemActions>
						</Item>
					);
				})}
			</ItemGroup>
			<p className="text-xs text-muted-foreground">Workspace admins specify who runs each model.</p>
		</section>
	);
}
