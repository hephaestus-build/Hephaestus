import type { ConnectionPause as StoredPause } from "@/api/types.gen";
import { RelativeTime } from "@/components/patterns/content/RelativeTime";
import { Section } from "@/components/patterns/page/Section";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import type { PanelState } from "@/lib/panel-state";

interface ConnectionPauseProps {
	/** The tool, as the level names it. */
	name: string;
	/** `pause` is absent while the connection is not paused. */
	state: PanelState<{ pause?: StoredPause }>;
	/** A pause or a resume is on its way. */
	pending: boolean;
	onPause: () => void;
	onResume: () => void;
}

/** How an admin holds one connection and lets it go on. Both can be undone at once, so neither asks first. */
export function ConnectionPause({ name, state, pending, onPause, onResume }: ConnectionPauseProps) {
	const pause = state.status === "ready" ? state.pause : undefined;
	const action = pause
		? { verb: "Resume", pending: "Resuming…", run: onResume }
		: { verb: "Pause", pending: "Pausing…", run: onPause };
	return (
		<Section
			level={3}
			title={`Pause ${name}`}
			description={
				pause
					? "After you resume, Hephaestus handles the events that arrived in the meantime and syncs what it missed."
					: "Hephaestus then reads nothing and posts nothing new through this connection. It can still take back its own comments and reactions. Your data and settings stay, and you can resume at any time."
			}
		>
			{state.status === "loading" && (
				<LoadingRegion label="Checking whether the connection is paused…">
					<Skeleton className="h-9 w-32" />
				</LoadingRegion>
			)}
			{state.status === "error" && (
				<QueryErrorAlert title="We could not check whether the connection is paused" {...state} />
			)}
			{state.status === "ready" && (
				<div className="flex flex-wrap items-center gap-x-4 gap-y-2">
					<Button
						variant="outline"
						pending={pending}
						onClick={action.run}
						data-agent-confirm={`${action.verb}s ${name} for the whole workspace.`}
					>
						{pending ? action.pending : `${action.verb} ${name}`}
					</Button>
					{pause && (
						<p className="text-sm text-muted-foreground">
							Paused <RelativeTime value={pause.since} />
							{pause.by !== undefined && ` by ${pause.by}`}
						</p>
					)}
				</div>
			)}
		</Section>
	);
}
