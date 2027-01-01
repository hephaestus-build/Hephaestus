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
	/** One line under the name, such as the server of a connection that is being added. */
	description?: ReactNode;
	/** The connection is on its way. */
	loading?: boolean;
	/** What is wrong with the connection, and how to repair it. */
	notice?: ReactNode;
	/** How current the synced work is, with the run in progress and the way to start one. */
	status?: ReactNode;
	/** The step that comes before all others: connect, connect again, or replace a refused credential. */
	next?: ReactNode;
	/** What Hephaestus reads: repositories, projects, channels, collections or files. */
	reads?: ReactNode;
	/** What Hephaestus may do in the tool, such as comment. */
	writes?: ReactNode;
	/** The token, key or app that gives access, while it works. */
	access?: ReactNode;
	/** The earlier sync runs. */
	history?: ReactNode;
	/** The way out: disconnect, and what is left to remove at the provider. */
	end?: ReactNode;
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
	description,
	loading,
	notice,
	status,
	next,
	reads,
	writes,
	access,
	history,
	end,
}: WorkspaceConnectionLevelProps) {
	const places = { reads, writes, access, history, end };
	return (
		<>
			<LevelHeader
				{...level}
				current={name}
				title={account}
				mark={Mark && <Mark aria-hidden size={24} />}
				description={description}
				loading={loading}
			/>
			<DrawerBody>
				<SectionStack>
					{[notice, status, next].some(rendersContent) && (
						<div className="flex flex-col gap-4">
							{notice}
							{status}
							{next}
						</div>
					)}
					{Object.entries(places).map(
						([place, content]) =>
							rendersContent(content) && (
								<div key={place} data-place={place} className="flex flex-col gap-8">
									{content}
								</div>
							),
					)}
				</SectionStack>
			</DrawerBody>
		</>
	);
}
