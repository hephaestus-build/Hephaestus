import { PlusIcon } from "lucide-react";
import { type ComponentProps, type ReactNode, useRef } from "react";

import type { FigmaSelection } from "@/api/types.gen";
import { QueryErrorAlert } from "@/components/patterns/status/QueryErrorAlert";
import { Button } from "@/components/ui/button";
import { LoadingRegion } from "@/components/ui/loading-region";
import { Skeleton } from "@/components/ui/skeleton";
import { setupForName } from "@/domain/integrations/setup";
import type { RetainedReadState } from "@/runtime/tanstack-query/retained-read";

import { WorkspaceConnectionDisconnect } from "@/modules/context/connections/WorkspaceConnectionDisconnect";
import {
	type ConnectionEntry,
	WorkspaceConnectionEntries,
	type WorkspaceConnectionEntriesProps,
} from "@/modules/context/connections/WorkspaceConnectionEntries";
import {
	WorkspaceConnectionLevel,
	type WorkspaceConnectionLevelProps,
} from "@/modules/context/connections/WorkspaceConnectionLevel";
import { WorkspaceConnectionStateNotice } from "@/modules/context/connections/WorkspaceConnectionStateNotice";
import { IncludeFilesDialog, type IncludeFilesDialogProps } from "./IncludeFilesDialog";
import {
	FIGMA_HEADING_ID,
	WorkspaceFigmaAccess,
	type WorkspaceFigmaAccessProps,
} from "./WorkspaceFigmaAccess";

/** The button that opens the choice of files. It takes the focus back when the choice closes. */
const setup = setupForName("Figma");

export const FIGMA_INCLUDE_ID = "figma-include-files";

const REMOVAL = {
	status: "ready",
	removes: ["the selected files from Work"],
	keeps: ["The originals and comments stay in Figma."],
	undo: "You can include the files again.",
} as const;

type Entries = WorkspaceConnectionEntriesProps;

/**
 * Figma has the key of a file and the ID of a folder. The server stores no name for a selection, so
 * the entry shows its kind and that ID. A file opens in Figma, which shows its name.
 */
function selectionEntry({ scope, workspaceVisible }: FigmaSelection): ConnectionEntry {
	const folder = scope.startsWith("folder:");
	const nativeId = scope.slice(scope.indexOf(":") + 1);
	return {
		nativeId,
		name: folder ? "Folder" : "File",
		url: folder ? undefined : `https://www.figma.com/file/${nativeId}`,
		note: {
			text:
				workspaceVisible === true
					? "Everyone in this workspace"
					: "Only members with confirmed Figma access",
		},
		can: ["end"],
	};
}

export interface WorkspaceFigmaConnectionProps extends Pick<
	WorkspaceConnectionLevelProps,
	"level" | "tool" | "account" | "pause"
> {
	/** The read of the connection. */
	state: RetainedReadState;
	/** Absent until the workspace stores a connection. */
	notice?: ComponentProps<typeof WorkspaceConnectionStateNotice>;
	/** The Figma account and the way to connect it. Absent while the level has nothing to manage. */
	access?: WorkspaceFigmaAccessProps;
	/** The files and folders that the workspace included. Absent while the connection is not active. */
	files?: Pick<Entries, "state"> &
		Pick<IncludeFilesDialogProps, "initial" | "check" | "onCheck" | "onChange" | "onInclude"> & {
			selections: readonly FigmaSelection[];
			/** The selection whose removal is in flight. */
			removingId?: string;
			/** The selection that the removal dialog is open for. */
			endingId?: string;
			onEnd: (selection: FigmaSelection) => void;
			onEndingChange: (selection: FigmaSelection | undefined) => void;
			includeOpen: boolean;
			onIncludeOpenChange: (open: boolean) => void;
		};
	/** The latest design and the conversation switches, as `ConnectionReviews` and `ConnectionConversations`. */
	reviews?: ReactNode;
	/** Absent when the connection cannot be ended here. */
	disconnect?: Omit<
		ComponentProps<typeof WorkspaceConnectionDisconnect>,
		"kind" | "managedAtProvider" | "focusAfterId"
	>;
	/** What is left to remove at the provider, as a part that renders nothing when nothing is left. */
	cleanup?: ReactNode;
}

