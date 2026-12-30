import type { RepositoryInfo } from "@/api/types.gen";
import { Card, CardHeader } from "@/components/ui/card";
import { ItemReference } from "@/integrations/items/ItemReference";
import { isAvailableReference } from "@/lib/item-reference";
import { hasText } from "@/lib/text";

export interface RepositoryCardProps {
	repository: RepositoryInfo;
	/** A repository of a team that is hidden from workspace activity. */
	muted?: boolean;
}

export function RepositoryCard({ repository, muted = false }: RepositoryCardProps) {
	return (
		<Card variant={muted ? "muted" : "default"} className="flex flex-col">
			<CardHeader>
				<div className="min-w-0">
					<ItemReference to={repository.reference} level="placed" />
					{isAvailableReference(repository.reference) && hasText(repository.description) && (
						<p className="mt-1 line-clamp-2 text-xs text-muted-foreground">
							{repository.description}
						</p>
					)}
				</div>
			</CardHeader>
		</Card>
	);
}
