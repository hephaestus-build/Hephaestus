import { EmptyState } from "@/components/patterns/status/EmptyState";

/** A level opened for a group its page does not list, such as a stale address. */
export function NoSuchGroup() {
	return (
		<EmptyState
			title="We could not find this practice group"
			description="Check the link, or ask a workspace admin whether it is active in this workspace."
		/>
	);
}
