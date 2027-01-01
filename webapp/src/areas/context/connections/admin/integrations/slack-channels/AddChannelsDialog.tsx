import { HashIcon, LockIcon } from "lucide-react";

import {
	AddEntriesDialog,
	type AddEntriesDialogProps,
} from "@/areas/context/connections/admin/integrations/AddEntriesDialog";

export interface AddChannelsDialogProps extends AddEntriesDialogProps {
	/** Which candidates are private, by their id. */
	privateIds: ReadonlySet<string>;
}

export function AddChannelsDialog({ privateIds, ...props }: AddChannelsDialogProps) {
	return (
		<AddEntriesDialog
			{...props}
			noun={{ one: "channel", many: "channels" }}
			tool="Slack"
			description={<p>Nothing is read until you activate a channel.</p>}
			emptyDescription={
				<>
					Private channels show here after someone runs <code>/invite @Hephaestus</code> in them.
				</>
			}
			renderIcon={({ nativeId }) =>
				privateIds.has(nativeId) ? (
					<LockIcon aria-label="Private" className="size-4 text-muted-foreground" />
				) : (
					<HashIcon aria-hidden className="size-4 text-muted-foreground" />
				)
			}
		/>
	);
}
