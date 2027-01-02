import type { ReactNode } from "react";

import {
	LevelHeader,
	type LevelHeaderProps,
} from "@/components/patterns/details/drawer/LevelHeader";
import { SectionStack } from "@/components/patterns/page/SectionStack";
import type { Glyph } from "@/components/patterns/status/status-def";
import { DrawerBody } from "@/components/ui/drawer";
import { rendersContent } from "@/lib/react-node";

export interface WorkspaceConnectionLevelProps {
	/** Where the level sits in the drawer stack. */
	level: Pick<LevelHeaderProps, "nested" | "path">;
	/** The tool, as the list behind the level names it. */
	tool: { name: string; mark?: Glyph };
	/** The account, team or server of this connection. Absent before the tool is connected. */
	account?: ReactNode;
	/** The account is on its way. */
	loading?: boolean;
	/** What is wrong with the connection, and how to repair it. */
	notice?: ReactNode;
	/** How current the synced work is, with the run in progress and the way to start one. */
	status?: ReactNode;
	/** The step that comes before all others: connect, or connect again. */
	next?: ReactNode;
	/** What Hephaestus reads: repositories, projects, channels, collections or files. */
	reads?: ReactNode;
	/** What Hephaestus may do in the tool, such as comment. */
	writes?: ReactNode;
	/** Whether the people of this connection become members of the workspace. Only a code tool has this. */
	people?: ReactNode;
	/** The token, key or app that gives access. */
	access?: ReactNode;
	/**
	 * The access waits for the admin, so it stands before what the connection reads. The section keeps
	 * what the admin typed when it changes its place.
	 */
	accessFirst?: boolean;
	/** The earlier sync runs. */
	history?: ReactNode;
	/** The way to hold the connection and to let it go on. */
	pause?: ReactNode;
	/** The way out: disconnect. */
	end?: ReactNode;
	/**
	 * What is left to remove at the provider. It stands without a frame of its own, so a part that
	 * renders nothing leaves no line behind.
	 */
	cleanup?: ReactNode;
}

/**
 * One connection of a tool, as a level over Integrations. Every tool fills the same places in the
 * same order, so an admin who knows one connection knows where to look in the next. A tool leaves
 * out a place that it does not have, and brings its own parts and its own words for the rest.
 */
export function WorkspaceConnectionLevel({
	level,
	tool: { name, mark: Mark },
	account,
	loading,
	notice,
	status,
	next,
	reads,
	writes,
	people,
	access,
	accessFirst = false,
	history,
	pause,
	end,
	cleanup,
}: WorkspaceConnectionLevelProps) {
	const places = { reads, writes, people, access, history, pause, end };
	const order = accessFirst
		? (["access", "reads", "writes", "people", "history", "pause", "end"] as const)
		: (["reads", "writes", "people", "access", "history", "pause", "end"] as const);
	return (
		<>
			<LevelHeader
				{...level}
				current={name}
				title={account}
				mark={Mark && <Mark aria-hidden size={24} />}
				loading={loading}
			/>
			<DrawerBody>
				{/* A notice can be a region that waits empty, which takes no room here and would in the stack. */}
				<div className="flex flex-col gap-4">
					{notice}
					<SectionStack>
						{[status, next].some(rendersContent) && (
							<div className="flex flex-col gap-4">
								{status}
								{next}
							</div>
						)}
						{order.map(
							(place) =>
								rendersContent(places[place]) && (
									<div key={place} data-place={place} className="flex flex-col gap-8">
										{places[place]}
									</div>
								),
						)}
						{cleanup}
					</SectionStack>
				</div>
			</DrawerBody>
		</>
	);
}
