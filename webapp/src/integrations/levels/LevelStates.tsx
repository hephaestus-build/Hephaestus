import { LockIcon } from "lucide-react";
import type { ReactNode } from "react";

import { EmptyState } from "@/components/patterns/status/EmptyState";
import { QueryErrorAlert, type ReadRetry } from "@/components/patterns/status/QueryErrorAlert";
import { InlineLink } from "@/components/ui/inline-link";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { address } from "@/lib/external-address";
import { capitalise } from "@/lib/text";

export interface LevelLoadingProps {
	/** What the reader waits for, such as "Loading pull request…". */
	label: string;
	/** The rows that the level's list will have, when the caller knows the number. */
	rows?: number;
}

/** A level whose body is on its way: the shape of its first block and of its list. */
export function LevelLoading({ label, rows = 4 }: LevelLoadingProps) {
	return (
		<LoadingRegion label={label}>
			<div className="flex flex-col gap-6">
				<Skeleton className="h-20 w-full" />
				<div className="flex flex-col gap-3">
					<Skeleton className="h-5 w-32" />
					{Array.from({ length: rows }, (_, row) => (
						<div key={row} className="flex items-center gap-3">
							<Skeleton className="size-5 shrink-0 rounded-full" />
							<Skeleton className="h-5 flex-1" />
							<Skeleton className="h-5 w-16 shrink-0" />
						</div>
					))}
				</div>
			</div>
		</LoadingRegion>
	);
}

export interface LevelEmptyProps {
	title: string;
	/** Why the level is empty and what will appear. */
	description?: ReactNode;
	/** One way to get content, such as a control that clears the filters. */
	action?: ReactNode;
}

/** A level that the read answered with nothing. */
export function LevelEmpty({ title, description, action }: LevelEmptyProps) {
	return <EmptyState variant="plain" title={title} description={description} action={action} />;
}

export type LevelErrorProps = ReadRetry & {
	error: unknown;
	/** What did not load, in the tool's words: "this pull request", "the people of atlas/api". */
	what: string;
};

/** A level whose read failed. */
export function LevelError({ what, ...read }: LevelErrorProps) {
	return <QueryErrorAlert title={`Couldn’t load ${what}`} {...read} />;
}

export interface LevelNotAvailableProps {
	/** The thing in the tool's words: "pull request", "merge request", "channel", or "person". */
	what: string;
	/**
	 * The tool as the reader knows it: "GitHub", "FigJam". Leave it out when the read names no tool
	 * record. The level then says only that the thing is unavailable.
	 */
	toolName?: string;
	/** The address of the thing in the tool, where the read gives one. */
	href?: string;
}

/**
 * The reader cannot open the thing. With a tool, the read confirmed that it exists there. Without
 * one, nothing is known about it, so nothing more is said.
 */
export function LevelNotAvailable({ what, toolName, href }: LevelNotAvailableProps) {
	const target = toolName === undefined ? undefined : address(href);
	return (
		<EmptyState
			variant="plain"
			icon={<LockIcon aria-hidden />}
			title={`${capitalise(what)} unavailable`}
			description={
				toolName !== undefined && `This ${what} exists, but you can’t open it in ${toolName}.`
			}
			action={
				target && (
					<InlineLink href={target.href} external tone="action" size="sm">
						Go to {toolName}
					</InlineLink>
				)
			}
		/>
	);
}
