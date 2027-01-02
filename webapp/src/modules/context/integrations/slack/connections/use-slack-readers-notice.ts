import { useMutation, useQuery } from "@tanstack/react-query";
import { useState } from "react";

import {
	getConnectionReadersNoticeOptions,
	postConnectionReadersNoticeMutation,
} from "@/api/@tanstack/react-query.gen";
import { panelState } from "@/lib/panel-state";
import { problemDetailOf } from "@/lib/problem-detail";
import { toast } from "@/lib/toast";

/** The server takes this many channels in one request. */
const BATCH = 1000;

/**
 * The notice that tells a Slack channel who can read it in Hephaestus: its words, read while the
 * dialog is open, and the request that posts it.
 */
export function useSlackReadersNotice(
	path: { workspaceSlug: string; connectionId: number },
	onRequested: () => void,
) {
	const [selection, setSelection] = useState<readonly string[] | null>(null);
	const text = useQuery({
		...getConnectionReadersNoticeOptions({ path }),
		enabled: selection !== null,
	});
	const post = useMutation({
		...postConnectionReadersNoticeMutation(),
		onError: (error) => {
			// Earlier requests of the same step can have reached their channels.
			toast.error("Couldn’t confirm the request. Check the channel list before retrying.", {
				description: problemDetailOf(error),
			});
		},
		// After an error too: an earlier request of the same step can have reached some channels.
		onSettled: onRequested,
	});
	return {
		selection,
		text: panelState(text, ({ paragraphs }) => ({ status: "ready" as const, paragraphs })),
		onOpen: setSelection,
		onOpenChange: (open: boolean) => {
			if (!open) {
				setSelection(null);
			}
		},
		onPost: async (nativeIds: readonly string[]) => {
			let failed = 0;
			for (let start = 0; start < nativeIds.length; start += BATCH) {
				const { channels } = await post.mutateAsync({
					path,
					body: { nativeIds: nativeIds.slice(start, start + BATCH) },
				});
				failed += channels.filter((channel) => channel.readersNotice === "failed").length;
			}
			if (failed > 0) {
				toast.error(
					`Couldn’t post the notice in ${failed} ${failed === 1 ? "channel. Try again in that channel." : "channels. Try again in those channels."}`,
				);
			} else {
				toast.success("Notice requested");
			}
		},
	};
}