/** The Figma of a workspace: its account, its files and folders, and the permission to comment. */
export function WorkspaceFigmaConnection({
	state,
	notice,
	access,
	files,
	reviews,
	disconnect,
	cleanup,
	tool,
	...level
}: WorkspaceFigmaConnectionProps) {
	const mustReconnect = notice?.problem?.action === "RECONNECT";
	const refreshFailure = state.status === "ready" ? state.refreshFailure : undefined;
	const entries = files?.selections.map((selection) => ({
		selection,
		entry: selectionEntry(selection),
	}));
	const selectionOf = (entry: ConnectionEntry | undefined) =>
		entries?.find((listed) => listed.entry.nativeId === entry?.nativeId)?.selection;
	const entryOf = (id: string | undefined) =>
		entries?.find(({ selection }) => selection.id === id)?.entry.nativeId;
	const endingId = entryOf(files?.endingId);
	const includeButton = useRef<HTMLButtonElement>(null);
	return (
		<WorkspaceConnectionLevel
			{...level}
			tool={tool}
			loading={state.status === "loading"}
			notice={
				(state.status === "error" || refreshFailure !== undefined || notice !== undefined) && (
					<>
						{state.status === "error" && (
							<QueryErrorAlert title={`Couldn’t load the ${tool.name} connection`} {...state} />
						)}
						{refreshFailure !== undefined && (
							<QueryErrorAlert
								title={`Couldn’t refresh the ${tool.name} connection`}
								{...refreshFailure}
							/>
						)}
						{notice && <WorkspaceConnectionStateNotice {...notice} />}
					</>
				)
			}
			status={
				state.status === "loading" && (
					<LoadingRegion label={`Loading the ${tool.name} connection…`}>
						<Skeleton className="h-5 w-56" />
					</LoadingRegion>
				)
			}
			reads={
				files &&
				entries && (
					<>
						<WorkspaceConnectionEntries
							noun={setup.scope}
							tool={tool.name}
							state={files.state}
							entries={entries.map(({ entry }) => entry)}
							add={
								<Button
									ref={includeButton}
									id={FIGMA_INCLUDE_ID}
									variant="outline"
									size="sm"
									onClick={() => files.onIncludeOpenChange(true)}
								>
									<PlusIcon data-icon="inline-start" />
									Include files
								</Button>
							}
							pendingId={entryOf(files.removingId)}
							ending={endingId === undefined ? undefined : { nativeId: endingId, state: REMOVAL }}
							onEndingChange={(entry) => files.onEndingChange(selectionOf(entry))}
							onEnd={(entry) => {
								const selection = selectionOf(entry);
								if (selection) {
									files.onEnd(selection);
								}
							}}
						/>
						<IncludeFilesDialog
							open={files.includeOpen}
							onOpenChange={files.onIncludeOpenChange}
							finalFocus={() => includeButton.current}
							initial={files.initial}
							check={files.check}
							onCheck={files.onCheck}
							onChange={files.onChange}
							onInclude={files.onInclude}
						/>
					</>
				)
			}
			writes={reviews}
			access={
				access &&
				(access.state === "connected" ? (
					<WorkspaceFigmaAccess {...access} mustReconnect={mustReconnect} />
				) : (
					<WorkspaceFigmaAccess {...access} />
				))
			}
			accessFirst={access !== undefined && (access.state !== "connected" || mustReconnect)}
			end={
				disconnect && (
					<WorkspaceConnectionDisconnect
						{...disconnect}
						kind="FIGMA"
						focusAfterId={FIGMA_HEADING_ID}
					/>
				)
			}
			cleanup={cleanup}
		/>
	);
}
