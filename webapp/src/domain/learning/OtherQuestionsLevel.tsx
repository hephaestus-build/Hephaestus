import { useRef } from "react";

import type { LevelPath } from "@/components/patterns/details/drawer/DetailPath";
import { LevelHeader } from "@/components/patterns/details/drawer/LevelHeader";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { DrawerBody } from "@/components/ui/drawer";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Separator } from "@/components/ui/separator";
import { Skeleton } from "@/components/ui/skeleton";
import { useFocusOnLeave } from "@/lib/hooks/use-focus-on-leave";
import type { LoadState } from "@/lib/panel-state";

import { EntryEvidence, type EntryEvidenceProps } from "./EntryEvidence";

export type OtherQuestionsLevelProps = EntryEvidenceProps & {
	nested?: boolean;
	/** Where the level sits, from the drawer. */
	path: LevelPath;
	state: LoadState;
};

/**
 * The questions and Findings that name no competency and no learning material. They stay in view
 * here, so that no Check is missing from the page.
 */
export function OtherQuestionsLevel({
	nested,
	path,
	state,
	...evidence
}: OtherQuestionsLevelProps) {
	const questions = useRef<HTMLHeadingElement>(null);
	const retryRef = useFocusOnLeave(questions);
	return (
		<>
			<LevelHeader
				nested={nested}
				path={path}
				current="Other questions"
				description="Questions and Findings that name no competency."
			/>
			<DrawerBody className="flex flex-col gap-6 pt-2">
				<Separator />
				{state.status === "loading" && (
					<LoadingRegion label="Loading questions and Findings">
						<div className="flex flex-col gap-3">
							<Skeleton className="h-6 w-32" />
							<Skeleton className="h-11 w-full" />
							<Skeleton className="h-11 w-full" />
						</div>
					</LoadingRegion>
				)}
				{state.status === "error" && (
					<QueryErrorAlert
						{...state}
						title="We could not load these questions"
						retryRef={retryRef}
					/>
				)}
				{state.status === "ready" && <EntryEvidence {...evidence} questionsRef={questions} />}
			</DrawerBody>
		</>
	);
}
