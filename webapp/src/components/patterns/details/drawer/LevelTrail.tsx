import { ChevronDownIcon, ChevronLeftIcon } from "lucide-react";

import { Button } from "@/components/ui/button";
import { ButtonGroup } from "@/components/ui/button-group";
import {
	DropdownMenu,
	DropdownMenuContent,
	DropdownMenuItem,
	DropdownMenuTrigger,
} from "@/components/ui/dropdown-menu";

import type { LevelTrailEntry } from "./DetailPath";

export interface LevelTrailProps {
	/** What stood where the level stands, oldest first. The last one is one step back. */
	entries: LevelTrailEntry[];
	/** Returns to an entry, by its index. */
	onBackTo: (index: number) => void;
}

/**
 * The way back after a link replaced what stood on a level. It does what the browser's Back does,
 * and it names the thing before. From the second step a count opens the earlier ones. It takes one
 * place in the path row, however long the way was.
 */
export function LevelTrail({ entries, onBackTo }: LevelTrailProps) {
	const last = entries.at(-1);
	if (last === undefined) {
		return null;
	}
	const newestFirst = entries.map((_, index) => entries.length - 1 - index);
	return (
		<div className="flex min-w-0 shrink-0 items-center gap-2">
			<ButtonGroup aria-label="Previous views">
				<Button variant="ghost" size="sm" onClick={() => onBackTo(entries.length - 1)}>
					<ChevronLeftIcon aria-hidden className="rtl:rotate-180" />
					<span className="sr-only">Back to </span>
					<span
						data-agent-hidden={last.personal === true ? "" : undefined}
						className="max-w-64 truncate @max-xl:sr-only"
					>
						{last.label}
					</span>
				</Button>
				{entries.length > 1 && (
					<DropdownMenu>
						<DropdownMenuTrigger
							render={
								<Button
									variant="quiet"
									size="sm"
									className="tabular-nums"
									aria-label={`Show ${entries.length} previous views`}
								/>
							}
						>
							{entries.length}
							<ChevronDownIcon aria-hidden />
						</DropdownMenuTrigger>
						<DropdownMenuContent align="start">
							{newestFirst.map((index) => (
								<DropdownMenuItem
									key={index}
									data-agent-hidden={entries[index]?.personal === true ? "" : undefined}
									onSelect={() => onBackTo(index)}
								>
									{entries[index]?.mark}
									{entries[index]?.label}
								</DropdownMenuItem>
							))}
						</DropdownMenuContent>
					</DropdownMenu>
				)}
			</ButtonGroup>
			<span aria-hidden className="h-4 w-px shrink-0 bg-border" />
		</div>
	);
}
